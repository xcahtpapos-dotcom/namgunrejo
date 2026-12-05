package com.example.data.remote

import android.util.Log
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

data class PagingUiState(
    val hasMore: Boolean = false,
    val isLoadingMore: Boolean = false
)

data class PagedResult<T>(
    val items: List<T> = emptyList(),
    val hasMore: Boolean = false,
    val isLoadingMore: Boolean = false
) {
    val pagingState: PagingUiState
        get() = PagingUiState(hasMore = hasMore, isLoadingMore = isLoadingMore)
}

interface FirestorePager<T> {
    val flow: Flow<PagedResult<T>>
    suspend fun loadMore(): Int
    fun reset()
}

class EmptyFirestorePager<T> : FirestorePager<T> {
    override val flow: Flow<PagedResult<T>> = flowOf(PagedResult())
    override suspend fun loadMore(): Int = 0
    override fun reset() {}
}

/**
 * Cursor-paginated Firestore source:
 * - Real-time snapshot listener strictly bounded to [pageSize] documents (head page).
 * - Older pages fetched once via cursor `.startAfter(lastVisible).limit(pageSize).get()`
 *   so already-loaded documents are never re-downloaded when paging.
 * - Automatic safe fallback to [fallbackQuery] if [primaryQuery] requires a composite index
 *   that has not been provisioned yet (`FAILED_PRECONDITION`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PaginatedFirestoreSource<T>(
    private val collectionPath: String,
    private val uid: String,
    private val primaryQuery: Query,
    private val fallbackQuery: Query? = null,
    val pageSize: Int = DEFAULT_PAGE_SIZE,
    private val docSorter: ((List<DocumentSnapshot>) -> List<DocumentSnapshot>)? = null,
    private val mapper: (DocumentSnapshot) -> T,
    private val sorter: (List<T>) -> List<T> = { it }
) : FirestorePager<T> {

    companion object {
        const val DEFAULT_PAGE_SIZE = 20
        const val CHAT_PAGE_SIZE = 25
        const val USERS_PAGE_SIZE = 25
        private const val TAG = "FirestorePagination"
    }

    private data class CursorPagesState(
        val olderDocs: List<DocumentSnapshot> = emptyList(),
        val lastCursor: DocumentSnapshot? = null,
        val hasAttemptedLoadMore: Boolean = false,
        val hasMoreOlder: Boolean = true,
        val isLoadingMore: Boolean = false,
        val useFallback: Boolean = false
    )

    private val mutex = Mutex()
    private val stateFlow = MutableStateFlow(CursorPagesState())

    @Volatile
    private var latestHeadDocs: List<DocumentSnapshot> = emptyList()

    private fun activeBaseQuery(useFallback: Boolean): Query =
        if (useFallback && fallbackQuery != null) fallbackQuery else primaryQuery

    private fun headDocsFlow(useFallback: Boolean): Flow<List<DocumentSnapshot>> {
        val base = activeBaseQuery(useFallback)
        return base.limit(pageSize.toLong())
            .snapshots()
            .map { snap -> snap.documents }
            .catch { err ->
                val firestoreErr = err as? FirebaseFirestoreException
                if (!useFallback &&
                    fallbackQuery != null &&
                    firestoreErr?.code == FirebaseFirestoreException.Code.FAILED_PRECONDITION
                ) {
                    Log.w(
                        TAG,
                        "Composite index needed for '$collectionPath'. Falling back to bounded query without orderBy. Details: ${err.message}"
                    )
                    mutex.withLock {
                        latestHeadDocs = emptyList()
                        stateFlow.value = CursorPagesState(useFallback = true)
                    }
                    emit(emptyList())
                } else {
                    handleFirestoreError(err, OperationType.LIST, collectionPath)
                    throw err
                }
            }
    }

    override val flow: Flow<PagedResult<T>> = flow {
        // Reset pagination cursor whenever a fresh upstream subscription begins.
        mutex.withLock {
            latestHeadDocs = emptyList()
            stateFlow.value = CursorPagesState(useFallback = stateFlow.value.useFallback)
        }

        val fallbackSwitchFlow = stateFlow
            .map { it.useFallback }
            .distinctUntilChanged()
        val liveHeadFlow = fallbackSwitchFlow
            .flatMapLatest { useFallback -> headDocsFlow(useFallback) }

        combine(liveHeadFlow, stateFlow) { headDocs, pageState ->
            latestHeadDocs = headDocs
            val mergedDocs = LinkedHashMap<String, DocumentSnapshot>(headDocs.size + pageState.olderDocs.size)
            headDocs.forEach { doc -> mergedDocs[doc.id] = doc }
            pageState.olderDocs.forEach { doc ->
                if (!mergedDocs.containsKey(doc.id)) {
                    mergedDocs[doc.id] = doc
                }
            }
            val orderedDocs = docSorter?.invoke(mergedDocs.values.toList()) ?: mergedDocs.values.toList()
            val mappedItems = sorter(orderedDocs.map(mapper))
            val hasMore = if (pageState.hasAttemptedLoadMore) {
                pageState.hasMoreOlder
            } else {
                headDocs.size >= pageSize
            }
            PagedResult(
                items = mappedItems,
                hasMore = hasMore,
                isLoadingMore = pageState.isLoadingMore
            )
        }.collect { emit(it) }
    }

    override suspend fun loadMore(): Int {
        val snapshotState = mutex.withLock {
            val cur = stateFlow.value
            val currentHasMore = if (cur.hasAttemptedLoadMore) cur.hasMoreOlder else latestHeadDocs.size >= pageSize
            if (cur.isLoadingMore || !currentHasMore) {
                return 0
            }
            val cursor = cur.lastCursor ?: latestHeadDocs.lastOrNull()
            if (cursor == null) {
                stateFlow.value = cur.copy(hasAttemptedLoadMore = true, hasMoreOlder = false, isLoadingMore = false)
                return 0
            }
            stateFlow.value = cur.copy(isLoadingMore = true)
            cur to cursor
        }

        val (initialState, cursor) = snapshotState
        var useFallback = initialState.useFallback

        return try {
            val docs = fetchPage(activeBaseQuery(useFallback), cursor)
            if (docs == null && !useFallback && fallbackQuery != null) {
                useFallback = true
                // Fallback query uses a different sort order, so switch cleanly and restart from page 1.
                mutex.withLock {
                    latestHeadDocs = emptyList()
                    stateFlow.value = CursorPagesState(useFallback = true)
                }
                return 0
            }

            val fetched = docs.orEmpty()
            mutex.withLock {
                val cur = stateFlow.value
                val existingIds = cur.olderDocs.mapTo(HashSet()) { it.id }
                val newUnique = fetched.filter { it.id !in existingIds }
                val nextCursor = fetched.lastOrNull() ?: cur.lastCursor
                stateFlow.value = cur.copy(
                    olderDocs = cur.olderDocs + newUnique,
                    lastCursor = nextCursor,
                    hasAttemptedLoadMore = true,
                    hasMoreOlder = fetched.size >= pageSize,
                    isLoadingMore = false,
                    useFallback = useFallback
                )
            }
            fetched.size
        } catch (e: CancellationException) {
            mutex.withLock {
                stateFlow.value = stateFlow.value.copy(isLoadingMore = false)
            }
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, collectionPath)
            mutex.withLock {
                stateFlow.value = stateFlow.value.copy(isLoadingMore = false)
            }
            0
        }
    }

    private suspend fun fetchPage(baseQuery: Query, cursor: DocumentSnapshot): List<DocumentSnapshot>? {
        return try {
            baseQuery
                .startAfter(cursor)
                .limit(pageSize.toLong())
                .get()
                .await()
                .documents
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.FAILED_PRECONDITION && fallbackQuery != null) {
                Log.w(TAG, "Composite index missing during loadMore for '$collectionPath': ${e.message}")
                null
            } else {
                throw e
            }
        }
    }

    override fun reset() {
        latestHeadDocs = emptyList()
        stateFlow.value = CursorPagesState(useFallback = stateFlow.value.useFallback)
    }
}
