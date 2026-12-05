package com.example.data.remote

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.example.R
import com.example.data.model.*
import com.example.util.CloudinaryUploader
import com.example.util.ImageStorageHelper
import com.example.util.ParsedCitizenRow
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class AccountDeletedException(
    message: String = "Akun Anda telah dihapus oleh Administrator dan tidak dapat digunakan lagi."
) : IllegalStateException(message)

data class PendingRegistration(
    val fullName: String,
    val phone: String,
    val address: String,
    val rt: String,
    val rw: String
)

class FirestoreDesaRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
    private val appContext: Context? = null
) {
    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        appContext = context.applicationContext
    )

    private suspend fun uploadImageToSharedMedia(
        bytes: ByteArray,
        uid: String,
        visibility: String,
        allowedUids: List<String>
    ): String {
        val compactBytes = if (bytes.size <= 460_000) {
            bytes
        } else {
            withContext(Dispatchers.Default) {
                ImageStorageHelper.compressImageBytes(
                    rawBytes = bytes,
                    maxDimension = 960,
                    maxBytes = 460_000
                )
            } ?: bytes
        }
        require(compactBytes.isNotEmpty() && compactBytes.size <= 520_000) {
            "Ukuran gambar terlalu besar untuk diunggah."
        }
        val b64 = Base64.encodeToString(compactBytes, Base64.NO_WRAP)
        require(b64.length in 1..750_000) {
            "Ukuran gambar melebihi batas penyimpanan cloud."
        }
        val cleanVisibility = if (visibility == "PRIVATE") "PRIVATE" else "PUBLIC"
        val cleanAllowed = (listOf(uid) + allowedUids.filter { it.isNotBlank() }).distinct().take(2)
        val mediaRef = db.collection("shared_media").document()
        mediaRef.set(
            mapOf(
                "userId" to uid,
                "visibility" to cleanVisibility,
                "allowedUids" to cleanAllowed,
                "mimeType" to "image/jpeg",
                "dataBase64" to b64,
                "createdAt" to FieldValue.serverTimestamp()
            )
        ).await()
        appContext?.let { ctx ->
            runCatching { ImageStorageHelper.cacheMediaBytes(ctx, mediaRef.id, compactBytes) }
        }
        return "${ImageStorageHelper.MEDIA_SCHEME}://${mediaRef.id}"
    }

    private suspend fun uploadImageToCloud(
        rawImageUrl: String,
        folder: String,
        uid: String,
        visibility: String = "PUBLIC",
        allowedUids: List<String> = listOf(uid),
        maxDimension: Int = 1280,
        maxBytes: Int = 900_000
    ): String {
        val trimmed = rawImageUrl.trim()
        if (trimmed.isEmpty()) return ""
        val lower = trimmed.lowercase()
        if (lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("${ImageStorageHelper.MEDIA_SCHEME}://")
        ) {
            return trimmed.take(1000)
        }

        if (!CloudinaryUploader.isConfigured()) {
            refreshCloudinaryConfigOnce()
        }

        val compressedBytes = withContext(Dispatchers.IO) {
            ImageStorageHelper.readCompressedBytes(
                context = appContext,
                rawUri = trimmed,
                maxDimension = maxDimension,
                maxBytes = maxBytes
            )
        } ?: throw IllegalStateException("Gagal membaca file gambar untuk diunggah.")

        if (CloudinaryUploader.isConfigured()) {
            try {
                return CloudinaryUploader.uploadImageBytes(
                    bytes = compressedBytes,
                    folder = folder
                ).take(1000)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(
                    "FirestoreDesaRepository",
                    "Cloudinary upload failed, falling back to Firestore shared_media: ${e.message}"
                )
            }
        }

        return uploadImageToSharedMedia(
            bytes = compressedBytes,
            uid = uid,
            visibility = visibility,
            allowedUids = allowedUids
        ).take(1000)
    }

    // Maps (collectionName to stableLongId) -> exact Firestore document ID
    private val docIdMap = ConcurrentHashMap<String, String>()

    fun stableId(collection: String, docId: String): Long {
        var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
        for (ch in docId) {
            hash = hash xor ch.code.toLong()
            hash *= 1099511628211L
        }
        val positiveId = (hash and 0x3FFFFFFFFFFFFFFFL).coerceAtLeast(1L)
        docIdMap["$collection:$positiveId"] = docId
        return positiveId
    }

    fun resolveDocId(collection: String, longId: Long): String? =
        docIdMap["$collection:$longId"]

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Pengguna harus masuk terlebih dahulu.")
    }

    private fun <T> Flow<T>.logAndRethrow(operationType: OperationType, path: String, uid: String): Flow<T> {
        return this.catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val exceptionToLog = firestoreError ?: (error as? Exception)
            if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                handleFirestoreError(exceptionToLog, operationType, path)
            }
            throw error
        }
    }

    // --- BOOTSTRAP USER PROFILE ---

    suspend fun hasFirestoreAdminAccess(
        uid: String,
        email: String,
        isEmailVerified: Boolean
    ): Boolean {
        if (uid.isBlank()) return false
        try {
            val adminSnap = db.collection("admins").document(uid).get().await()
            if (adminSnap.exists()) return true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }

        if (email.equals("x.cahtpapos@gmail.com", ignoreCase = true) && isEmailVerified) {
            try {
                val lockSnap = db.collection("app_config").document("primary_admin").get().await()
                val lockUid = lockSnap.getString("uid").orEmpty()
                if (!lockSnap.exists() || lockUid == uid) {
                    return true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        return false
    }

    suspend fun isUserDeleted(uid: String): Boolean {
        if (uid.isBlank()) return false
        val docRef = db.collection("deleted_users").document(uid)
        return try {
            docRef.get(Source.SERVER).await().exists()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            try {
                docRef.get().await().exists()
            } catch (e2: CancellationException) {
                throw e2
            } catch (_: Exception) {
                false
            }
        }
    }

    fun observeIsCurrentUserDeleted(): Flow<Boolean> = flow {
        val uid = requireUserId()
        val docRef = db.collection("deleted_users").document(uid)
        emitAll(
            docRef.snapshots()
                .map { it.exists() }
                .catch { emit(false) }
        )
    }

    suspend fun ensureUserProfileExists(
        email: String,
        isEmailVerified: Boolean,
        displayName: String,
        photoUrl: String,
        pending: PendingRegistration?
    ): Result<UserEntity> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        if (isUserDeleted(uid)) {
            return Result.failure(AccountDeletedException())
        }
        val userDocRef = db.collection("users").document(uid)
        val dirDocRef = db.collection("user_directory").document(uid)

        return try {
            val existingSnap = userDocRef.get().await()
            val directoryDocs = fetchPublicDirectoryDocs()
            if (existingSnap.exists()) {
                val existingUser = snapshotToUser(existingSnap)
                val dirExists = try {
                    dirDocRef.get().await().exists()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }

                // If registration form had updated info right now, merge allowed fields cleanly
                if (pending != null && pending.fullName.isNotBlank()) {
                    val requestedName = pending.fullName.trim().replace(Regex("\\s+"), " ").take(120)
                    val cleanName = resolveUniqueFullNameForBootstrap(requestedName, uid, directoryDocs)
                    val cleanPhone = pending.phone.trim().take(30)
                    val cleanAddress = "${pending.address.trim().ifBlank { "Desa Bangunrejo" }}, RT ${pending.rt.ifBlank { "01" }} / RW ${pending.rw.ifBlank { "04" }}".take(250)
                    val cleanUsername = resolveUniqueUsernameForUser(
                        preferredUsername = existingUser.username,
                        fullName = cleanName,
                        phone = cleanPhone,
                        fallbackEmail = email,
                        uid = uid,
                        directoryDocs = directoryDocs
                    )
                    val batch = db.batch()
                    batch.update(
                        userDocRef,
                        mapOf(
                            "fullName" to cleanName,
                            "username" to cleanUsername,
                            "phone" to cleanPhone,
                            "address" to cleanAddress,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    if (dirExists) {
                        batch.update(
                            dirDocRef,
                            mapOf(
                                "fullName" to cleanName,
                                "username" to cleanUsername,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    } else {
                        batch.set(
                            dirDocRef,
                            mapOf(
                                "userId" to uid,
                                "username" to cleanUsername,
                                "fullName" to cleanName,
                                "role" to existingUser.role,
                                "verified" to existingUser.isVerified,
                                "primaryAdmin" to existingUser.primaryAdmin,
                                "avatarUrl" to existingUser.avatarUrl.take(1000),
                                "visibility" to "PUBLIC",
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                    batch.commit().await()
                    upsertLoginAliases(
                        authEmail = email,
                        fullName = cleanName,
                        phone = cleanPhone,
                        username = cleanUsername
                    )
                    return Result.success(
                        existingUser.copy(
                            fullName = cleanName,
                            username = cleanUsername,
                            phone = cleanPhone,
                            address = cleanAddress
                        )
                    )
                }

                // Ensure directory entry exists even for older accounts
                if (!dirExists && existingUser.fullName.isNotBlank()) {
                    try {
                        dirDocRef.set(
                            mapOf(
                                "userId" to uid,
                                "username" to existingUser.username.take(60),
                                "fullName" to existingUser.fullName.take(120),
                                "role" to existingUser.role,
                                "verified" to existingUser.isVerified,
                                "primaryAdmin" to existingUser.primaryAdmin,
                                "avatarUrl" to existingUser.avatarUrl.take(1000),
                                "visibility" to "PUBLIC",
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }

                // Ensure bootstrapped primary admin has /admins/{uid} doc if allowed
                if (existingUser.role.equals("ADMIN", ignoreCase = true) &&
                    email.equals("x.cahtpapos@gmail.com", ignoreCase = true) &&
                    isEmailVerified
                ) {
                    try {
                        val lockSnap = db.collection("app_config").document("primary_admin").get().await()
                        val lockUid = lockSnap.getString("uid").orEmpty()
                        if (!lockSnap.exists() || lockUid == uid) {
                            val adminDocRef = db.collection("admins").document(uid)
                            if (!adminDocRef.get().await().exists()) {
                                adminDocRef.set(
                                    mapOf(
                                        "uid" to uid,
                                        "grantedBy" to uid,
                                        "createdAt" to FieldValue.serverTimestamp()
                                    )
                                ).await()
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }

                val rawSavedUsername = existingSnap.getString("username").orEmpty()
                val migratedUsername = if (isPhoneLikeUsername(rawSavedUsername, existingUser.phone) ||
                    isUsernameTakenByOther(rawSavedUsername, uid, directoryDocs)
                ) {
                    resolveUniqueUsernameForUser(
                        preferredUsername = "",
                        fullName = existingUser.fullName,
                        phone = existingUser.phone,
                        fallbackEmail = email,
                        uid = uid,
                        directoryDocs = directoryDocs
                    )
                } else {
                    rawSavedUsername.trim().take(60)
                }
                val finalUser = if (migratedUsername.isNotBlank() && migratedUsername != rawSavedUsername) {
                    try {
                        val batch = db.batch()
                        batch.update(
                            userDocRef,
                            mapOf(
                                "username" to migratedUsername,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                        if (dirDocRef.get().await().exists()) {
                            batch.update(
                                dirDocRef,
                                mapOf(
                                    "username" to migratedUsername,
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            )
                        }
                        batch.commit().await()
                        existingUser.copy(username = migratedUsername)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        existingUser
                    }
                } else {
                    existingUser
                }
                upsertLoginAliases(
                    authEmail = email,
                    fullName = finalUser.fullName,
                    phone = finalUser.phone,
                    username = finalUser.username
                )
                return Result.success(finalUser)
            }

            val lockRef = db.collection("app_config").document("primary_admin")
            val lockSnap = try {
                lockRef.get().await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val lockUid = lockSnap?.getString("uid").orEmpty()
            val canClaimBootstrappedPrimary =
                email.equals("x.cahtpapos@gmail.com", ignoreCase = true) &&
                    isEmailVerified &&
                    lockSnap != null &&
                    (!lockSnap.exists() || lockUid == uid)
            val assignedRole = if (canClaimBootstrappedPrimary) "ADMIN" else "WARGA"

            val rawCleanName = (pending?.fullName?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotBlank() }
                ?: displayName.trim().replace(Regex("\\s+"), " ").takeIf { it.isNotBlank() }
                ?: email.substringBefore("@").takeIf { it.isNotBlank() }
                ?: "Warga Desa").take(120)
            val cleanName = resolveUniqueFullNameForBootstrap(rawCleanName, uid, directoryDocs)

            val cleanPhone = (pending?.phone?.trim() ?: "").take(30)
            val cleanRt = (pending?.rt?.trim()?.ifBlank { "01" } ?: "01").take(10)
            val cleanRw = (pending?.rw?.trim()?.ifBlank { "04" } ?: "04").take(10)
            val rawAddress = pending?.address?.trim()?.ifBlank { "Desa Bangunrejo" } ?: ""
            val cleanAddress = if (rawAddress.isNotBlank()) {
                "$rawAddress, RT $cleanRt / RW $cleanRw".take(250)
            } else {
                ""
            }
            val cleanUsername = resolveUniqueUsernameForUser(
                preferredUsername = "",
                fullName = cleanName,
                phone = cleanPhone,
                fallbackEmail = email,
                uid = uid,
                directoryDocs = directoryDocs
            )
            val cleanAvatar = photoUrl.trim().take(1000)

            val userMap = mapOf(
                "userId" to uid,
                "username" to cleanUsername,
                "fullName" to cleanName,
                "phone" to cleanPhone,
                "address" to cleanAddress,
                "role" to assignedRole,
                "verified" to true,
                "primaryAdmin" to canClaimBootstrappedPrimary,
                "avatarUrl" to cleanAvatar,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            val dirMap = mapOf(
                "userId" to uid,
                "username" to cleanUsername,
                "fullName" to cleanName,
                "role" to assignedRole,
                "verified" to true,
                "primaryAdmin" to canClaimBootstrappedPrimary,
                "avatarUrl" to cleanAvatar,
                "visibility" to "PUBLIC",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            val batch = db.batch()
            batch.set(userDocRef, userMap)
            batch.set(dirDocRef, dirMap)

            if (canClaimBootstrappedPrimary) {
                if (!lockSnap!!.exists()) {
                    batch.set(
                        lockRef,
                        mapOf(
                            "uid" to uid,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.set(
                    db.collection("admins").document(uid),
                    mapOf(
                        "uid" to uid,
                        "grantedBy" to uid,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            batch.commit().await()

            upsertLoginAliases(
                authEmail = email,
                fullName = cleanName,
                phone = cleanPhone,
                username = cleanUsername
            )

            Result.success(
                UserEntity(
                    id = stableId("users", uid),
                    username = cleanUsername,
                    fullName = cleanName,
                    phone = cleanPhone,
                    address = cleanAddress,
                    role = assignedRole,
                    isVerified = true,
                    avatarUrl = cleanAvatar,
                    uid = uid,
                    primaryAdmin = canClaimBootstrappedPrimary
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isUserDeleted(uid)) {
                return Result.failure(AccountDeletedException())
            }
            handleFirestoreError(e, OperationType.WRITE, userDocRef.path)
            Result.failure(e)
        }
    }

    // --- REALTIME OBSERVATION STREAMS ---

    fun observeCurrentUser(): Flow<UserEntity?> = flow {
        val uid = requireUserId()
        val docRef = db.collection("users").document(uid)
        emitAll(
            docRef.snapshots()
                .map { snap -> if (snap.exists()) snapshotToUser(snap) else null }
                .logAndRethrow(OperationType.GET, docRef.path, uid)
        )
    }

    fun observePrimaryAdminExists(): Flow<Boolean> = flow {
        val uid = requireUserId()
        val lockRef = db.collection("app_config").document("primary_admin")
        emitAll(
            lockRef.snapshots()
                .map { it.exists() }
                .logAndRethrow(OperationType.GET, lockRef.path, uid)
        )
    }

    fun observeCloudinaryConfig(): Flow<Pair<String, String>> = flow {
        requireUserId()
        val docRef = db.collection("app_config").document("cloudinary")
        emitAll(
            docRef.snapshots()
                .map { snap ->
                    val cloudName = snap.getString("cloudName")?.trim().orEmpty()
                    val uploadPreset = snap.getString("uploadPreset")?.trim().orEmpty()
                    if (cloudName.isNotBlank() && uploadPreset.isNotBlank()) {
                        CloudinaryUploader.updateRuntimeConfig(appContext, cloudName, uploadPreset)
                    }
                    CloudinaryUploader.currentCloudName() to CloudinaryUploader.currentUploadPreset()
                }
                .catch {
                    emit(CloudinaryUploader.currentCloudName() to CloudinaryUploader.currentUploadPreset())
                }
        )
    }

    suspend fun refreshCloudinaryConfigOnce() {
        try {
            requireUserId()
            val snap = db.collection("app_config").document("cloudinary").get().await()
            val cloudName = snap.getString("cloudName")?.trim().orEmpty()
            val uploadPreset = snap.getString("uploadPreset")?.trim().orEmpty()
            if (cloudName.isNotBlank() && uploadPreset.isNotBlank()) {
                CloudinaryUploader.updateRuntimeConfig(appContext, cloudName, uploadPreset)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    suspend fun saveCloudinaryConfig(cloudName: String, uploadPreset: String): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val cleanCloud = cloudName.trim().take(120)
        val cleanPreset = uploadPreset.trim().take(120)
        if (cleanCloud.isBlank() || cleanPreset.isBlank()) {
            return Result.failure(IllegalArgumentException("Cloud Name dan Upload Preset wajib diisi."))
        }
        val docRef = db.collection("app_config").document("cloudinary")
        return try {
            docRef.set(
                mapOf(
                    "cloudName" to cleanCloud,
                    "uploadPreset" to cleanPreset,
                    "updatedBy" to uid,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            CloudinaryUploader.updateRuntimeConfig(appContext, cleanCloud, cleanPreset)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    private fun docCreatedAtTimestamp(doc: DocumentSnapshot): Timestamp =
        doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: Timestamp(0, 0)

    private fun sortDocsDesc(docs: List<DocumentSnapshot>): List<DocumentSnapshot> =
        docs.sortedByDescending { docCreatedAtTimestamp(it) }

    private fun sortDocsAsc(docs: List<DocumentSnapshot>): List<DocumentSnapshot> =
        docs.sortedBy { docCreatedAtTimestamp(it) }

    fun createUsersPager(isAdmin: Boolean): FirestorePager<UserEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val comparator = compareByDescending<UserEntity> { it.primaryAdmin }
            .thenByDescending { it.role.equals("ADMIN", ignoreCase = true) }
            .thenBy { it.fullName.lowercase() }

        return if (isAdmin) {
            PaginatedFirestoreSource(
                collectionPath = "users",
                uid = uid,
                primaryQuery = db.collection("users").orderBy("createdAt", Query.Direction.DESCENDING),
                fallbackQuery = db.collection("users"),
                pageSize = PaginatedFirestoreSource.USERS_PAGE_SIZE,
                mapper = ::snapshotToUser,
                sorter = { it.sortedWith(comparator) }
            )
        } else {
            val dirPager = PaginatedFirestoreSource(
                collectionPath = "user_directory",
                uid = uid,
                primaryQuery = db.collection("user_directory")
                    .whereEqualTo("visibility", "PUBLIC")
                    .orderBy("createdAt", Query.Direction.DESCENDING),
                fallbackQuery = db.collection("user_directory")
                    .whereEqualTo("visibility", "PUBLIC"),
                pageSize = PaginatedFirestoreSource.USERS_PAGE_SIZE,
                mapper = ::snapshotToDirectoryUser
            )
            val selfFlow = db.collection("users").document(uid)
                .snapshots()
                .map { snap -> if (snap.exists()) snapshotToUser(snap) else null }
                .logAndRethrow(OperationType.GET, "users/$uid", uid)

            object : FirestorePager<UserEntity> {
                override val flow: Flow<PagedResult<UserEntity>> =
                    combine(dirPager.flow, selfFlow) { dirPage, selfUser ->
                        val merged = if (selfUser == null) {
                            dirPage.items
                        } else {
                            val updated = dirPage.items.map { if (it.uid == selfUser.uid) selfUser else it }
                            if (updated.any { it.uid == selfUser.uid }) updated else listOf(selfUser) + updated
                        }
                        dirPage.copy(items = merged.sortedWith(comparator))
                    }

                override suspend fun loadMore(): Int = dirPager.loadMore()
                override fun reset() = dirPager.reset()
            }
        }
    }

    fun observeUsers(isAdmin: Boolean): Flow<List<UserEntity>> =
        createUsersPager(isAdmin).flow.map { it.items }

    fun createCitizensPager(isAdmin: Boolean): FirestorePager<CitizenEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val (primary, fallback, path) = if (isAdmin) {
            Triple(
                db.collection("citizens").orderBy("createdAt", Query.Direction.DESCENDING),
                db.collection("citizens"),
                "citizens"
            )
        } else {
            val base = db.collection("citizen_directory").whereEqualTo("visibility", "PUBLIC")
            Triple(
                base.orderBy("createdAt", Query.Direction.DESCENDING),
                base,
                "citizen_directory"
            )
        }
        return PaginatedFirestoreSource(
            collectionPath = path,
            uid = uid,
            primaryQuery = primary,
            fallbackQuery = fallback,
            pageSize = PaginatedFirestoreSource.DEFAULT_PAGE_SIZE,
            mapper = ::snapshotToCitizen,
            sorter = { list -> list.sortedBy { it.name.lowercase() } }
        )
    }

    fun observeCitizens(isAdmin: Boolean): Flow<List<CitizenEntity>> =
        createCitizensPager(isAdmin).flow.map { it.items }

    fun createLettersPager(isAdmin: Boolean): FirestorePager<LetterEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val base: Query = if (isAdmin) {
            db.collection("letters")
        } else {
            db.collection("letters").whereEqualTo("userId", uid)
        }
        return PaginatedFirestoreSource(
            collectionPath = "letters",
            uid = uid,
            primaryQuery = base.orderBy("createdAt", Query.Direction.DESCENDING),
            fallbackQuery = base,
            pageSize = PaginatedFirestoreSource.DEFAULT_PAGE_SIZE,
            docSorter = ::sortDocsDesc,
            mapper = ::snapshotToLetter
        )
    }

    fun observeLetters(isAdmin: Boolean): Flow<List<LetterEntity>> =
        createLettersPager(isAdmin).flow.map { it.items }

    fun createComplaintsPager(): FirestorePager<ComplaintEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val base = db.collection("complaints").whereEqualTo("visibility", "PUBLIC")
        return PaginatedFirestoreSource(
            collectionPath = "complaints",
            uid = uid,
            primaryQuery = base.orderBy("createdAt", Query.Direction.DESCENDING),
            fallbackQuery = base,
            pageSize = PaginatedFirestoreSource.DEFAULT_PAGE_SIZE,
            docSorter = ::sortDocsDesc,
            mapper = ::snapshotToComplaint
        )
    }

    fun observeComplaints(): Flow<List<ComplaintEntity>> =
        createComplaintsPager().flow.map { it.items }

    suspend fun createComplaintRepliesPager(complaintLongId: Long): FirestorePager<ComplaintReplyEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val docId = resolveDocId("complaints", complaintLongId) ?: return EmptyFirestorePager()
        val path = "complaints/$docId/replies"
        val base = db.collection("complaints").document(docId)
            .collection("replies")
            .whereEqualTo("visibility", "PUBLIC")
        return PaginatedFirestoreSource(
            collectionPath = path,
            uid = uid,
            primaryQuery = base.orderBy("createdAt", Query.Direction.DESCENDING),
            fallbackQuery = base,
            pageSize = PaginatedFirestoreSource.DEFAULT_PAGE_SIZE,
            docSorter = ::sortDocsAsc,
            mapper = { doc -> snapshotToComplaintReply(doc, complaintLongId) }
        )
    }

    fun observeComplaintReplies(complaintLongId: Long): Flow<List<ComplaintReplyEntity>> = flow {
        val pager = createComplaintRepliesPager(complaintLongId)
        emitAll(pager.flow.map { it.items })
    }

    fun createFinancesPager(): FirestorePager<FinanceEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val base = db.collection("finances").whereEqualTo("visibility", "PUBLIC")
        return PaginatedFirestoreSource(
            collectionPath = "finances",
            uid = uid,
            primaryQuery = base.orderBy("createdAt", Query.Direction.DESCENDING),
            fallbackQuery = base,
            pageSize = PaginatedFirestoreSource.DEFAULT_PAGE_SIZE,
            docSorter = ::sortDocsDesc,
            mapper = ::snapshotToFinance
        )
    }

    fun observeFinances(): Flow<List<FinanceEntity>> =
        createFinancesPager().flow.map { it.items }

    fun createBillsPager(isAdmin: Boolean): FirestorePager<BillEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val base: Query = if (isAdmin) {
            db.collection("bills")
        } else {
            db.collection("bills").whereEqualTo("userId", uid)
        }
        return PaginatedFirestoreSource(
            collectionPath = "bills",
            uid = uid,
            primaryQuery = base.orderBy("createdAt", Query.Direction.DESCENDING),
            fallbackQuery = base,
            pageSize = PaginatedFirestoreSource.DEFAULT_PAGE_SIZE,
            docSorter = ::sortDocsDesc,
            mapper = ::snapshotToBill
        )
    }

    fun observeBills(isAdmin: Boolean): Flow<List<BillEntity>> =
        createBillsPager(isAdmin).flow.map { it.items }

    fun createUmkmPager(): FirestorePager<UmkmEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val base = db.collection("umkm_products").whereEqualTo("visibility", "PUBLIC")
        return PaginatedFirestoreSource(
            collectionPath = "umkm_products",
            uid = uid,
            primaryQuery = base.orderBy("createdAt", Query.Direction.DESCENDING),
            fallbackQuery = base,
            pageSize = PaginatedFirestoreSource.DEFAULT_PAGE_SIZE,
            docSorter = ::sortDocsDesc,
            mapper = ::snapshotToUmkm
        )
    }

    fun observeUmkm(): Flow<List<UmkmEntity>> =
        createUmkmPager().flow.map { it.items }

    fun createOrphansPager(): FirestorePager<OrphanEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val base = db.collection("orphans").whereEqualTo("visibility", "PUBLIC")
        return PaginatedFirestoreSource(
            collectionPath = "orphans",
            uid = uid,
            primaryQuery = base.orderBy("createdAt", Query.Direction.DESCENDING),
            fallbackQuery = base,
            pageSize = PaginatedFirestoreSource.DEFAULT_PAGE_SIZE,
            mapper = ::snapshotToOrphan,
            sorter = { list -> list.sortedBy { it.name.lowercase() } }
        )
    }

    fun observeOrphans(): Flow<List<OrphanEntity>> =
        createOrphansPager().flow.map { it.items }

    fun createNewsPager(): FirestorePager<NewsEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val base = db.collection("news").whereEqualTo("visibility", "PUBLIC")
        return PaginatedFirestoreSource(
            collectionPath = "news",
            uid = uid,
            primaryQuery = base.orderBy("createdAt", Query.Direction.DESCENDING),
            fallbackQuery = base,
            pageSize = PaginatedFirestoreSource.DEFAULT_PAGE_SIZE,
            docSorter = ::sortDocsDesc,
            mapper = ::snapshotToNews
        )
    }

    fun observeNews(): Flow<List<NewsEntity>> =
        createNewsPager().flow.map { it.items }

    fun createProjectsPager(): FirestorePager<DevelopmentProjectEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val base = db.collection("development_projects").whereEqualTo("visibility", "PUBLIC")
        return PaginatedFirestoreSource(
            collectionPath = "development_projects",
            uid = uid,
            primaryQuery = base.orderBy("createdAt", Query.Direction.ASCENDING),
            fallbackQuery = base,
            pageSize = PaginatedFirestoreSource.DEFAULT_PAGE_SIZE,
            docSorter = ::sortDocsAsc,
            mapper = ::snapshotToProject
        )
    }

    fun observeProjects(): Flow<List<DevelopmentProjectEntity>> =
        createProjectsPager().flow.map { it.items }

    fun createChatMessagesPager(): FirestorePager<ChatMessageEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val base = db.collection("chat_messages").whereArrayContains("participants", uid)
        return PaginatedFirestoreSource(
            collectionPath = "chat_messages",
            uid = uid,
            primaryQuery = base.orderBy("createdAt", Query.Direction.DESCENDING),
            fallbackQuery = base,
            pageSize = PaginatedFirestoreSource.CHAT_PAGE_SIZE,
            docSorter = ::sortDocsAsc,
            mapper = { doc -> snapshotToChatMessage(doc, uid) }
        )
    }

    fun observeChatMessages(): Flow<List<ChatMessageEntity>> =
        createChatMessagesPager().flow.map { it.items }

    fun createNotificationsPager(isAdmin: Boolean): FirestorePager<NotificationItemEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }

        fun subPager(query: Query): PaginatedFirestoreSource<DocumentSnapshot> =
            PaginatedFirestoreSource(
                collectionPath = "notifications",
                uid = uid,
                primaryQuery = query.orderBy("createdAt", Query.Direction.DESCENDING),
                fallbackQuery = query,
                pageSize = PaginatedFirestoreSource.DEFAULT_PAGE_SIZE,
                mapper = { it }
            )

        val personalPager = subPager(db.collection("notifications").whereEqualTo("recipientUid", uid))
        val broadcastPager = subPager(db.collection("notifications").whereEqualTo("targetRole", "ALL"))
        val adminPager = if (isAdmin) {
            subPager(db.collection("notifications").whereEqualTo("targetRole", "ADMIN"))
        } else {
            null
        }
        val activeSubPagers = listOfNotNull(personalPager, broadcastPager, adminPager)

        return object : FirestorePager<NotificationItemEntity> {
            override val flow: Flow<PagedResult<NotificationItemEntity>> =
                combine(activeSubPagers.map { it.flow }) { results ->
                    val mergedDocs = LinkedHashMap<String, DocumentSnapshot>()
                    results.forEach { page ->
                        page.items.forEach { doc -> mergedDocs[doc.id] = doc }
                    }
                    val sortedNotifications = sortDocsDesc(mergedDocs.values.toList())
                        .map { snapshotToNotification(it) }
                    PagedResult(
                        items = sortedNotifications,
                        hasMore = results.any { it.hasMore },
                        isLoadingMore = results.any { it.isLoadingMore }
                    )
                }

            override suspend fun loadMore(): Int {
                var totalFetched = 0
                activeSubPagers.forEach { pager ->
                    totalFetched += pager.loadMore()
                }
                return totalFetched
            }

            override fun reset() {
                activeSubPagers.forEach { it.reset() }
            }
        }
    }

    fun observeNotifications(isAdmin: Boolean): Flow<List<NotificationItemEntity>> =
        createNotificationsPager(isAdmin).flow.map { it.items }

    fun createBansosProgramsPager(): FirestorePager<BansosProgramEntity> {
        val uid = try { requireUserId() } catch (_: Exception) { return EmptyFirestorePager() }
        val base = db.collection("bansos_programs").whereEqualTo("visibility", "PUBLIC")
        return PaginatedFirestoreSource(
            collectionPath = "bansos_programs",
            uid = uid,
            primaryQuery = base.orderBy("createdAt", Query.Direction.ASCENDING),
            fallbackQuery = base,
            pageSize = PaginatedFirestoreSource.DEFAULT_PAGE_SIZE,
            docSorter = ::sortDocsAsc,
            mapper = ::snapshotToBansosProgram
        )
    }

    fun observeBansosPrograms(): Flow<List<BansosProgramEntity>> =
        createBansosProgramsPager().flow.map { it.items }

    // --- MUTATIONS (All return Result<T>, rethrow CancellationException, log via handleFirestoreError) ---

    suspend fun updateProfile(
        previousUser: UserEntity,
        name: String,
        username: String,
        phone: String,
        address: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val userDocRef = db.collection("users").document(uid)
        val dirDocRef = db.collection("user_directory").document(uid)

        return try {
            val cleanName = name.trim().replace(Regex("\\s+"), " ").take(120)
            val nameSlug = normalizeNameSlug(cleanName)
            require(cleanName.length >= 2 && nameSlug.isNotBlank()) { "Nama lengkap minimal 2 karakter." }
            val cleanPhone = phone.trim().take(30)
            val directoryDocs = fetchPublicDirectoryDocs()

            if (isNameOrSlugTakenByOther(cleanName, uid, directoryDocs)) {
                return Result.failure(
                    IllegalArgumentException(
                        "Nama \"$cleanName\" sudah digunakan pengguna lain. Gunakan nama berbeda agar data tidak tertukar."
                    )
                )
            }

            val rawInputUsername = username.trim()
                .lowercase()
                .replace(Regex("[^a-z0-9._-]"), "")
                .take(60)
            val cleanUsername = if (rawInputUsername.isNotBlank() && !isPhoneLikeUsername(rawInputUsername, cleanPhone)) {
                if (isUsernameTakenByOther(rawInputUsername, uid, directoryDocs)) {
                    return Result.failure(
                        IllegalArgumentException(
                            "Username \"@$rawInputUsername\" sudah digunakan pengguna lain. Gunakan username yang berbeda."
                        )
                    )
                }
                rawInputUsername
            } else {
                resolveUniqueUsernameForUser(
                    preferredUsername = "",
                    fullName = cleanName,
                    phone = cleanPhone,
                    fallbackEmail = auth.currentUser?.email.orEmpty(),
                    uid = uid,
                    directoryDocs = directoryDocs
                )
            }
            val cleanAddress = address.trim().take(250)

            val batch = db.batch()
            batch.update(
                userDocRef,
                mapOf(
                    "fullName" to cleanName,
                    "username" to cleanUsername,
                    "phone" to cleanPhone,
                    "address" to cleanAddress,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                dirDocRef,
                mapOf(
                    "fullName" to cleanName,
                    "username" to cleanUsername,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )

            batch.commit().await()
            val currentAuthEmail = auth.currentUser?.email.orEmpty()
            val newAliasesToKeep = setOfNotNull(
                normalizeNameSlug(cleanName).takeIf { it.isNotBlank() },
                normalizeNameSlug(cleanUsername).takeIf { it.isNotBlank() }
            )
            if (normalizeNameSlug(previousUser.fullName) !in newAliasesToKeep) {
                cleanupChangedAlias(previousUser.fullName, cleanName, "name_", uid, ::normalizeNameSlug)
            }
            if (normalizeNameSlug(previousUser.username) !in newAliasesToKeep) {
                cleanupChangedAlias(previousUser.username, cleanUsername, "name_", uid, ::normalizeNameSlug)
            }
            cleanupChangedAlias(previousUser.phone, cleanPhone, "phone_", uid, ::normalizePhoneDigits)
            upsertLoginAliases(
                authEmail = currentAuthEmail,
                fullName = cleanName,
                phone = cleanPhone,
                username = cleanUsername
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, userDocRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateAvatar(avatarUrl: String): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val userDocRef = db.collection("users").document(uid)
        val dirDocRef = db.collection("user_directory").document(uid)
        return try {
            val cloudAvatarUrl = uploadImageToCloud(
                rawImageUrl = avatarUrl,
                folder = "desa_ukir/avatars",
                uid = uid,
                visibility = "PUBLIC",
                allowedUids = listOf(uid),
                maxDimension = 512,
                maxBytes = 350_000
            )
            val batch = db.batch()
            batch.update(userDocRef, mapOf("avatarUrl" to cloudAvatarUrl, "updatedAt" to FieldValue.serverTimestamp()))
            batch.update(dirDocRef, mapOf("avatarUrl" to cloudAvatarUrl, "updatedAt" to FieldValue.serverTimestamp()))
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, userDocRef.path)
            Result.failure(e)
        }
    }

    suspend fun changeUserRole(targetUser: UserEntity, newRole: String, actorName: String): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        if (targetUser.primaryAdmin) {
            return Result.failure(IllegalStateException("Akun Admin Utama dilindungi dan tidak dapat diubah oleh siapa pun."))
        }
        val targetUid = targetUser.uid.ifBlank { resolveDocId("users", targetUser.id) ?: "" }
        if (targetUid.isBlank()) return Result.failure(IllegalArgumentException("UID pengguna tidak ditemukan."))
        val userDocRef = db.collection("users").document(targetUid)
        val dirDocRef = db.collection("user_directory").document(targetUid)
        val adminDocRef = db.collection("admins").document(targetUid)

        return try {
            val batch = db.batch()
            if (newRole == "ADMIN") {
                batch.set(
                    adminDocRef,
                    mapOf(
                        "uid" to targetUid,
                        "grantedBy" to uid,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.delete(adminDocRef)
            }
            batch.update(userDocRef, mapOf("role" to newRole, "updatedAt" to FieldValue.serverTimestamp()))
            batch.update(dirDocRef, mapOf("role" to newRole, "updatedAt" to FieldValue.serverTimestamp()))

            // Notify target user and all admins
            val notifTargetRef = db.collection("notifications").document()
            batch.set(
                notifTargetRef,
                buildNotificationMap(
                    userId = uid,
                    recipientUid = targetUid,
                    targetRole = "USER",
                    title = "Hak Akses Diperbarui",
                    message = "Peran untuk ${targetUser.fullName} telah diubah menjadi $newRole oleh $actorName.",
                    type = "ROLE_CHANGE",
                    referenceId = targetUid,
                    senderName = "",
                    targetRecipient = targetUser.fullName
                )
            )
            val notifAdminRef = db.collection("notifications").document()
            batch.set(
                notifAdminRef,
                buildNotificationMap(
                    userId = uid,
                    recipientUid = "",
                    targetRole = "ADMIN",
                    title = "Hak Akses Diperbarui",
                    message = "Peran untuk ${targetUser.fullName} telah diubah menjadi $newRole oleh $actorName.",
                    type = "ROLE_CHANGE",
                    referenceId = targetUid,
                    senderName = "",
                    targetRecipient = "ROLE:ADMIN"
                )
            )

            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, userDocRef.path)
            Result.failure(e)
        }
    }

    suspend fun createAdminAccountRecord(
        targetUid: String,
        authEmail: String,
        fullName: String,
        phone: String,
        address: String
    ): Result<UserEntity> {
        val actorUid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        if (targetUid.isBlank()) return Result.failure(IllegalArgumentException("UID akun admin tidak valid."))
        val userDocRef = db.collection("users").document(targetUid)
        val dirDocRef = db.collection("user_directory").document(targetUid)
        val adminDocRef = db.collection("admins").document(targetUid)

        return try {
            val cleanName = fullName.trim().take(120)
            require(cleanName.isNotBlank()) { "Nama lengkap wajib diisi." }
            val cleanPhone = phone.trim().take(30)
            val cleanAddress = address.trim().ifBlank { "Balai Desa Bangunrejo" }.take(250)
            val cleanUsername = firstNameUsername(cleanName, authEmail)

            val batch = db.batch()
            batch.set(
                userDocRef,
                mapOf(
                    "userId" to targetUid,
                    "username" to cleanUsername,
                    "fullName" to cleanName,
                    "phone" to cleanPhone,
                    "address" to cleanAddress,
                    "role" to "ADMIN",
                    "verified" to true,
                    "primaryAdmin" to false,
                    "avatarUrl" to "",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                dirDocRef,
                mapOf(
                    "userId" to targetUid,
                    "username" to cleanUsername,
                    "fullName" to cleanName,
                    "role" to "ADMIN",
                    "verified" to true,
                    "primaryAdmin" to false,
                    "avatarUrl" to "",
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                adminDocRef,
                mapOf(
                    "uid" to targetUid,
                    "grantedBy" to actorUid,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()

            upsertLoginAliases(
                authEmail = authEmail,
                fullName = cleanName,
                phone = cleanPhone,
                username = cleanUsername,
                targetUid = targetUid
            )

            Result.success(
                UserEntity(
                    id = stableId("users", targetUid),
                    username = cleanUsername,
                    fullName = cleanName,
                    phone = cleanPhone,
                    address = cleanAddress,
                    role = "ADMIN",
                    isVerified = true,
                    avatarUrl = "",
                    uid = targetUid,
                    primaryAdmin = false
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, userDocRef.path)
            Result.failure(e)
        }
    }

    suspend fun commitFirstPrimaryAdminSetup(
        authEmail: String,
        fullName: String,
        phone: String,
        address: String
    ): Result<UserEntity> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val lockRef = db.collection("app_config").document("primary_admin")
        val userDocRef = db.collection("users").document(uid)
        val dirDocRef = db.collection("user_directory").document(uid)
        val adminDocRef = db.collection("admins").document(uid)

        return try {
            val cleanName = fullName.trim().take(120)
            require(cleanName.isNotBlank()) { "Nama lengkap wajib diisi." }
            val cleanPhone = phone.trim().take(30)
            val cleanAddress = address.trim().ifBlank { "Balai Desa Bangunrejo" }.take(250)
            val cleanUsername = firstNameUsername(cleanName, authEmail)

            val batch = db.batch()
            batch.set(
                lockRef,
                mapOf(
                    "uid" to uid,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                adminDocRef,
                mapOf(
                    "uid" to uid,
                    "grantedBy" to uid,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                userDocRef,
                mapOf(
                    "userId" to uid,
                    "username" to cleanUsername,
                    "fullName" to cleanName,
                    "phone" to cleanPhone,
                    "address" to cleanAddress,
                    "role" to "ADMIN",
                    "verified" to true,
                    "primaryAdmin" to true,
                    "avatarUrl" to "",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                dirDocRef,
                mapOf(
                    "userId" to uid,
                    "username" to cleanUsername,
                    "fullName" to cleanName,
                    "role" to "ADMIN",
                    "verified" to true,
                    "primaryAdmin" to true,
                    "avatarUrl" to "",
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()

            upsertLoginAliases(
                authEmail = authEmail,
                fullName = cleanName,
                phone = cleanPhone,
                username = cleanUsername,
                targetUid = uid
            )

            Result.success(
                UserEntity(
                    id = stableId("users", uid),
                    username = cleanUsername,
                    fullName = cleanName,
                    phone = cleanPhone,
                    address = cleanAddress,
                    role = "ADMIN",
                    isVerified = true,
                    avatarUrl = "",
                    uid = uid,
                    primaryAdmin = true
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, lockRef.path)
            Result.failure(e)
        }
    }

    suspend fun claimPrimaryAdminForCurrentUser(): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val lockRef = db.collection("app_config").document("primary_admin")
        val adminDocRef = db.collection("admins").document(uid)
        val userDocRef = db.collection("users").document(uid)
        val dirDocRef = db.collection("user_directory").document(uid)

        return try {
            val existingLock = lockRef.get().await()
            if (existingLock.exists()) {
                return Result.failure(
                    IllegalStateException("Akun Admin Utama sudah pernah dibuat dan terkunci permanen.")
                )
            }
            val userSnap = userDocRef.get().await()
            val dirSnap = dirDocRef.get().await()
            val fallbackEmail = auth.currentUser?.email.orEmpty()
            val fallbackName = (userSnap.getString("fullName")
                ?: auth.currentUser?.displayName
                ?: "Admin Utama Desa").trim().ifBlank { "Admin Utama Desa" }.take(120)
            val fallbackPhone = (userSnap.getString("phone") ?: "").trim().take(30)
            val fallbackAddress = (userSnap.getString("address") ?: "").trim().ifBlank { "Balai Desa Bangunrejo" }.take(250)
            val fallbackUsername = resolveUsername(
                rawUsername = userSnap.getString("username").orEmpty(),
                fullName = fallbackName,
                phone = fallbackPhone,
                fallbackEmail = fallbackEmail
            )
            val fallbackAvatar = (userSnap.getString("avatarUrl") ?: auth.currentUser?.photoUrl?.toString() ?: "").take(1000)

            val batch = db.batch()
            batch.set(
                lockRef,
                mapOf(
                    "uid" to uid,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                adminDocRef,
                mapOf(
                    "uid" to uid,
                    "grantedBy" to uid,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            if (userSnap.exists()) {
                batch.update(
                    userDocRef,
                    mapOf(
                        "role" to "ADMIN",
                        "primaryAdmin" to true,
                        "verified" to true,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.set(
                    userDocRef,
                    mapOf(
                        "userId" to uid,
                        "username" to fallbackUsername,
                        "fullName" to fallbackName,
                        "phone" to fallbackPhone,
                        "address" to fallbackAddress,
                        "role" to "ADMIN",
                        "verified" to true,
                        "primaryAdmin" to true,
                        "avatarUrl" to fallbackAvatar,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            if (dirSnap.exists()) {
                batch.update(
                    dirDocRef,
                    mapOf(
                        "role" to "ADMIN",
                        "primaryAdmin" to true,
                        "verified" to true,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.set(
                    dirDocRef,
                    mapOf(
                        "userId" to uid,
                        "username" to fallbackUsername,
                        "fullName" to fallbackName,
                        "role" to "ADMIN",
                        "verified" to true,
                        "primaryAdmin" to true,
                        "avatarUrl" to fallbackAvatar,
                        "visibility" to "PUBLIC",
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, lockRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteUser(targetUser: UserEntity): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        if (targetUser.primaryAdmin) {
            return Result.failure(IllegalStateException("Akun Admin Utama dilindungi dan tidak dapat dihapus oleh siapa pun."))
        }
        val targetUid = targetUser.uid.ifBlank { resolveDocId("users", targetUser.id) ?: "" }
        if (targetUid.isBlank()) return Result.failure(IllegalArgumentException("UID pengguna tidak ditemukan."))
        val userDocRef = db.collection("users").document(targetUid)
        return try {
            val batch = db.batch()
            batch.set(
                db.collection("deleted_users").document(targetUid),
                mapOf(
                    "userId" to targetUid,
                    "deletedBy" to uid,
                    "deletedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.delete(userDocRef)
            batch.delete(db.collection("user_directory").document(targetUid))
            batch.delete(db.collection("admins").document(targetUid))
            val notifRef = db.collection("notifications").document()
            batch.set(
                notifRef,
                buildNotificationMap(
                    userId = uid,
                    recipientUid = "",
                    targetRole = "ADMIN",
                    title = "Pengguna Dihapus",
                    message = "Akun pengguna ${targetUser.fullName} telah dihapus oleh Administrator.",
                    type = "ANNOUNCEMENT",
                    referenceId = "",
                    senderName = "",
                    targetRecipient = "ROLE:ADMIN"
                )
            )
            batch.commit().await()
            cleanupAliasesForDeletedUser(targetUid, targetUser)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, userDocRef.path)
            Result.failure(e)
        }
    }

    private suspend fun cleanupAliasesForDeletedUser(targetUid: String, targetUser: UserEntity) {
        val candidateIds = buildList {
            val phoneDigits = normalizePhoneDigits(targetUser.phone)
            if (phoneDigits.length >= 6) add("phone_$phoneDigits".take(128))
            val nameSlug = normalizeNameSlug(targetUser.fullName)
            if (nameSlug.isNotBlank()) add("name_$nameSlug".take(128))
            val usernameSlug = normalizeNameSlug(targetUser.username)
            if (usernameSlug.isNotBlank()) add("name_$usernameSlug".take(128))
        }.distinct()

        for (aliasId in candidateIds) {
            try {
                val aliasRef = db.collection("login_aliases").document(aliasId)
                val snap = aliasRef.get().await()
                if (snap.exists() && snap.getString("userId") == targetUid) {
                    aliasRef.delete().await()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("FirestoreDesaRepository", "Alias cleanup skipped on delete for $aliasId: ${e.message}")
            }
        }
    }

    suspend fun addCitizen(
        name: String,
        nik: String,
        noKk: String,
        address: String,
        rt: String,
        rw: String,
        familyRatio: String,
        gender: String,
        birthInfo: String,
        occupation: String,
        religion: String,
        bansos: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("citizens").document()
        val dirRef = db.collection("citizen_directory").document(docRef.id)
        return try {
            val cleanName = name.trim().take(120)
            require(cleanName.isNotBlank()) { "Nama warga tidak boleh kosong." }
            val cleanAddress = address.trim().ifBlank { "Desa Bangunrejo" }.take(250)
            val cleanRt = rt.trim().ifBlank { "01" }.take(10)
            val cleanRw = rw.trim().ifBlank { "04" }.take(10)
            val cleanRatio = familyRatio.trim().ifBlank { "1 / 4" }.take(20)
            val cleanGender = gender.trim().ifBlank { "Laki-laki" }.take(30)
            val cleanOccupation = occupation.trim().take(100)
            val cleanReligion = religion.trim().ifBlank { "Islam" }.take(50)
            val cleanBansos = bansos.trim().ifBlank { "Non-Bansos" }.take(100)

            val batch = db.batch()
            batch.set(
                docRef,
                mapOf(
                    "userId" to uid,
                    "nik" to nik.trim().take(32),
                    "noKk" to noKk.trim().take(32),
                    "name" to cleanName,
                    "address" to cleanAddress,
                    "rt" to cleanRt,
                    "rw" to cleanRw,
                    "familyRatio" to cleanRatio,
                    "gender" to cleanGender,
                    "birthInfo" to birthInfo.trim().take(120),
                    "occupation" to cleanOccupation,
                    "religion" to cleanReligion,
                    "bansosStatus" to cleanBansos,
                    "verified" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                dirRef,
                mapOf(
                    "userId" to uid,
                    "name" to cleanName,
                    "address" to cleanAddress,
                    "rt" to cleanRt,
                    "rw" to cleanRw,
                    "familyRatio" to cleanRatio,
                    "gender" to cleanGender,
                    "occupation" to cleanOccupation,
                    "religion" to cleanReligion,
                    "bansosStatus" to cleanBansos,
                    "verified" to true,
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun addCitizensBulk(rows: List<ParsedCitizenRow>): Result<Int> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val validRows = rows.mapNotNull { row ->
            val cleanName = row.name.trim().take(120)
            if (cleanName.isBlank()) null else row.copy(name = cleanName)
        }
        if (validRows.isEmpty()) {
            return Result.failure(IllegalArgumentException("Tidak ada data warga valid untuk diunggah."))
        }
        return try {
            var importedCount = 0
            // Each citizen writes 2 documents (citizens + citizen_directory); 150 * 2 = 300 <= 500 Firestore batch limit.
            validRows.chunked(150).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { row ->
                    val docRef = db.collection("citizens").document()
                    val dirRef = db.collection("citizen_directory").document(docRef.id)
                    val cleanName = row.name.trim().take(120)
                    val cleanNik = row.nik.trim().take(32)
                    val cleanNoKk = row.noKk.trim().take(32)
                    val cleanAddress = row.address.trim().ifBlank { "Desa Bangunrejo" }.take(250)
                    val cleanRt = row.rt.trim().ifBlank { "01" }.take(10)
                    val cleanRw = row.rw.trim().ifBlank { "04" }.take(10)
                    val cleanRatio = row.familyRatio.trim().ifBlank { "1 / 4" }.take(20)
                    val cleanGender = row.gender.trim().ifBlank { "Laki-laki" }.take(30)
                    val cleanBirthInfo = row.birthInfo.trim().take(120)
                    val cleanOccupation = row.occupation.trim().take(100)
                    val cleanReligion = row.religion.trim().ifBlank { "Islam" }.take(50)
                    val cleanBansos = row.bansosStatus.trim().ifBlank { "Non-Bansos" }.take(100)

                    batch.set(
                        docRef,
                        mapOf(
                            "userId" to uid,
                            "nik" to cleanNik,
                            "noKk" to cleanNoKk,
                            "name" to cleanName,
                            "address" to cleanAddress,
                            "rt" to cleanRt,
                            "rw" to cleanRw,
                            "familyRatio" to cleanRatio,
                            "gender" to cleanGender,
                            "birthInfo" to cleanBirthInfo,
                            "occupation" to cleanOccupation,
                            "religion" to cleanReligion,
                            "bansosStatus" to cleanBansos,
                            "verified" to true,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    batch.set(
                        dirRef,
                        mapOf(
                            "userId" to uid,
                            "name" to cleanName,
                            "address" to cleanAddress,
                            "rt" to cleanRt,
                            "rw" to cleanRw,
                            "familyRatio" to cleanRatio,
                            "gender" to cleanGender,
                            "occupation" to cleanOccupation,
                            "religion" to cleanReligion,
                            "bansosStatus" to cleanBansos,
                            "verified" to true,
                            "visibility" to "PUBLIC",
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.commit().await()
                importedCount += chunk.size
            }
            Result.success(importedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "citizens/bulk")
            Result.failure(e)
        }
    }

    suspend fun updateCitizen(
        citizen: CitizenEntity,
        name: String,
        nik: String,
        noKk: String,
        address: String,
        rt: String,
        rw: String,
        familyRatio: String,
        gender: String,
        birthInfo: String,
        occupation: String,
        religion: String,
        bansos: String
    ): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("citizens", citizen.id)
            ?: return Result.failure(IllegalArgumentException("ID warga tidak ditemukan."))
        val docRef = db.collection("citizens").document(docId)
        val dirRef = db.collection("citizen_directory").document(docId)
        return try {
            val cleanName = name.trim().take(120)
            require(cleanName.isNotBlank()) { "Nama warga tidak boleh kosong." }
            val cleanAddress = address.trim().ifBlank { "Desa Bangunrejo" }.take(250)
            val cleanRt = rt.trim().ifBlank { "01" }.take(10)
            val cleanRw = rw.trim().ifBlank { "04" }.take(10)
            val cleanRatio = familyRatio.trim().ifBlank { "1 / 4" }.take(20)
            val cleanGender = gender.trim().ifBlank { "Laki-laki" }.take(30)
            val cleanOccupation = occupation.trim().take(100)
            val cleanReligion = religion.trim().ifBlank { "Islam" }.take(50)
            val cleanBansos = bansos.trim().ifBlank { "Non-Bansos" }.take(100)

            val batch = db.batch()
            batch.update(
                docRef,
                mapOf(
                    "nik" to nik.trim().take(32),
                    "noKk" to noKk.trim().take(32),
                    "name" to cleanName,
                    "address" to cleanAddress,
                    "rt" to cleanRt,
                    "rw" to cleanRw,
                    "familyRatio" to cleanRatio,
                    "gender" to cleanGender,
                    "birthInfo" to birthInfo.trim().take(120),
                    "occupation" to cleanOccupation,
                    "religion" to cleanReligion,
                    "bansosStatus" to cleanBansos,
                    "verified" to citizen.isVerified,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                dirRef,
                mapOf(
                    "name" to cleanName,
                    "address" to cleanAddress,
                    "rt" to cleanRt,
                    "rw" to cleanRw,
                    "familyRatio" to cleanRatio,
                    "gender" to cleanGender,
                    "occupation" to cleanOccupation,
                    "religion" to cleanReligion,
                    "bansosStatus" to cleanBansos,
                    "verified" to citizen.isVerified,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteCitizen(citizen: CitizenEntity): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("citizens", citizen.id) ?: return Result.failure(IllegalArgumentException("ID warga tidak ditemukan."))
        val docRef = db.collection("citizens").document(docId)
        val dirRef = db.collection("citizen_directory").document(docId)
        return try {
            val batch = db.batch()
            batch.delete(docRef)
            batch.delete(dirRef)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun submitLetter(
        submitterName: String,
        letterType: String,
        purpose: String,
        citizenName: String,
        citizenNik: String,
        citizenBirthInfo: String,
        citizenGender: String,
        citizenReligion: String,
        citizenOccupation: String,
        citizenAddress: String,
        requestDate: String,
        letterNumber: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("letters").document()
        return try {
            val cleanSubmitter = submitterName.trim().take(120)
            val cleanCitizenName = citizenName.trim().take(120)
            val batch = db.batch()
            batch.set(
                docRef,
                mapOf(
                    "userId" to uid,
                    "submitterName" to cleanSubmitter,
                    "letterType" to letterType.trim().take(120),
                    "purpose" to purpose.trim().take(500),
                    "citizenName" to cleanCitizenName,
                    "citizenNik" to citizenNik.trim().take(32),
                    "citizenBirthInfo" to citizenBirthInfo.trim().take(120),
                    "citizenGender" to citizenGender.trim().take(30),
                    "citizenReligion" to citizenReligion.trim().take(50),
                    "citizenOccupation" to citizenOccupation.trim().take(100),
                    "citizenAddress" to citizenAddress.trim().take(250),
                    "status" to "MENUNGGU",
                    "requestDate" to requestDate.take(40),
                    "letterNumber" to letterNumber.take(80),
                    "adminNotes" to "Menunggu verifikasi berkas oleh pengurus desa",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            val notifRef = db.collection("notifications").document()
            val applicantLabel = cleanSubmitter.ifBlank { cleanCitizenName.ifBlank { "Warga" } }
            batch.set(
                notifRef,
                buildNotificationMap(
                    userId = uid,
                    recipientUid = "",
                    targetRole = "ADMIN",
                    title = "Pengajuan Surat Baru",
                    message = "$applicantLabel mengajukan $letterType untuk ${cleanCitizenName.ifBlank { applicantLabel }}.",
                    type = "LETTER",
                    referenceId = docRef.id,
                    senderName = cleanSubmitter,
                    targetRecipient = "ROLE:ADMIN"
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateLetterStatus(letter: LetterEntity, newStatus: String, notes: String): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("letters", letter.id) ?: return Result.failure(IllegalArgumentException("ID surat tidak ditemukan."))
        val docRef = db.collection("letters").document(docId)
        return try {
            val resolvedNotes = notes.ifEmpty {
                when (newStatus) {
                    "SELESAI" -> "Surat telah ditandatangani secara digital oleh Kepala Desa dan siap dicetak/diunduh."
                    "DIPROSES" -> "Berkas sedang diperiksa oleh Kaur Pemerintahan."
                    else -> "Pengajuan ditolak. Silakan hubungi pengurus RT."
                }
            }.take(500)
            val batch = db.batch()
            batch.update(
                docRef,
                mapOf(
                    "status" to newStatus,
                    "adminNotes" to resolvedNotes,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            if (letter.ownerUid.isNotBlank()) {
                val notifRef = db.collection("notifications").document()
                val statusTitle = when (newStatus) {
                    "SELESAI" -> "Pengajuan Surat Disetujui"
                    "DITOLAK" -> "Pengajuan Surat Ditolak"
                    else -> "Pembaruan Status Surat"
                }
                val statusMessage = when (newStatus) {
                    "SELESAI" -> "${letter.letterType} untuk ${letter.citizenName.ifBlank { "Anda" }} telah disetujui dan siap dilihat dokumennya."
                    "DITOLAK" -> "${letter.letterType} untuk ${letter.citizenName.ifBlank { "Anda" }} ditolak.${if (resolvedNotes.isNotBlank()) " Catatan: $resolvedNotes" else ""}"
                    else -> "Surat ${letter.letterType} status: $newStatus"
                }
                batch.set(
                    notifRef,
                    buildNotificationMap(
                        userId = uid,
                        recipientUid = letter.ownerUid,
                        targetRole = "USER",
                        title = statusTitle,
                        message = statusMessage,
                        type = "LETTER",
                        referenceId = docId,
                        senderName = "",
                        targetRecipient = "USER:${letter.ownerUid}"
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteLetter(id: Long): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("letters", id) ?: return Result.failure(IllegalArgumentException("ID surat tidak ditemukan."))
        val docRef = db.collection("letters").document(docId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun submitComplaint(
        title: String,
        description: String,
        category: String,
        imageUrl: String,
        authorName: String,
        authorAvatarUrl: String,
        dateStr: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("complaints").document()
        return try {
            val cloudImageUrl = uploadImageToCloud(
                rawImageUrl = imageUrl,
                folder = "desa_ukir/complaints",
                uid = uid,
                visibility = "PUBLIC",
                allowedUids = listOf(uid)
            )
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "title" to title.trim().take(200),
                    "description" to description.trim().take(2000),
                    "authorName" to authorName.trim().take(120),
                    "date" to dateStr.take(40),
                    "status" to "DIPROSES",
                    "category" to category.trim().ifBlank { "Umum" }.take(80),
                    "repliesCount" to 0,
                    "imageUrl" to cloudImageUrl,
                    "authorAvatarUrl" to authorAvatarUrl.trim().take(1000),
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateComplaintStatus(
        complaint: ComplaintEntity,
        newStatus: String,
        actorName: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("complaints", complaint.id) ?: return Result.failure(IllegalArgumentException("ID pengaduan tidak ditemukan."))
        val docRef = db.collection("complaints").document(docId)
        return try {
            val batch = db.batch()
            batch.update(
                docRef,
                mapOf(
                    "status" to newStatus,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            if (complaint.ownerUid.isNotBlank() && complaint.ownerUid != uid) {
                val notifRef = db.collection("notifications").document()
                batch.set(
                    notifRef,
                    buildNotificationMap(
                        userId = uid,
                        recipientUid = complaint.ownerUid,
                        targetRole = "USER",
                        title = "Status Pengaduan Diperbarui",
                        message = "$actorName memperbarui status laporan \"${complaint.title}\" menjadi $newStatus",
                        type = "COMPLAINT",
                        referenceId = docId,
                        senderName = actorName,
                        targetRecipient = "USER:${complaint.ownerUid}"
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun addComplaintReply(
        complaint: ComplaintEntity,
        senderName: String,
        senderRole: String,
        senderAvatarUrl: String,
        message: String,
        imageUrl: String,
        replyToSender: String,
        replyToMessage: String,
        timestamp: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("complaints", complaint.id) ?: return Result.failure(IllegalArgumentException("ID pengaduan tidak ditemukan."))
        val complaintRef = db.collection("complaints").document(docId)
        val replyRef = complaintRef.collection("replies").document()
        return try {
            val existingCommenterUids = try {
                complaintRef.collection("replies")
                    .whereEqualTo("visibility", "PUBLIC")
                    .limit(100)
                    .get()
                    .await()
                    .documents
                    .mapNotNull { it.getString("userId")?.takeIf { id -> id.isNotBlank() } }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }

            val adminUids = if (!senderRole.equals("ADMIN", ignoreCase = true)) {
                try {
                    db.collection("user_directory")
                        .whereEqualTo("visibility", "PUBLIC")
                        .limit(50)
                        .get()
                        .await()
                        .documents
                        .filter { (it.getString("role") ?: "").equals("ADMIN", ignoreCase = true) }
                        .mapNotNull { doc ->
                            doc.getString("userId")?.takeIf { it.isNotBlank() }
                                ?: doc.id.takeIf { it.isNotBlank() }
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            } else {
                emptyList()
            }

            val involvedUids = (buildSet {
                if (complaint.ownerUid.isNotBlank()) add(complaint.ownerUid)
                addAll(existingCommenterUids)
                addAll(adminUids)
            } - uid).take(450)

            val cloudImageUrl = uploadImageToCloud(
                rawImageUrl = imageUrl,
                folder = "desa_ukir/complaint_replies",
                uid = uid,
                visibility = "PUBLIC",
                allowedUids = listOf(uid)
            )
            val batch = db.batch()
            batch.set(
                replyRef,
                mapOf(
                    "userId" to uid,
                    "senderName" to senderName.trim().take(120),
                    "senderRole" to if (senderRole.equals("ADMIN", ignoreCase = true)) "ADMIN" else "WARGA",
                    "message" to message.trim().take(2000),
                    "timestamp" to timestamp.take(50),
                    "imageUrl" to cloudImageUrl,
                    "senderAvatarUrl" to senderAvatarUrl.trim().take(1000),
                    "replyToSender" to replyToSender.trim().take(120),
                    "replyToMessage" to replyToMessage.trim().take(500),
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                complaintRef,
                mapOf(
                    "repliesCount" to FieldValue.increment(1),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )

            val snippet = message.trim().take(120)
            val notifMsg = when {
                imageUrl.isNotBlank() && snippet.isBlank() ->
                    "$senderName mengirim gambar di pengaduan \"${complaint.title}\"."
                imageUrl.isNotBlank() ->
                    "$senderName berkomentar dengan gambar di \"${complaint.title}\": \"$snippet\""
                else ->
                    "$senderName mengomentari pengaduan \"${complaint.title}\": \"$snippet\""
            }
            involvedUids.forEach { targetUid ->
                val notifTitle = if (targetUid == complaint.ownerUid) {
                    "Tanggapan Laporan"
                } else {
                    "Komentar Baru di Pengaduan"
                }
                val notifRef = db.collection("notifications").document()
                batch.set(
                    notifRef,
                    buildNotificationMap(
                        userId = uid,
                        recipientUid = targetUid,
                        targetRole = "USER",
                        title = notifTitle,
                        message = notifMsg,
                        type = "COMPLAINT",
                        referenceId = docId,
                        senderName = senderName,
                        targetRecipient = "USER:$targetUid"
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, replyRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteComplaint(id: Long): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("complaints", id) ?: return Result.failure(IllegalArgumentException("ID pengaduan tidak ditemukan."))
        val docRef = db.collection("complaints").document(docId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun addFinanceTransaction(
        title: String,
        type: String,
        amount: Long,
        category: String,
        date: String,
        period: String,
        notes: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("finances").document()
        return try {
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "title" to title.trim().take(200),
                    "type" to if (type == "PENGELUARAN") "PENGELUARAN" else "PEMASUKAN",
                    "amount" to amount.coerceAtLeast(0L),
                    "category" to category.trim().ifBlank { "Kas Desa" }.take(100),
                    "date" to date.take(40),
                    "period" to period.take(60),
                    "notes" to notes.trim().take(500),
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteFinance(id: Long): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("finances", id) ?: return Result.failure(IllegalArgumentException("ID transaksi tidak ditemukan."))
        val docRef = db.collection("finances").document(docId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun addBill(
        targetUid: String,
        targetUserName: String,
        monthYear: String,
        amount: Long,
        status: String = "PENDING",
        paymentDate: String = "",
        periodStr: String = "",
        paymentMethod: String = "Transfer Bank / QRIS"
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val cleanMonthYear = monthYear.trim().take(60)
        if (cleanMonthYear.isBlank()) {
            return Result.failure(IllegalArgumentException("Periode atau nama iuran wajib diisi."))
        }
        if (amount !in 1L..100_000_000L) {
            return Result.failure(IllegalArgumentException("Nominal iuran harus antara Rp 1 dan Rp 100.000.000."))
        }
        val billOwnerUid = targetUid.trim().ifBlank { uid }.take(128)
        val normalizedStatus = if (status.equals("LUNAS", ignoreCase = true)) "LUNAS" else "PENDING"
        val resolvedPaymentDate = if (normalizedStatus == "LUNAS") paymentDate.trim().take(40) else ""
        val resolvedPaymentMethod = paymentMethod.trim().ifBlank { "Transfer Bank / QRIS" }.take(100)

        val billRef = db.collection("bills").document()
        return try {
            val batch = db.batch()
            batch.set(
                billRef,
                mapOf(
                    "userId" to billOwnerUid,
                    "monthYear" to cleanMonthYear,
                    "amount" to amount,
                    "status" to normalizedStatus,
                    "paymentDate" to resolvedPaymentDate,
                    "paymentMethod" to resolvedPaymentMethod,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            if (normalizedStatus == "LUNAS") {
                val payerLabel = targetUserName.trim().ifBlank { "Warga" }
                val financeRef = db.collection("finances").document()
                batch.set(
                    financeRef,
                    mapOf(
                        "userId" to uid,
                        "title" to "Iuran ($cleanMonthYear) - $payerLabel".take(200),
                        "type" to "PEMASUKAN",
                        "amount" to amount,
                        "category" to "Iuran Warga",
                        "date" to resolvedPaymentDate,
                        "period" to periodStr.take(60),
                        "notes" to "Pencatatan iuran digital",
                        "visibility" to "PUBLIC",
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            if (billOwnerUid != uid) {
                val notifRef = db.collection("notifications").document()
                batch.set(
                    notifRef,
                    buildNotificationMap(
                        userId = uid,
                        recipientUid = billOwnerUid,
                        targetRole = "USER",
                        title = if (normalizedStatus == "LUNAS") "Iuran Dicatat Lunas" else "Tagihan Iuran Baru",
                        message = if (normalizedStatus == "LUNAS") {
                            "Iuran $cleanMonthYear sebesar Rp $amount telah dicatat LUNAS."
                        } else {
                            "Tagihan iuran $cleanMonthYear sebesar Rp $amount telah ditambahkan."
                        },
                        type = "FINANCE",
                        referenceId = billRef.id,
                        senderName = "",
                        targetRecipient = targetUserName.trim().take(300)
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, billRef.path)
            Result.failure(e)
        }
    }

    suspend fun addBillsForUsers(
        targets: List<UserEntity>,
        monthYear: String,
        amount: Long,
        status: String = "PENDING",
        paymentDate: String = "",
        periodStr: String = "",
        paymentMethod: String = "Transfer Bank / QRIS"
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val cleanMonthYear = monthYear.trim().take(60)
        if (cleanMonthYear.isBlank()) {
            return Result.failure(IllegalArgumentException("Periode atau nama iuran wajib diisi."))
        }
        if (amount !in 1L..100_000_000L) {
            return Result.failure(IllegalArgumentException("Nominal iuran harus antara Rp 1 dan Rp 100.000.000."))
        }
        val validTargets = targets.filter { it.uid.isNotBlank() }.distinctBy { it.uid }
        if (validTargets.isEmpty()) {
            return addBill(uid, "", cleanMonthYear, amount, status, paymentDate, periodStr, paymentMethod)
        }
        val normalizedStatus = if (status.equals("LUNAS", ignoreCase = true)) "LUNAS" else "PENDING"
        val resolvedPaymentDate = if (normalizedStatus == "LUNAS") paymentDate.trim().take(40) else ""
        val resolvedPaymentMethod = paymentMethod.trim().ifBlank { "Transfer Bank / QRIS" }.take(100)

        return try {
            validTargets.chunked(150).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { target ->
                    val targetUid = target.uid.trim().take(128)
                    val billRef = db.collection("bills").document()
                    batch.set(
                        billRef,
                        mapOf(
                            "userId" to targetUid,
                            "monthYear" to cleanMonthYear,
                            "amount" to amount,
                            "status" to normalizedStatus,
                            "paymentDate" to resolvedPaymentDate,
                            "paymentMethod" to resolvedPaymentMethod,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    if (targetUid != uid) {
                        val notifRef = db.collection("notifications").document()
                        batch.set(
                            notifRef,
                            buildNotificationMap(
                                userId = uid,
                                recipientUid = targetUid,
                                targetRole = "USER",
                                title = if (normalizedStatus == "LUNAS") "Iuran Dicatat Lunas" else "Tagihan Iuran Baru",
                                message = if (normalizedStatus == "LUNAS") {
                                    "Iuran $cleanMonthYear sebesar Rp $amount telah dicatat LUNAS."
                                } else {
                                    "Tagihan iuran $cleanMonthYear sebesar Rp $amount telah ditambahkan."
                                },
                                type = "FINANCE",
                                referenceId = billRef.id,
                                senderName = "",
                                targetRecipient = target.fullName.trim().take(300)
                            )
                        )
                    }
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "bills")
            Result.failure(e)
        }
    }

    suspend fun deleteBill(id: Long): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("bills", id) ?: return Result.failure(IllegalArgumentException("ID tagihan tidak ditemukan."))
        val docRef = db.collection("bills").document(docId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun payBill(
        bill: BillEntity,
        payerName: String,
        dateStr: String,
        periodStr: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("bills", bill.id) ?: return Result.failure(IllegalArgumentException("ID tagihan tidak ditemukan."))
        val billRef = db.collection("bills").document(docId)
        val financeRef = db.collection("finances").document()
        val notifRef = db.collection("notifications").document()
        val targetRecipientUid = bill.ownerUid.trim().ifBlank { uid }.take(128)
        return try {
            val batch = db.batch()
            batch.update(
                billRef,
                mapOf(
                    "status" to "LUNAS",
                    "paymentDate" to dateStr.take(40),
                    "paymentMethod" to bill.paymentMethod.ifBlank { "Transfer Bank / QRIS" }.take(100),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                financeRef,
                mapOf(
                    "userId" to uid,
                    "title" to "Iuran Bulanan (${bill.monthYear}) - $payerName".take(200),
                    "type" to "PEMASUKAN",
                    "amount" to bill.amount.coerceAtLeast(0L),
                    "category" to "Iuran Warga",
                    "date" to dateStr.take(40),
                    "period" to periodStr.take(60),
                    "notes" to "Pembayaran iuran digital (${bill.paymentMethod.ifBlank { "Transfer Bank / QRIS" }})".take(500),
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                notifRef,
                buildNotificationMap(
                    userId = uid,
                    recipientUid = targetRecipientUid,
                    targetRole = "USER",
                    title = "Pembayaran Iuran Berhasil",
                    message = "Pembayaran iuran ${bill.monthYear} sebesar Rp ${bill.amount} telah dikonfirmasi LUNAS.",
                    type = "FINANCE",
                    referenceId = docId,
                    senderName = "",
                    targetRecipient = payerName
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, billRef.path)
            Result.failure(e)
        }
    }

    suspend fun addUmkmProduct(
        title: String,
        category: String,
        seller: String,
        desc: String,
        price: Long,
        phone: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("umkm_products").document()
        return try {
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "title" to title.trim().take(150),
                    "category" to category.trim().ifBlank { "UMUM" }.take(60),
                    "sellerName" to seller.trim().take(120),
                    "description" to desc.trim().take(1000),
                    "price" to price.coerceAtLeast(0L),
                    "status" to "READY STOK",
                    "phone" to phone.trim().take(30),
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteUmkm(id: Long): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("umkm_products", id) ?: return Result.failure(IllegalArgumentException("ID produk tidak ditemukan."))
        val docRef = db.collection("umkm_products").document(docId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun addOrphan(
        name: String,
        age: String,
        education: String,
        schoolStatus: String,
        guardian: String,
        bansos: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("orphans").document()
        return try {
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "name" to name.trim().take(120),
                    "age" to age.trim().take(40),
                    "education" to education.trim().take(80),
                    "schoolStatus" to if (schoolStatus == "BELUM SEKOLAH") "BELUM SEKOLAH" else "SEKOLAH",
                    "guardianName" to guardian.trim().take(120),
                    "bansosType" to bansos.trim().take(200),
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteOrphan(id: Long): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("orphans", id) ?: return Result.failure(IllegalArgumentException("ID data tidak ditemukan."))
        val docRef = db.collection("orphans").document(docId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun addNews(title: String, content: String, category: String, dateStr: String, publisher: String): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("news").document()
        val notifRef = db.collection("notifications").document()
        return try {
            val batch = db.batch()
            batch.set(
                docRef,
                mapOf(
                    "userId" to uid,
                    "title" to title.trim().take(200),
                    "content" to content.trim().take(4000),
                    "category" to category.trim().ifBlank { "Umum" }.take(60),
                    "date" to dateStr.take(40),
                    "publisher" to publisher.trim().take(150),
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                notifRef,
                buildNotificationMap(
                    userId = uid,
                    recipientUid = "",
                    targetRole = "ALL",
                    title = "Pengumuman Baru",
                    message = title.trim().take(1000),
                    type = "ANNOUNCEMENT",
                    referenceId = docRef.id,
                    senderName = "",
                    targetRecipient = ""
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteNews(id: Long): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("news", id) ?: return Result.failure(IllegalArgumentException("ID pengumuman tidak ditemukan."))
        val docRef = db.collection("news").document(docId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun addProject(
        title: String,
        location: String,
        budget: Long,
        progress: Int,
        status: String,
        startDate: String,
        targetDate: String,
        funds: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("development_projects").document()
        return try {
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "title" to title.trim().take(200),
                    "location" to location.trim().take(200),
                    "budget" to budget.coerceAtLeast(0L),
                    "progressPercent" to progress.coerceIn(0, 100),
                    "status" to if (status in listOf("PERENCANAAN", "BERJALAN", "SELESAI")) status else "BERJALAN",
                    "startDate" to startDate.take(40),
                    "targetDate" to targetDate.take(40),
                    "sourceOfFunds" to funds.trim().take(150),
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateProjectProgress(project: DevelopmentProjectEntity, newProgress: Int, newStatus: String): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("development_projects", project.id) ?: return Result.failure(IllegalArgumentException("ID proyek tidak ditemukan."))
        val docRef = db.collection("development_projects").document(docId)
        return try {
            docRef.update(
                mapOf(
                    "progressPercent" to newProgress.coerceIn(0, 100),
                    "status" to if (newStatus in listOf("PERENCANAAN", "BERJALAN", "SELESAI")) newStatus else "BERJALAN",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun sendMessage(
        senderName: String,
        recipientUid: String,
        recipientName: String,
        messageText: String,
        imageUrl: String,
        timeStr: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        if (recipientUid.isBlank() || recipientUid == uid) {
            return Result.failure(IllegalArgumentException("Penerima pesan tidak valid."))
        }
        val docRef = db.collection("chat_messages").document()
        val cleanSenderName = senderName.trim().ifBlank { "Warga" }.take(120)
        val cleanRecipientName = recipientName.trim().ifBlank { "Warga" }.take(120)
        val cleanMessage = messageText.trim().take(2000)

        return try {
            val cloudImageUrl = uploadImageToCloud(
                rawImageUrl = imageUrl,
                folder = "desa_ukir/chat",
                uid = uid,
                visibility = "PRIVATE",
                allowedUids = listOf(uid, recipientUid)
            )
            docRef.set(
                mapOf(
                    "senderId" to uid,
                    "recipientId" to recipientUid,
                    "participants" to listOf(uid, recipientUid),
                    "senderName" to cleanSenderName,
                    "recipientName" to cleanRecipientName,
                    "message" to cleanMessage,
                    "timestamp" to timeStr.take(50),
                    "read" to false,
                    "imageUrl" to cloudImageUrl,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun markChatMessagesRead(
        unreadMessages: List<ChatMessageEntity>
    ): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        if (unreadMessages.isEmpty()) {
            return Result.success(Unit)
        }
        return try {
            val batch = db.batch()
            var hasWrites = false
            unreadMessages.forEach { msg ->
                val docId = msg.remoteId.ifBlank { resolveDocId("chat_messages", msg.id).orEmpty() }
                if (docId.isNotBlank()) {
                    batch.update(db.collection("chat_messages").document(docId), mapOf("read" to true))
                    hasWrites = true
                }
            }
            if (hasWrites) {
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "chat_messages")
            Result.failure(e)
        }
    }

    suspend fun deleteConversation(
        partnerName: String,
        allUsers: List<UserEntity>,
        partnerUid: String = ""
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        return try {
            val baseQuery = db.collection("chat_messages")
                .whereArrayContains("participants", uid)
            val pageSize = 150L
            var cursor: DocumentSnapshot? = null
            do {
                val query = if (cursor == null) {
                    baseQuery.limit(pageSize)
                } else {
                    baseQuery.startAfter(cursor).limit(pageSize)
                }
                val snapshot = query.get().await()
                val docs = snapshot.documents
                if (docs.isEmpty()) break

                val batch = db.batch()
                var hasDeletes = false
                docs.forEach { doc ->
                    val senderId = doc.getString("senderId") ?: ""
                    val recipientId = doc.getString("recipientId") ?: ""
                    val senderName = doc.getString("senderName") ?: ""
                    val recipientName = doc.getString("recipientName") ?: ""
                    val msgPartnerUid = if (senderId == uid) recipientId else senderId
                    val convPartner = if (senderId == uid) recipientName else senderName
                    val matchesByUid = partnerUid.isNotBlank() && msgPartnerUid.isNotBlank() && msgPartnerUid == partnerUid
                    val matchesByName = (partnerUid.isBlank() || msgPartnerUid.isBlank()) &&
                        com.example.isSameChatPartner(convPartner, partnerName, allUsers)
                    if (matchesByUid || matchesByName) {
                        batch.delete(doc.reference)
                        hasDeletes = true
                    }
                }
                if (hasDeletes) {
                    batch.commit().await()
                }
                cursor = docs.last()
            } while (docs.size >= pageSize)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "chat_messages")
            Result.failure(e)
        }
    }

    suspend fun markNotificationAsRead(id: Long): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("notifications", id) ?: return Result.success(Unit)
        val docRef = db.collection("notifications").document(docId)
        return try {
            docRef.update(mapOf("read" to true)).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun addBansosProgram(
        name: String,
        category: String,
        benefitAmount: String,
        schedule: String,
        distributionLocation: String,
        status: String,
        quota: Int,
        criteria: String,
        requiredDocuments: String,
        description: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("bansos_programs").document()
        val notifRef = db.collection("notifications").document()
        return try {
            val cleanStatus = if (status in listOf("DISALURKAN", "TERJADWAL", "SELESAI", "DIBUKA")) status else "DIBUKA"
            val batch = db.batch()
            batch.set(
                docRef,
                mapOf(
                    "userId" to uid,
                    "name" to name.trim().take(200),
                    "category" to category.trim().take(100),
                    "benefitAmount" to benefitAmount.trim().take(120),
                    "schedule" to schedule.trim().take(120),
                    "distributionLocation" to distributionLocation.trim().take(200),
                    "status" to cleanStatus,
                    "quota" to quota.coerceIn(0, 100000),
                    "disbursedCount" to 0,
                    "criteria" to criteria.trim().take(2000),
                    "requiredDocuments" to requiredDocuments.trim().take(500),
                    "description" to description.trim().take(2000),
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                notifRef,
                buildNotificationMap(
                    userId = uid,
                    recipientUid = "",
                    targetRole = "ALL",
                    title = "Program Bansos Baru",
                    message = "Program $name ($benefitAmount) telah ditambahkan ke daftar bantuan sosial desa.",
                    type = "ANNOUNCEMENT",
                    referenceId = docRef.id,
                    senderName = "",
                    targetRecipient = ""
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateBansosProgramStatus(
        program: BansosProgramEntity,
        newStatus: String,
        newDisbursedCount: Int
    ): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("bansos_programs", program.id) ?: return Result.failure(IllegalArgumentException("ID program tidak ditemukan."))
        val docRef = db.collection("bansos_programs").document(docId)
        return try {
            val cleanStatus = if (newStatus in listOf("DISALURKAN", "TERJADWAL", "SELESAI", "DIBUKA")) newStatus else "DIBUKA"
            docRef.update(
                mapOf(
                    "status" to cleanStatus,
                    "disbursedCount" to newDisbursedCount.coerceIn(0, program.quota.coerceAtLeast(1)),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteBansosProgram(id: Long): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docId = resolveDocId("bansos_programs", id) ?: return Result.failure(IllegalArgumentException("ID program tidak ditemukan."))
        val docRef = db.collection("bansos_programs").document(docId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    // --- SNAPSHOT MAPPERS (Type-Safe & Crash-Safe) ---

    private fun buildNotificationMap(
        userId: String,
        recipientUid: String,
        targetRole: String,
        title: String,
        message: String,
        type: String,
        referenceId: String,
        senderName: String,
        targetRecipient: String
    ): Map<String, Any> = mapOf(
        "userId" to userId,
        "recipientUid" to recipientUid.take(128),
        "targetRole" to targetRole,
        "title" to title.take(200),
        "message" to message.take(1000),
        "timeAgo" to "Baru saja",
        "read" to false,
        "type" to type.take(40),
        "referenceId" to referenceId.take(128),
        "senderName" to senderName.take(120),
        "targetRecipient" to targetRecipient.take(300),
        "createdAt" to FieldValue.serverTimestamp()
    )

    private fun snapshotToUser(doc: DocumentSnapshot): UserEntity {
        val uid = doc.getString("userId") ?: doc.id
        val fullName = doc.getString("fullName") ?: ""
        val phone = doc.getString("phone") ?: ""
        val rawUsername = doc.getString("username") ?: ""
        return UserEntity(
            id = stableId("users", uid),
            username = resolveUsername(rawUsername, fullName, phone),
            fullName = fullName,
            phone = phone,
            address = doc.getString("address") ?: "",
            role = doc.getString("role") ?: "WARGA",
            isVerified = doc.getBoolean("verified") ?: true,
            avatarUrl = doc.getString("avatarUrl") ?: "",
            uid = uid,
            primaryAdmin = doc.getBoolean("primaryAdmin") ?: false
        )
    }

    private fun snapshotToDirectoryUser(doc: DocumentSnapshot): UserEntity {
        val uid = doc.getString("userId") ?: doc.id
        val fullName = doc.getString("fullName") ?: ""
        val rawUsername = doc.getString("username") ?: ""
        return UserEntity(
            id = stableId("users", uid),
            username = resolveUsername(rawUsername, fullName),
            fullName = fullName,
            phone = "",
            address = "",
            role = doc.getString("role") ?: "WARGA",
            isVerified = doc.getBoolean("verified") ?: true,
            avatarUrl = doc.getString("avatarUrl") ?: "",
            uid = uid,
            primaryAdmin = doc.getBoolean("primaryAdmin") ?: false
        )
    }

    private fun snapshotToCitizen(doc: DocumentSnapshot): CitizenEntity {
        return CitizenEntity(
            id = stableId("citizens", doc.id),
            nik = doc.getString("nik") ?: "",
            noKk = doc.getString("noKk") ?: "",
            name = doc.getString("name") ?: "",
            address = doc.getString("address") ?: "",
            rt = doc.getString("rt") ?: "01",
            rw = doc.getString("rw") ?: "04",
            familyRatio = doc.getString("familyRatio") ?: "1 / 4",
            gender = doc.getString("gender") ?: "Laki-laki",
            birthInfo = doc.getString("birthInfo") ?: "",
            occupation = doc.getString("occupation") ?: "",
            religion = doc.getString("religion") ?: "Islam",
            bansosStatus = doc.getString("bansosStatus") ?: "Non-Bansos",
            isVerified = doc.getBoolean("verified") ?: true,
            ownerUid = doc.getString("userId") ?: ""
        )
    }

    private fun snapshotToLetter(doc: DocumentSnapshot): LetterEntity {
        return LetterEntity(
            id = stableId("letters", doc.id),
            letterType = doc.getString("letterType") ?: "",
            purpose = doc.getString("purpose") ?: "",
            citizenName = doc.getString("citizenName") ?: "",
            citizenNik = doc.getString("citizenNik") ?: "",
            citizenBirthInfo = doc.getString("citizenBirthInfo") ?: "",
            citizenGender = doc.getString("citizenGender") ?: "",
            citizenReligion = doc.getString("citizenReligion") ?: "",
            citizenOccupation = doc.getString("citizenOccupation") ?: "",
            citizenAddress = doc.getString("citizenAddress") ?: "",
            status = doc.getString("status") ?: "MENUNGGU",
            requestDate = doc.getString("requestDate") ?: "",
            letterNumber = doc.getString("letterNumber") ?: "",
            adminNotes = doc.getString("adminNotes") ?: "",
            ownerUid = doc.getString("userId") ?: "",
            submitterName = doc.getString("submitterName") ?: ""
        )
    }

    private fun snapshotToComplaint(doc: DocumentSnapshot): ComplaintEntity {
        return ComplaintEntity(
            id = stableId("complaints", doc.id),
            title = doc.getString("title") ?: "",
            description = doc.getString("description") ?: "",
            authorName = doc.getString("authorName") ?: "",
            date = doc.getString("date") ?: "",
            status = doc.getString("status") ?: "DIPROSES",
            category = doc.getString("category") ?: "Umum",
            repliesCount = (doc.getLong("repliesCount") ?: 0L).toInt(),
            imageUrl = doc.getString("imageUrl") ?: "",
            authorAvatarUrl = doc.getString("authorAvatarUrl") ?: "",
            ownerUid = doc.getString("userId") ?: "",
            remoteId = doc.id,
            createdAtMillis = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?.toDate()?.time ?: 0L
        )
    }

    private fun snapshotToComplaintReply(doc: DocumentSnapshot, complaintId: Long): ComplaintReplyEntity {
        return ComplaintReplyEntity(
            id = stableId("complaint_replies", doc.id),
            complaintId = complaintId,
            senderName = doc.getString("senderName") ?: "",
            senderRole = doc.getString("senderRole") ?: "WARGA",
            message = doc.getString("message") ?: "",
            timestamp = doc.getString("timestamp") ?: "",
            imageUrl = doc.getString("imageUrl") ?: "",
            senderAvatarUrl = doc.getString("senderAvatarUrl") ?: "",
            replyToSender = doc.getString("replyToSender") ?: "",
            replyToMessage = doc.getString("replyToMessage") ?: ""
        )
    }

    private fun snapshotToFinance(doc: DocumentSnapshot): FinanceEntity {
        return FinanceEntity(
            id = stableId("finances", doc.id),
            title = doc.getString("title") ?: "",
            type = doc.getString("type") ?: "PEMASUKAN",
            amount = doc.getLong("amount") ?: 0L,
            category = doc.getString("category") ?: "",
            date = doc.getString("date") ?: "",
            period = doc.getString("period") ?: "",
            notes = doc.getString("notes") ?: ""
        )
    }

    private fun snapshotToBill(doc: DocumentSnapshot): BillEntity {
        return BillEntity(
            id = stableId("bills", doc.id),
            monthYear = doc.getString("monthYear") ?: "",
            amount = doc.getLong("amount") ?: 50000L,
            status = doc.getString("status") ?: "PENDING",
            paymentDate = doc.getString("paymentDate") ?: "",
            paymentMethod = doc.getString("paymentMethod") ?: "Transfer Bank / QRIS",
            ownerUid = doc.getString("userId") ?: ""
        )
    }

    private fun snapshotToUmkm(doc: DocumentSnapshot): UmkmEntity {
        return UmkmEntity(
            id = stableId("umkm_products", doc.id),
            title = doc.getString("title") ?: "",
            category = doc.getString("category") ?: "",
            sellerName = doc.getString("sellerName") ?: "",
            description = doc.getString("description") ?: "",
            price = doc.getLong("price") ?: 0L,
            status = doc.getString("status") ?: "READY STOK",
            phone = doc.getString("phone") ?: "",
            ownerUid = doc.getString("userId") ?: ""
        )
    }

    private fun snapshotToOrphan(doc: DocumentSnapshot): OrphanEntity {
        return OrphanEntity(
            id = stableId("orphans", doc.id),
            name = doc.getString("name") ?: "",
            age = doc.getString("age") ?: "",
            education = doc.getString("education") ?: "",
            schoolStatus = doc.getString("schoolStatus") ?: "SEKOLAH",
            guardianName = doc.getString("guardianName") ?: "",
            bansosType = doc.getString("bansosType") ?: ""
        )
    }

    private fun snapshotToNews(doc: DocumentSnapshot): NewsEntity {
        return NewsEntity(
            id = stableId("news", doc.id),
            title = doc.getString("title") ?: "",
            content = doc.getString("content") ?: "",
            category = doc.getString("category") ?: "Umum",
            date = doc.getString("date") ?: "",
            publisher = doc.getString("publisher") ?: ""
        )
    }

    private fun snapshotToProject(doc: DocumentSnapshot): DevelopmentProjectEntity {
        return DevelopmentProjectEntity(
            id = stableId("development_projects", doc.id),
            title = doc.getString("title") ?: "",
            location = doc.getString("location") ?: "",
            budget = doc.getLong("budget") ?: 0L,
            progressPercent = (doc.getLong("progressPercent") ?: 0L).toInt(),
            status = doc.getString("status") ?: "BERJALAN",
            startDate = doc.getString("startDate") ?: "",
            targetDate = doc.getString("targetDate") ?: "",
            sourceOfFunds = doc.getString("sourceOfFunds") ?: "Dana Desa (DDS)"
        )
    }

    private fun snapshotToChatMessage(doc: DocumentSnapshot, myUid: String): ChatMessageEntity {
        val senderId = doc.getString("senderId") ?: ""
        val recipientId = doc.getString("recipientId") ?: ""
        val senderName = doc.getString("senderName") ?: ""
        val recipientName = doc.getString("recipientName") ?: ""
        val isFromMe = senderId == myUid
        val createdAtMillis = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()?.time ?: 0L
        return ChatMessageEntity(
            id = stableId("chat_messages", doc.id),
            conversationWith = if (isFromMe) recipientName else senderName,
            senderName = senderName,
            isFromMe = isFromMe,
            message = doc.getString("message") ?: "",
            timestamp = doc.getString("timestamp") ?: "",
            isRead = doc.getBoolean("read") ?: false,
            imageUrl = doc.getString("imageUrl") ?: "",
            createdAtMillis = createdAtMillis,
            partnerUid = if (isFromMe) recipientId else senderId,
            remoteId = doc.id
        )
    }

    private fun snapshotToNotification(doc: DocumentSnapshot): NotificationItemEntity {
        val remoteRef = doc.getString("referenceId") ?: ""
        val notifType = doc.getString("type") ?: "COMPLAINT"
        val mappedRefId = when {
            remoteRef.isBlank() -> 0L
            notifType == "ROLE_CHANGE" || notifType == "CHAT" -> stableId("users", remoteRef)
            notifType == "COMPLAINT" -> stableId("complaints", remoteRef)
            else -> 0L
        }
        val createdAtMillis = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()?.time ?: 0L
        val rawTimeAgo = doc.getString("timeAgo") ?: "Baru saja"
        return NotificationItemEntity(
            id = stableId("notifications", doc.id),
            title = doc.getString("title") ?: "",
            message = doc.getString("message") ?: "",
            timeAgo = formatTimeAgo(createdAtMillis, rawTimeAgo),
            isRead = doc.getBoolean("read") ?: false,
            type = notifType,
            referenceId = mappedRefId,
            senderName = doc.getString("senderName") ?: "",
            targetRecipient = doc.getString("targetRecipient") ?: "",
            remoteReferenceId = remoteRef,
            senderUid = doc.getString("userId") ?: "",
            recipientUid = doc.getString("recipientUid") ?: "",
            createdAtMillis = createdAtMillis
        )
    }

    private fun formatTimeAgo(createdAtMillis: Long, fallback: String): String {
        if (createdAtMillis <= 0L) return fallback.ifBlank { "Baru saja" }
        val diff = (System.currentTimeMillis() - createdAtMillis).coerceAtLeast(0L)
        val locale = java.util.Locale("id", "ID")
        val clockStr = java.text.SimpleDateFormat("HH.mm", locale).format(java.util.Date(createdAtMillis))
        val dateStr = java.text.SimpleDateFormat("d MMM yyyy", locale).format(java.util.Date(createdAtMillis))
        return when {
            diff < 60_000L -> "Baru saja • $clockStr"
            diff < 3_600_000L -> "${diff / 60_000L} menit lalu • $clockStr"
            diff < 86_400_000L -> "${diff / 3_600_000L} jam lalu • $clockStr"
            diff < 172_800_000L -> "Kemarin • $clockStr"
            diff < 7 * 86_400_000L -> "${diff / 86_400_000L} hari lalu • $clockStr"
            else -> "$dateStr • $clockStr"
        }
    }

    private fun snapshotToBansosProgram(doc: DocumentSnapshot): BansosProgramEntity {
        return BansosProgramEntity(
            id = stableId("bansos_programs", doc.id),
            name = doc.getString("name") ?: "",
            category = doc.getString("category") ?: "",
            benefitAmount = doc.getString("benefitAmount") ?: "",
            schedule = doc.getString("schedule") ?: "",
            distributionLocation = doc.getString("distributionLocation") ?: "",
            status = doc.getString("status") ?: "DIBUKA",
            quota = (doc.getLong("quota") ?: 0L).toInt(),
            disbursedCount = (doc.getLong("disbursedCount") ?: 0L).toInt(),
            criteria = doc.getString("criteria") ?: "",
            requiredDocuments = doc.getString("requiredDocuments") ?: "",
            description = doc.getString("description") ?: ""
        )
    }

    private suspend fun upsertLoginAliases(
        authEmail: String,
        fullName: String,
        phone: String,
        username: String = "",
        targetUid: String? = null
    ) {
        val uid = targetUid?.takeIf { it.isNotBlank() } ?: auth.currentUser?.uid?.takeIf { it.isNotBlank() } ?: return
        val resolvedEmail = authEmail.trim().ifBlank { auth.currentUser?.email?.trim().orEmpty() }
        if (resolvedEmail.length < 3 || resolvedEmail.length > 200) return

        val phoneDigits = normalizePhoneDigits(phone)
        if (phoneDigits.length >= 6) {
            upsertSingleAlias("phone_$phoneDigits".take(128), uid, resolvedEmail)
        }

        val nameSlug = normalizeNameSlug(fullName)
        if (nameSlug.isNotBlank()) {
            upsertSingleAlias("name_$nameSlug".take(128), uid, resolvedEmail)
        }

        val resolvedUsername = username.trim().ifBlank { firstNameUsername(fullName, resolvedEmail) }
        val usernameSlug = normalizeNameSlug(resolvedUsername)
        if (usernameSlug.isNotBlank() && usernameSlug != nameSlug) {
            upsertSingleAlias("name_$usernameSlug".take(128), uid, resolvedEmail)
        }
    }

    private suspend fun upsertSingleAlias(aliasId: String, uid: String, authEmail: String) {
        if (aliasId.isBlank() || aliasId.length > 128) return
        val docRef = db.collection("login_aliases").document(aliasId)
        try {
            val existing = docRef.get().await()
            val existingUid = existing.getString("userId")
            if (!existing.exists() || existingUid == uid) {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "authEmail" to authEmail.take(200),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("FirestoreDesaRepository", "Alias upsert skipped for $aliasId: ${e.message}")
        }
    }

    private suspend fun fetchPublicDirectoryDocs(): List<DocumentSnapshot> {
        return try {
            db.collection("user_directory")
                .whereEqualTo("visibility", "PUBLIC")
                .limit(100)
                .get()
                .await()
                .documents
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun isAliasOwnedByOther(aliasId: String, currentUid: String): Boolean {
        if (aliasId.isBlank() || aliasId.length > 128) return false
        return try {
            val snap = db.collection("login_aliases").document(aliasId).get().await()
            val ownerUid = snap.getString("userId").orEmpty()
            snap.exists() && ownerUid.isNotBlank() && ownerUid != currentUid
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun isNameOrSlugTakenByOther(
        fullName: String,
        currentUid: String,
        directoryDocs: List<DocumentSnapshot>
    ): Boolean {
        val cleanName = fullName.trim().replace(Regex("\\s+"), " ")
        val nameSlug = normalizeNameSlug(cleanName)
        if (cleanName.isBlank() || nameSlug.isBlank()) return true

        val matchesDirectory = directoryDocs.any { doc ->
            val docUid = doc.getString("userId")?.takeIf { it.isNotBlank() } ?: doc.id
            if (docUid == currentUid) return@any false
            val otherFullName = doc.getString("fullName").orEmpty().trim().replace(Regex("\\s+"), " ")
            otherFullName.equals(cleanName, ignoreCase = true) ||
                normalizeNameSlug(otherFullName) == nameSlug
        }
        if (matchesDirectory) return true

        return isAliasOwnedByOther("name_$nameSlug".take(128), currentUid)
    }

    private suspend fun isUsernameTakenByOther(
        username: String,
        currentUid: String,
        directoryDocs: List<DocumentSnapshot>
    ): Boolean {
        val cleanUsername = username.trim().lowercase()
        val slug = normalizeNameSlug(cleanUsername)
        if (cleanUsername.isBlank() || slug.isBlank()) return true

        val matchesDirectory = directoryDocs.any { doc ->
            val docUid = doc.getString("userId")?.takeIf { it.isNotBlank() } ?: doc.id
            if (docUid == currentUid) return@any false
            val otherUsername = doc.getString("username").orEmpty().trim()
            val otherFullName = doc.getString("fullName").orEmpty()
            otherUsername.equals(cleanUsername, ignoreCase = true) ||
                normalizeNameSlug(otherUsername) == slug ||
                normalizeNameSlug(otherFullName) == slug
        }
        if (matchesDirectory) return true

        return isAliasOwnedByOther("name_$slug".take(128), currentUid)
    }

    private suspend fun resolveUniqueFullNameForBootstrap(
        baseName: String,
        uid: String,
        directoryDocs: List<DocumentSnapshot>
    ): String {
        val cleanBase = baseName.trim().replace(Regex("\\s+"), " ").take(100).ifBlank { "Warga Desa" }
        if (!isNameOrSlugTakenByOther(cleanBase, uid, directoryDocs)) {
            return cleanBase.take(120)
        }
        val uidSuffixCandidate = "$cleanBase (${uid.take(4).uppercase()})".take(120)
        if (!isNameOrSlugTakenByOther(uidSuffixCandidate, uid, directoryDocs)) {
            return uidSuffixCandidate
        }
        for (idx in 2..50) {
            val numbered = "$cleanBase $idx".take(120)
            if (!isNameOrSlugTakenByOther(numbered, uid, directoryDocs)) {
                return numbered
            }
        }
        return "$cleanBase ${uid.take(8)}".take(120)
    }

    private suspend fun resolveUniqueUsernameForUser(
        preferredUsername: String,
        fullName: String,
        phone: String,
        fallbackEmail: String,
        uid: String,
        directoryDocs: List<DocumentSnapshot>
    ): String {
        val fullSlug = normalizeNameSlug(fullName).take(60)
        val firstWord = firstNameUsername(fullName, fallbackEmail)
        val cleanedPref = preferredUsername.trim().lowercase().take(60)
        val candidates = buildList {
            if (cleanedPref.isNotBlank() && !isPhoneLikeUsername(cleanedPref, phone)) add(cleanedPref)
            if (firstWord.isNotBlank()) add(firstWord)
            if (fullSlug.isNotBlank()) add(fullSlug)
            val baseSlug = fullSlug.ifBlank { firstWord }.ifBlank { "warga" }.take(48)
            add("${baseSlug}_${uid.take(4).lowercase()}".take(60))
            for (idx in 2..30) {
                add("${baseSlug}_$idx".take(60))
            }
        }.distinct()

        for (candidate in candidates) {
            if (!isUsernameTakenByOther(candidate, uid, directoryDocs)) {
                return candidate
            }
        }
        return "warga_${uid.take(8).lowercase()}".take(60)
    }

    private suspend fun cleanupChangedAlias(
        previousRaw: String,
        newRaw: String,
        prefix: String,
        uid: String,
        normalizer: (String) -> String
    ) {
        val oldNorm = normalizer(previousRaw)
        val newNorm = normalizer(newRaw)
        if (oldNorm.isBlank() || oldNorm == newNorm) return
        val oldAliasId = "$prefix$oldNorm".take(128)
        val docRef = db.collection("login_aliases").document(oldAliasId)
        try {
            val snap = docRef.get().await()
            if (snap.exists() && snap.getString("userId") == uid) {
                docRef.delete().await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("FirestoreDesaRepository", "Old alias cleanup skipped for $oldAliasId: ${e.message}")
        }
    }

    companion object {
        fun normalizePhoneDigits(raw: String): String {
            val digits = raw.filter { it.isDigit() }
            return if (digits.startsWith("62") && digits.length >= 10) {
                "0" + digits.drop(2)
            } else {
                digits
            }
        }

        fun normalizeNameSlug(raw: String): String {
            return raw.trim()
                .lowercase()
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .take(100)
        }

        fun firstNameUsername(fullName: String, fallbackEmail: String = ""): String {
            val firstWord = fullName.trim()
                .split(Regex("\\s+"))
                .firstOrNull { it.isNotBlank() }
                ?.lowercase()
                ?.replace(Regex("[^a-z0-9._-]"), "")
                .orEmpty()
            if (firstWord.isNotBlank()) return firstWord.take(60)
            val emailPrefix = fallbackEmail.substringBefore("@")
                .lowercase()
                .replace(Regex("[^a-z0-9._-]"), "")
            return emailPrefix.ifBlank { "warga" }.take(60)
        }

        fun isPhoneLikeUsername(username: String, phone: String = ""): Boolean {
            val trimmed = username.trim()
            if (trimmed.isBlank()) return true
            val phoneDigits = normalizePhoneDigits(phone)
            if (phoneDigits.length >= 6 && normalizePhoneDigits(trimmed) == phoneDigits) return true
            val digitsCount = trimmed.count { it.isDigit() }
            return digitsCount >= 6 && trimmed.all { it.isDigit() || it in setOf('+', '-', ' ', '(', ')') }
        }

        fun resolveUsername(
            rawUsername: String,
            fullName: String,
            phone: String = "",
            fallbackEmail: String = ""
        ): String {
            val trimmed = rawUsername.trim()
            return if (isPhoneLikeUsername(trimmed, phone)) {
                firstNameUsername(fullName, fallbackEmail)
            } else {
                trimmed.take(60)
            }
        }
    }
}
