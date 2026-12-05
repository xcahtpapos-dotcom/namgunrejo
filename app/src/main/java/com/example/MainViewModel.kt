package com.example

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.auth.AuthService
import com.example.data.model.*
import com.example.data.remote.AccountDeletedException
import com.example.data.remote.FirestoreDesaRepository
import com.example.data.remote.FirestorePager
import com.example.data.remote.PagedResult
import com.example.data.remote.PagingUiState
import com.example.data.remote.PendingRegistration
import com.example.data.remote.friendlyFirestoreMessage
import com.example.data.sync.SyncStatus
import com.example.util.CloudinaryConfigMissingException
import com.example.util.CloudinaryUploader
import com.example.util.ParsedCitizenRow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(
    private val firestoreRepo: FirestoreDesaRepository,
    private val authUid: String,
    private val authEmail: String,
    private val authEmailVerified: Boolean,
    private val authDisplayName: String,
    private val authPhotoUrl: String,
    private val pendingRegistration: PendingRegistration?,
    private val appContext: Context? = null
) : ViewModel() {

    private val resolvedInitialName = pendingRegistration?.fullName?.trim()?.takeIf { it.isNotBlank() }
        ?: authDisplayName.trim().takeIf { it.isNotBlank() }
        ?: authEmail.substringBefore("@").takeIf { it.isNotBlank() }
        ?: "Warga Desa"

    private val initialUser = UserEntity(
        id = firestoreRepo.stableId("users", authUid),
        username = FirestoreDesaRepository.firstNameUsername(resolvedInitialName, authEmail),
        fullName = resolvedInitialName,
        phone = pendingRegistration?.phone?.trim() ?: "",
        address = pendingRegistration?.let {
            val baseAddr = it.address.trim().ifBlank { "Desa Bangunrejo" }
            "$baseAddr, RT ${it.rt.trim().ifBlank { "01" }} / RW ${it.rw.trim().ifBlank { "04" }}"
        } ?: "",
        role = "WARGA",
        isVerified = true,
        avatarUrl = authPhotoUrl,
        uid = authUid,
        primaryAdmin = false
    )

    private val _uiError = MutableStateFlow<String?>(null)
    val uiError: StateFlow<String?> = _uiError.asStateFlow()

    private val _cloudinarySetupRequested = MutableStateFlow(false)
    val cloudinarySetupRequested: StateFlow<Boolean> = _cloudinarySetupRequested.asStateFlow()

    private val _accountDeleted = MutableStateFlow(false)

    private val _profileReady = MutableStateFlow(false)
    val profileReady: StateFlow<Boolean> = _profileReady.asStateFlow()
    private val readyGate: Flow<Boolean> = _profileReady.filter { it }.take(1)

    val isAccountDeleted: StateFlow<Boolean> = combine(
        _accountDeleted,
        firestoreRepo.observeIsCurrentUserDeleted()
    ) { initDeleted, liveDeleted ->
        initDeleted || liveDeleted
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)

    fun clearUiError() {
        _uiError.value = null
    }

    fun dismissCloudinarySetupPrompt() {
        _cloudinarySetupRequested.value = false
    }

    fun requestCloudinarySetup() {
        _cloudinarySetupRequested.value = true
    }

    private fun <T> Flow<T>.toSafeStateFlow(initialValue: T): StateFlow<T> {
        return this
            .catch { err ->
                if (AuthService.currentUid() == authUid) {
                    _uiError.value = friendlyFirestoreMessage(err, "Gagal menyinkronkan data dari Firebase.")
                }
                emit(initialValue)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), initialValue)
    }

    private fun <T> Flow<PagedResult<T>>.toPagedStateFlow(): StateFlow<PagedResult<T>> =
        this.toSafeStateFlow(PagedResult())

    private fun <T> StateFlow<PagedResult<T>>.itemsFlow(): StateFlow<List<T>> =
        this.map { it.items }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private fun <T> StateFlow<PagedResult<T>>.pagingFlow(): StateFlow<PagingUiState> =
        this.map { it.pagingState }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), PagingUiState())

    val currentUser: StateFlow<UserEntity> = readyGate
        .flatMapLatest { firestoreRepo.observeCurrentUser() }
        .map { it ?: initialUser }
        .toSafeStateFlow(initialUser)

    val cloudinaryConfig: StateFlow<Pair<String, String>> = readyGate
        .flatMapLatest { firestoreRepo.observeCloudinaryConfig() }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            CloudinaryUploader.currentCloudName() to CloudinaryUploader.currentUploadPreset()
        )

    private val isAdminFlow: Flow<Boolean> = combine(
        readyGate,
        currentUser.map { it.role.equals("ADMIN", ignoreCase = true) }.distinctUntilChanged()
    ) { _, claimsAdmin ->
        if (!claimsAdmin) false
        else firestoreRepo.hasFirestoreAdminAccess(authUid, authEmail, authEmailVerified)
    }.distinctUntilChanged()

    private val _activeScreen = MutableStateFlow("beranda")
    val activeScreen: StateFlow<String> = _activeScreen.asStateFlow()

    private val _selectedComplaint = MutableStateFlow<ComplaintEntity?>(null)
    val selectedComplaint: StateFlow<ComplaintEntity?> = _selectedComplaint.asStateFlow()

    private val _selectedChatUser = MutableStateFlow<String?>(null)
    val selectedChatUser: StateFlow<String?> = _selectedChatUser.asStateFlow()

    private val _selectedUser = MutableStateFlow<UserEntity?>(null)
    val selectedUser: StateFlow<UserEntity?> = _selectedUser.asStateFlow()

    private val _syncStatus = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    @Volatile private var activeCitizensPager: FirestorePager<CitizenEntity>? = null
    private val citizensPaged = isAdminFlow
        .flatMapLatest { isAdmin ->
            firestoreRepo.createCitizensPager(isAdmin).also { activeCitizensPager = it }.flow
        }
        .toPagedStateFlow()
    val citizens: StateFlow<List<CitizenEntity>> = citizensPaged.itemsFlow()
    val citizensPaging: StateFlow<PagingUiState> = citizensPaged.pagingFlow()
    fun loadMoreCitizens() { viewModelScope.launch { activeCitizensPager?.loadMore() } }

    @Volatile private var activeLettersPager: FirestorePager<LetterEntity>? = null
    private val lettersPaged = isAdminFlow
        .flatMapLatest { isAdmin ->
            firestoreRepo.createLettersPager(isAdmin).also { activeLettersPager = it }.flow
        }
        .toPagedStateFlow()
    val letters: StateFlow<List<LetterEntity>> = lettersPaged.itemsFlow()
    val lettersPaging: StateFlow<PagingUiState> = lettersPaged.pagingFlow()
    fun loadMoreLetters() { viewModelScope.launch { activeLettersPager?.loadMore() } }

    private val seenPrefs = appContext?.getSharedPreferences("desa_ukir_seen_complaints", Context.MODE_PRIVATE)
    private val seenPrefsKey = "seen_complaints_$authUid"
    private val _seenComplaintKeys = MutableStateFlow<Set<String>>(
        seenPrefs?.getStringSet(seenPrefsKey, emptySet())?.toSet() ?: emptySet()
    )

    @Volatile private var activeComplaintsPager: FirestorePager<ComplaintEntity>? = null
    private val complaintsPaged = readyGate
        .flatMapLatest {
            firestoreRepo.createComplaintsPager().also { activeComplaintsPager = it }.flow
        }
        .toPagedStateFlow()
    val complaints: StateFlow<List<ComplaintEntity>> = complaintsPaged.itemsFlow()
    val complaintsPaging: StateFlow<PagingUiState> = complaintsPaged.pagingFlow()
    fun loadMoreComplaints() { viewModelScope.launch { activeComplaintsPager?.loadMore() } }

    fun complaintKey(complaint: ComplaintEntity): String =
        complaint.remoteId.ifBlank { complaint.id.toString() }

    val unseenComplaintKeys: StateFlow<Set<String>> = combine(
        complaints,
        _seenComplaintKeys
    ) { list, seen ->
        list.filter { c ->
            val key = complaintKey(c)
            c.ownerUid != authUid && !seen.contains(key)
        }.map { complaintKey(it) }.toSet()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptySet())

    val unreadComplaintsCount: StateFlow<Int> = unseenComplaintKeys
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0)

    fun markComplaintsAsSeen(items: List<ComplaintEntity>) {
        if (items.isEmpty()) return
        val newKeys = items.map { complaintKey(it) }.toSet()
        val updated = _seenComplaintKeys.value + newKeys
        if (updated.size != _seenComplaintKeys.value.size) {
            _seenComplaintKeys.value = updated
            seenPrefs?.edit()?.putStringSet(seenPrefsKey, updated)?.apply()
        }
    }

    @Volatile private var activeFinancesPager: FirestorePager<FinanceEntity>? = null
    private val financesPaged = readyGate
        .flatMapLatest {
            firestoreRepo.createFinancesPager().also { activeFinancesPager = it }.flow
        }
        .toPagedStateFlow()
    val finances: StateFlow<List<FinanceEntity>> = financesPaged.itemsFlow()
    val financesPaging: StateFlow<PagingUiState> = financesPaged.pagingFlow()
    fun loadMoreFinances() { viewModelScope.launch { activeFinancesPager?.loadMore() } }

    @Volatile private var activeBillsPager: FirestorePager<BillEntity>? = null
    private val billsPaged = isAdminFlow
        .flatMapLatest { isAdmin ->
            firestoreRepo.createBillsPager(isAdmin).also { activeBillsPager = it }.flow
        }
        .toPagedStateFlow()
    val bills: StateFlow<List<BillEntity>> = billsPaged.itemsFlow()
    val billsPaging: StateFlow<PagingUiState> = billsPaged.pagingFlow()
    fun loadMoreBills() { viewModelScope.launch { activeBillsPager?.loadMore() } }

    @Volatile private var activeUmkmPager: FirestorePager<UmkmEntity>? = null
    private val umkmPaged = readyGate
        .flatMapLatest {
            firestoreRepo.createUmkmPager().also { activeUmkmPager = it }.flow
        }
        .toPagedStateFlow()
    val umkmList: StateFlow<List<UmkmEntity>> = umkmPaged.itemsFlow()
    val umkmPaging: StateFlow<PagingUiState> = umkmPaged.pagingFlow()
    fun loadMoreUmkm() { viewModelScope.launch { activeUmkmPager?.loadMore() } }

    @Volatile private var activeOrphansPager: FirestorePager<OrphanEntity>? = null
    private val orphansPaged = readyGate
        .flatMapLatest {
            firestoreRepo.createOrphansPager().also { activeOrphansPager = it }.flow
        }
        .toPagedStateFlow()
    val orphans: StateFlow<List<OrphanEntity>> = orphansPaged.itemsFlow()
    val orphansPaging: StateFlow<PagingUiState> = orphansPaged.pagingFlow()
    fun loadMoreOrphans() { viewModelScope.launch { activeOrphansPager?.loadMore() } }

    @Volatile private var activeNewsPager: FirestorePager<NewsEntity>? = null
    private val newsPaged = readyGate
        .flatMapLatest {
            firestoreRepo.createNewsPager().also { activeNewsPager = it }.flow
        }
        .toPagedStateFlow()
    val newsList: StateFlow<List<NewsEntity>> = newsPaged.itemsFlow()
    val newsPaging: StateFlow<PagingUiState> = newsPaged.pagingFlow()
    fun loadMoreNews() { viewModelScope.launch { activeNewsPager?.loadMore() } }

    @Volatile private var activeProjectsPager: FirestorePager<DevelopmentProjectEntity>? = null
    private val projectsPaged = readyGate
        .flatMapLatest {
            firestoreRepo.createProjectsPager().also { activeProjectsPager = it }.flow
        }
        .toPagedStateFlow()
    val projects: StateFlow<List<DevelopmentProjectEntity>> = projectsPaged.itemsFlow()
    val projectsPaging: StateFlow<PagingUiState> = projectsPaged.pagingFlow()
    fun loadMoreProjects() { viewModelScope.launch { activeProjectsPager?.loadMore() } }

    @Volatile private var activeUsersPager: FirestorePager<UserEntity>? = null
    private val usersPaged = isAdminFlow
        .flatMapLatest { isAdmin ->
            firestoreRepo.createUsersPager(isAdmin).also { activeUsersPager = it }.flow
        }
        .toPagedStateFlow()
    val users: StateFlow<List<UserEntity>> = usersPaged.itemsFlow()
    val usersPaging: StateFlow<PagingUiState> = usersPaged.pagingFlow()
    fun loadMoreUsers() { viewModelScope.launch { activeUsersPager?.loadMore() } }

    @Volatile private var activeChatPager: FirestorePager<ChatMessageEntity>? = null
    private val chatMessagesPaged = readyGate
        .flatMapLatest {
            firestoreRepo.createChatMessagesPager().also { activeChatPager = it }.flow
        }
        .toPagedStateFlow()
    val allMessages: StateFlow<List<ChatMessageEntity>> = chatMessagesPaged.itemsFlow()
    val chatMessagesPaging: StateFlow<PagingUiState> = chatMessagesPaged.pagingFlow()
    fun loadMoreChatMessages() { viewModelScope.launch { activeChatPager?.loadMore() } }

    fun loadMoreConversationMessages(partnerName: String) {
        viewModelScope.launch {
            val pager = activeChatPager ?: return@launch
            val userList = users.value
            val canonical = resolveCanonicalChatPartner(partnerName, userList)
            val targetUid = userList.firstOrNull {
                it.fullName.equals(canonical, ignoreCase = true) ||
                    it.fullName.equals(partnerName, ignoreCase = true)
            }?.uid.orEmpty()

            fun matchesPartner(msg: ChatMessageEntity): Boolean =
                if (targetUid.isNotBlank() && msg.partnerUid.isNotBlank()) {
                    msg.partnerUid == targetUid
                } else {
                    isSameChatPartner(msg.conversationWith, partnerName, userList)
                }

            val beforeCount = allMessages.value.count(::matchesPartner)
            repeat(3) {
                val fetched = pager.loadMore()
                if (fetched <= 0) return@launch
                if (allMessages.value.count(::matchesPartner) > beforeCount) return@launch
            }
        }
    }

    val unreadChatCount: StateFlow<Int> = allMessages
        .map { list -> list.count { !it.isFromMe && !it.isRead } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0)

    @Volatile private var activeBansosPager: FirestorePager<BansosProgramEntity>? = null
    private val bansosPaged = readyGate
        .flatMapLatest {
            firestoreRepo.createBansosProgramsPager().also { activeBansosPager = it }.flow
        }
        .toPagedStateFlow()
    val bansosPrograms: StateFlow<List<BansosProgramEntity>> = bansosPaged.itemsFlow()
    val bansosPaging: StateFlow<PagingUiState> = bansosPaged.pagingFlow()
    fun loadMoreBansosPrograms() { viewModelScope.launch { activeBansosPager?.loadMore() } }

    private val clearedNotifPrefs = appContext?.getSharedPreferences("desa_ukir_cleared_notifications", Context.MODE_PRIVATE)
    private val clearedNotifPrefsKey = "cleared_notifs_$authUid"
    private val _clearedNotificationIds = MutableStateFlow<Set<String>>(
        clearedNotifPrefs?.getStringSet(clearedNotifPrefsKey, emptySet())?.toSet() ?: emptySet()
    )

    @Volatile private var activeNotificationsPager: FirestorePager<NotificationItemEntity>? = null
    private val rawNotificationsPaged = isAdminFlow
        .flatMapLatest { isAdmin ->
            firestoreRepo.createNotificationsPager(isAdmin).also { activeNotificationsPager = it }.flow
        }
        .toPagedStateFlow()
    val notificationsPaging: StateFlow<PagingUiState> = rawNotificationsPaged.pagingFlow()
    fun loadMoreNotifications() { viewModelScope.launch { activeNotificationsPager?.loadMore() } }

    val notifications: StateFlow<List<NotificationItemEntity>> = combine(
        rawNotificationsPaged.map { it.items },
        currentUser,
        _clearedNotificationIds
    ) { all, user, clearedIds ->
        all.filter { notif ->
            if (clearedIds.contains(notif.id.toString())) return@filter false
            val isChatNotif = notif.type.equals("CHAT", ignoreCase = true)
            val isNewComplaintBroadcast = notif.type.equals("COMPLAINT", ignoreCase = true) &&
                notif.title.equals("Pengaduan Baru", ignoreCase = true)
            val isPersonalRecipient = notif.recipientUid.isNotBlank() && notif.recipientUid == user.uid
            val isCreatedBySelf = if (notif.senderUid.isNotBlank()) {
                notif.senderUid == user.uid
            } else {
                notif.senderName.isNotBlank() && notif.senderName.equals(user.fullName, ignoreCase = true)
            }
            val isOwnAction = !isPersonalRecipient && isCreatedBySelf
            val targets = notif.targetRecipient
                .split("|")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val matchesTarget = targets.isEmpty() || targets.any { token ->
                when {
                    token.startsWith("ROLE:") -> user.role.equals(token.removePrefix("ROLE:"), ignoreCase = true)
                    token.startsWith("USER:") -> {
                        val targetId = token.removePrefix("USER:")
                        targetId == user.uid || targetId == user.id.toString()
                    }
                    else -> token.equals(user.fullName, ignoreCase = true)
                }
            }
            !isChatNotif && !isNewComplaintBroadcast && !isOwnAction && matchesTarget
        }
    }.toSafeStateFlow(emptyList())

    val unreadNotifCount: StateFlow<Int> = notifications
        .map { list -> list.count { !it.isRead } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0)

    private val _complaintReturnScreen = MutableStateFlow<String?>(null)
    private val _userDetailReturnScreen = MutableStateFlow<String?>(null)
    private val _profileReturnScreen = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            try {
                val result = firestoreRepo.ensureUserProfileExists(
                    email = authEmail,
                    isEmailVerified = authEmailVerified,
                    displayName = authDisplayName,
                    photoUrl = authPhotoUrl,
                    pending = pendingRegistration
                )
                result.onFailure { err ->
                    if (err is AccountDeletedException) {
                        _accountDeleted.value = true
                    } else if (AuthService.currentUid() == authUid) {
                        _uiError.value = friendlyFirestoreMessage(err, "Gagal menyiapkan profil pengguna di Firebase.")
                    }
                }
            } finally {
                _profileReady.value = true
            }
        }
    }

    private fun handleMutationResult(result: Result<Unit>, fallbackMsg: String) {
        result.onFailure { err ->
            if (err is CloudinaryConfigMissingException && isPrimaryAdmin(currentUser.value)) {
                _cloudinarySetupRequested.value = true
            } else {
                _uiError.value = friendlyFirestoreMessage(err, fallbackMsg)
            }
        }
    }

    fun saveCloudinaryConfig(
        cloudName: String,
        uploadPreset: String,
        onComplete: (Result<Unit>) -> Unit = {}
    ) {
        if (!isPrimaryAdmin(currentUser.value)) {
            onComplete(Result.failure(IllegalStateException("Hanya Admin Utama yang dapat mengatur konfigurasi media cloud.")))
            return
        }
        viewModelScope.launch {
            val result = firestoreRepo.saveCloudinaryConfig(cloudName, uploadPreset)
            handleMutationResult(result, "Gagal menyimpan konfigurasi Cloudinary.")
            if (result.isSuccess) {
                _cloudinarySetupRequested.value = false
            }
            onComplete(result)
        }
    }

    fun navigateTo(screen: String) {
        _profileReturnScreen.value = null
        _activeScreen.value = screen
    }

    fun closeProfile() {
        val returnScreen = _profileReturnScreen.value
        _profileReturnScreen.value = null
        if (!returnScreen.isNullOrBlank() && returnScreen != "profil") {
            _activeScreen.value = returnScreen
        } else {
            _activeScreen.value = "beranda"
        }
    }

    fun selectComplaint(complaint: ComplaintEntity?) {
        _complaintReturnScreen.value = null
        _selectedComplaint.value = complaint
        if (complaint != null) {
            markComplaintsAsSeen(listOf(complaint))
        }
    }

    fun openComplaintFromNotification(notif: NotificationItemEntity) {
        viewModelScope.launch {
            firestoreRepo.markNotificationAsRead(notif.id)
        }
        val list = complaints.value
        val target = (if (notif.remoteReferenceId.isNotBlank()) list.firstOrNull { it.remoteId == notif.remoteReferenceId } else null)
            ?: (if (notif.referenceId > 0L) list.firstOrNull { it.id == notif.referenceId } else null)
            ?: list.firstOrNull { notif.message.contains(it.title, ignoreCase = true) }
            ?: list.firstOrNull()
        if (target != null) {
            markComplaintsAsSeen(listOf(target))
            _complaintReturnScreen.value = "notifikasi"
            _selectedComplaint.value = target
        } else {
            _complaintReturnScreen.value = null
        }
        _activeScreen.value = "pengaduan"
    }

    fun openUserFromNotification(notif: NotificationItemEntity) {
        viewModelScope.launch {
            firestoreRepo.markNotificationAsRead(notif.id)
        }
        val allUsers = users.value
        val cur = currentUser.value
        val byUid = if (notif.remoteReferenceId.isNotBlank()) {
            allUsers.firstOrNull { it.uid == notif.remoteReferenceId }
                ?: if (cur.uid == notif.remoteReferenceId) cur else null
        } else null

        val byId = byUid ?: if (notif.referenceId > 0L) {
            allUsers.firstOrNull { it.id == notif.referenceId }
                ?: if (cur.id == notif.referenceId) cur else null
        } else {
            null
        }
        val target = byId ?: run {
            val regex = Regex("Peran untuk (.+?) telah diubah", RegexOption.IGNORE_CASE)
            val extractedName = regex.find(notif.message)?.groupValues?.getOrNull(1)?.trim()
            if (!extractedName.isNullOrBlank()) {
                findUserByName(extractedName)
            } else {
                allUsers.firstOrNull { notif.message.contains(it.fullName, ignoreCase = true) }
            }
        }
        if (target != null) {
            openUserDetail(target)
        } else {
            _activeScreen.value = "pengguna"
        }
    }

    fun closeComplaintDetail() {
        val returnScreen = _complaintReturnScreen.value
        _complaintReturnScreen.value = null
        _selectedComplaint.value = null
        activeRepliesPager = null
        _repliesPaging.value = PagingUiState()
        if (!returnScreen.isNullOrBlank()) {
            _activeScreen.value = returnScreen
        }
    }

    fun markNotificationAsRead(id: Long) {
        viewModelScope.launch {
            firestoreRepo.markNotificationAsRead(id)
        }
    }

    fun selectChatUser(userName: String?) {
        _selectedChatUser.value = userName?.let { resolveCanonicalChatPartner(it, users.value) }
    }

    fun openChatFromPush(partnerName: String?) {
        _profileReturnScreen.value = null
        _selectedUser.value = null
        _selectedComplaint.value = null
        if (!partnerName.isNullOrBlank()) {
            selectChatUser(partnerName)
            val partnerUid = users.value.firstOrNull {
                isSameChatPartner(it.fullName, partnerName, users.value)
            }?.uid.orEmpty()
            markConversationAsRead(partnerName, partnerUid)
        } else {
            selectChatUser(null)
        }
        _activeScreen.value = "pesan"
    }

    fun markConversationAsRead(partnerName: String, partnerUid: String = "") {
        val userList = users.value
        val unreadMsgs = allMessages.value.filter { msg ->
            !msg.isFromMe && !msg.isRead && (
                (partnerUid.isNotBlank() && msg.partnerUid == partnerUid) ||
                    isSameChatPartner(msg.conversationWith, partnerName, userList)
                )
        }
        if (unreadMsgs.isEmpty()) return
        viewModelScope.launch {
            firestoreRepo.markChatMessagesRead(unreadMsgs)
        }
    }

    fun selectUser(user: UserEntity?) {
        _userDetailReturnScreen.value = null
        _selectedUser.value = user
    }

    private fun isCurrentUserTarget(user: UserEntity): Boolean {
        val cur = currentUser.value
        if (user.uid.isNotBlank() && cur.uid.isNotBlank()) {
            return user.uid == cur.uid
        }
        return (user.id != 0L && user.id == cur.id) ||
            user.fullName.equals(cur.fullName, ignoreCase = true)
    }

    fun openUserDetail(user: UserEntity) {
        val current = _activeScreen.value
        if (isCurrentUserTarget(user)) {
            if (current != "profil" && current != "detail_pengguna") {
                _profileReturnScreen.value = current
            }
            _selectedUser.value = null
            _userDetailReturnScreen.value = null
            _activeScreen.value = "profil"
            return
        }
        if (current != "detail_pengguna") {
            _userDetailReturnScreen.value = current
        }
        _selectedUser.value = user
        _activeScreen.value = "detail_pengguna"
    }

    fun openUserDetailByName(rawName: String) {
        val cleaned = rawName
            .trim()
            .removePrefix("Diterbitkan oleh ")
            .removePrefix("Halo, ")
            .removePrefix("Pemohon: ")
            .removePrefix("@")
            .trim()
        if (cleaned.isEmpty()) return

        val matchedUser = findUserByName(cleaned)
        if (matchedUser != null) {
            openUserDetail(matchedUser)
            return
        }

        val matchedCitizen = citizens.value.firstOrNull {
            it.name.equals(cleaned, ignoreCase = true)
        }
        val fallbackUser = UserEntity(
            id = 0L,
            username = cleaned.lowercase().replace(" ", ""),
            fullName = matchedCitizen?.name ?: cleaned,
            phone = "-",
            address = if (matchedCitizen != null) {
                "${matchedCitizen.address} (RT ${matchedCitizen.rt}/RW ${matchedCitizen.rw})"
            } else {
                "Desa Bangunrejo"
            },
            role = if (cleaned.contains("admin", ignoreCase = true)) "ADMIN" else "WARGA",
            isVerified = matchedCitizen?.isVerified ?: false
        )
        openUserDetail(fallbackUser)
    }

    private fun findUserByName(cleanedName: String): UserEntity? {
        val all = users.value
        val cur = currentUser.value

        if (cur.fullName.equals(cleanedName, ignoreCase = true) ||
            (cleanedName.endsWith("...") && cur.fullName.startsWith(cleanedName.removeSuffix("...").trim(), ignoreCase = true))
        ) {
            return cur
        }

        val candidates = if (all.any { it.uid == cur.uid || it.id == cur.id }) all else all + cur

        candidates.firstOrNull {
            it.fullName.equals(cleanedName, ignoreCase = true)
        }?.let { return it }

        val usernameMatches = candidates.filter {
            it.username.isNotBlank() && it.username.equals(cleanedName, ignoreCase = true)
        }
        if (usernameMatches.size == 1) {
            return usernameMatches.first()
        }

        if (cleanedName.endsWith("...")) {
            val prefix = cleanedName.removeSuffix("...").trim()
            if (prefix.isNotEmpty()) {
                val prefixMatches = candidates.filter {
                    it.fullName.startsWith(prefix, ignoreCase = true)
                }
                if (prefixMatches.size == 1) {
                    return prefixMatches.first()
                }
            }
        }

        if (cleanedName.contains("admin", ignoreCase = true)) {
            candidates.firstOrNull { isPrimaryAdmin(it) }?.let { return it }
            candidates.firstOrNull { it.role.equals("ADMIN", ignoreCase = true) }?.let { return it }
        }

        return null
    }

    fun closeUserDetail() {
        val returnScreen = _userDetailReturnScreen.value
        _userDetailReturnScreen.value = null
        _selectedUser.value = null
        if (!returnScreen.isNullOrBlank() && returnScreen != "detail_pengguna") {
            _activeScreen.value = returnScreen
        } else {
            _activeScreen.value = "beranda"
        }
    }

    @Volatile
    private var activeRepliesPager: Pair<Long, FirestorePager<ComplaintReplyEntity>>? = null
    private val _repliesPaging = MutableStateFlow(PagingUiState())
    val repliesPaging: StateFlow<PagingUiState> = _repliesPaging.asStateFlow()

    fun getRepliesForComplaint(complaintId: Long): Flow<List<ComplaintReplyEntity>> = flow {
        _repliesPaging.value = PagingUiState()
        val pager = firestoreRepo.createComplaintRepliesPager(complaintId)
        activeRepliesPager = complaintId to pager
        emitAll(
            pager.flow.map { paged ->
                if (activeRepliesPager?.first == complaintId) {
                    _repliesPaging.value = paged.pagingState
                }
                paged.items
            }
        )
    }.catch { err ->
        _repliesPaging.value = PagingUiState()
        _uiError.value = friendlyFirestoreMessage(err, "Gagal memuat tanggapan pengaduan.")
        emit(emptyList())
    }

    fun loadMoreComplaintReplies() {
        viewModelScope.launch {
            activeRepliesPager?.second?.loadMore()
        }
    }

    fun getMessagesWith(userName: String): Flow<List<ChatMessageEntity>> {
        return combine(allMessages, users) { messages, userList ->
            val canonical = resolveCanonicalChatPartner(userName, userList)
            val targetUid = userList.firstOrNull {
                it.fullName.equals(canonical, ignoreCase = true) ||
                    it.fullName.equals(userName, ignoreCase = true)
            }?.uid.orEmpty()
            messages.filter { msg ->
                if (targetUid.isNotBlank() && msg.partnerUid.isNotBlank()) {
                    msg.partnerUid == targetUid
                } else {
                    isSameChatPartner(msg.conversationWith, userName, userList)
                }
            }.sortedWith(compareBy<ChatMessageEntity> { it.createdAtMillis }.thenBy { it.id })
        }
    }

    fun updateProfile(
        name: String,
        username: String,
        phone: String,
        address: String,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        val previousUser = currentUser.value
        val cleanedName = name.trim().replace(Regex("\\s+"), " ")
        if (cleanedName.length < 2) {
            onResult(Result.failure(IllegalArgumentException("Nama lengkap minimal 2 karakter.")))
            return
        }

        viewModelScope.launch {
            val result = firestoreRepo.updateProfile(
                previousUser = previousUser,
                name = cleanedName,
                username = username,
                phone = phone,
                address = address
            )
            handleMutationResult(result, "Gagal memperbarui profil.")
            onResult(result)
        }
    }

    fun updateAvatar(avatarUri: String, onComplete: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch {
            val result = firestoreRepo.updateAvatar(avatarUri)
            handleMutationResult(result, "Gagal memperbarui foto profil.")
            onComplete(result)
        }
    }

    fun changeUserRole(targetUser: UserEntity, newRole: String) {
        if (!isCurrentUserAdmin() || isPrimaryAdmin(targetUser)) return
        viewModelScope.launch {
            val actor = currentUser.value
            val result = firestoreRepo.changeUserRole(targetUser, newRole, actor.fullName)
            result.onSuccess {
                if (_selectedUser.value?.id == targetUser.id || _selectedUser.value?.uid == targetUser.uid) {
                    _selectedUser.value = targetUser.copy(role = newRole)
                }
            }
            handleMutationResult(result, "Gagal mengubah peran pengguna.")
        }
    }

    fun deleteUser(targetUser: UserEntity) {
        if (!isCurrentUserAdmin() || isPrimaryAdmin(targetUser)) return
        if (targetUser.uid == authUid || targetUser.id == currentUser.value.id) return
        viewModelScope.launch {
            val result = firestoreRepo.deleteUser(targetUser)
            result.onSuccess {
                if (_selectedUser.value?.id == targetUser.id || _selectedUser.value?.uid == targetUser.uid) {
                    _selectedUser.value = null
                }
            }
            handleMutationResult(result, "Gagal menghapus pengguna.")
        }
    }

    private fun isCurrentUserAdmin(): Boolean =
        currentUser.value.role.equals("ADMIN", ignoreCase = true) || currentUser.value.primaryAdmin

    fun addCitizen(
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
    ) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.addCitizen(
                name = name,
                nik = nik,
                noKk = noKk,
                address = address,
                rt = rt,
                rw = rw,
                familyRatio = familyRatio,
                gender = gender,
                birthInfo = birthInfo,
                occupation = occupation,
                religion = religion,
                bansos = bansos
            )
            handleMutationResult(result, "Gagal menambahkan data warga.")
        }
    }

    fun importCitizensBulk(
        rows: List<ParsedCitizenRow>,
        onComplete: (Result<Int>) -> Unit = {}
    ) {
        if (!isCurrentUserAdmin()) {
            onComplete(Result.failure(IllegalStateException("Hanya Admin yang dapat mengunggah data warga.")))
            return
        }
        viewModelScope.launch {
            val result = firestoreRepo.addCitizensBulk(rows)
            if (result.isFailure) {
                handleMutationResult(result.map { }, "Gagal mengunggah data warga secara massal.")
            }
            onComplete(result)
        }
    }

    fun updateCitizen(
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
    ) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.updateCitizen(
                citizen = citizen,
                name = name,
                nik = nik,
                noKk = noKk,
                address = address,
                rt = rt,
                rw = rw,
                familyRatio = familyRatio,
                gender = gender,
                birthInfo = birthInfo,
                occupation = occupation,
                religion = religion,
                bansos = bansos
            )
            handleMutationResult(result, "Gagal memperbarui data warga.")
        }
    }

    fun deleteCitizen(citizen: CitizenEntity) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.deleteCitizen(citizen)
            handleMutationResult(result, "Gagal menghapus data warga.")
        }
    }

    fun submitLetter(
        letterType: String,
        purpose: String,
        citizenName: String = "",
        citizenNik: String = "",
        citizenBirthInfo: String = "",
        citizenGender: String = "",
        citizenReligion: String = "",
        citizenOccupation: String = "",
        citizenAddress: String = ""
    ) {
        viewModelScope.launch {
            val user = currentUser.value
            val dateStr = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date())
            val letterNumber = "470/" + (100..999).random() + "/DS-BGR/" +
                SimpleDateFormat("MM/yyyy", Locale.getDefault()).format(Date())
            val ownCitizen = citizens.value.firstOrNull { it.ownerUid == authUid }
                ?: citizens.value.firstOrNull { it.ownerUid.isBlank() && it.name.equals(user.fullName, ignoreCase = true) }
            val result = firestoreRepo.submitLetter(
                submitterName = user.fullName,
                letterType = letterType,
                purpose = purpose,
                citizenName = citizenName.trim().ifBlank { user.fullName },
                citizenNik = citizenNik.trim().ifBlank { ownCitizen?.nik ?: "" },
                citizenBirthInfo = citizenBirthInfo.trim().ifBlank { ownCitizen?.birthInfo ?: "" },
                citizenGender = citizenGender.trim().ifBlank { ownCitizen?.gender ?: "" },
                citizenReligion = citizenReligion.trim().ifBlank { ownCitizen?.religion ?: "" },
                citizenOccupation = citizenOccupation.trim().ifBlank { ownCitizen?.occupation ?: "" },
                citizenAddress = citizenAddress.trim().ifBlank { user.address.ifBlank { ownCitizen?.address ?: "Desa Bangunrejo" } },
                requestDate = dateStr,
                letterNumber = letterNumber
            )
            handleMutationResult(result, "Gagal mengirim pengajuan surat.")
        }
    }

    fun updateLetterStatus(letter: LetterEntity, newStatus: String, notes: String = "") {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.updateLetterStatus(letter, newStatus, notes)
            handleMutationResult(result, "Gagal memperbarui status surat.")
        }
    }

    fun deleteLetter(id: Long) {
        viewModelScope.launch {
            val result = firestoreRepo.deleteLetter(id)
            handleMutationResult(result, "Gagal menghapus pengajuan surat.")
        }
    }

    fun submitComplaint(
        title: String,
        description: String,
        category: String,
        imageUrl: String = "",
        onComplete: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val user = currentUser.value
            val dateStr = SimpleDateFormat("d/M/yyyy", Locale.getDefault()).format(Date())
            val result = firestoreRepo.submitComplaint(
                title = title,
                description = description,
                category = category,
                imageUrl = imageUrl,
                authorName = user.fullName,
                authorAvatarUrl = user.avatarUrl,
                dateStr = dateStr
            )
            handleMutationResult(result, "Gagal mengirim pengaduan.")
            onComplete(result)
        }
    }

    fun updateComplaintStatus(complaint: ComplaintEntity, newStatus: String) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val actor = currentUser.value
            val result = firestoreRepo.updateComplaintStatus(complaint, newStatus, actor.fullName)
            handleMutationResult(result, "Gagal memperbarui status pengaduan.")
        }
    }

    fun triggerCloudSync() {
        val timeStr = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale("id", "ID")).format(Date())
        _syncStatus.value = SyncStatus.Success(
            "Terhubung langsung ke Firebase Firestore secara real-time.",
            timeStr
        )
    }

    fun addComplaintReply(
        complaintId: Long,
        message: String,
        imageUrl: String = "",
        replyToSender: String = "",
        replyToMessage: String = "",
        onComplete: (Result<Unit>) -> Unit = {}
    ) {
        val complaint = _selectedComplaint.value?.takeIf { it.id == complaintId }
            ?: complaints.value.firstOrNull { it.id == complaintId }
            ?: run {
                onComplete(Result.failure(IllegalStateException("Pengaduan tidak ditemukan.")))
                return
            }
        viewModelScope.launch {
            val user = currentUser.value
            val timeStr = SimpleDateFormat("d/M/yyyy HH:mm", Locale.getDefault()).format(Date())
            val result = firestoreRepo.addComplaintReply(
                complaint = complaint,
                senderName = user.fullName,
                senderRole = user.role,
                senderAvatarUrl = user.avatarUrl,
                message = message,
                imageUrl = imageUrl,
                replyToSender = replyToSender,
                replyToMessage = replyToMessage,
                timestamp = timeStr
            )
            handleMutationResult(result, "Gagal mengirim tanggapan.")
            onComplete(result)
        }
    }

    fun deleteComplaint(id: Long) {
        viewModelScope.launch {
            val result = firestoreRepo.deleteComplaint(id)
            result.onSuccess {
                if (_selectedComplaint.value?.id == id) {
                    _selectedComplaint.value = null
                }
            }
            handleMutationResult(result, "Gagal menghapus pengaduan.")
        }
    }

    fun addFinanceTransaction(title: String, type: String, amount: Long, category: String, notes: String) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val dateStr = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date())
            val periodStr = SimpleDateFormat("MMMM yyyy", Locale("id", "ID")).format(Date())
            val result = firestoreRepo.addFinanceTransaction(title, type, amount, category, dateStr, periodStr, notes)
            handleMutationResult(result, "Gagal menyimpan transaksi keuangan.")
        }
    }

    fun deleteFinance(id: Long) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.deleteFinance(id)
            handleMutationResult(result, "Gagal menghapus transaksi.")
        }
    }

    fun addBill(
        monthYear: String,
        amount: Long,
        targetUserUid: String = "",
        targetUserName: String = "",
        assignToAllWarga: Boolean = false,
        status: String = "PENDING",
        paymentMethod: String = "Transfer Bank / QRIS"
    ) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val dateStr = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date())
            val periodStr = SimpleDateFormat("MMMM yyyy", Locale("id", "ID")).format(Date())
            val result = if (assignToAllWarga) {
                val targets = users.value
                    .filter { it.uid.isNotBlank() && !it.role.equals("ADMIN", ignoreCase = true) }
                    .ifEmpty { listOf(currentUser.value) }
                firestoreRepo.addBillsForUsers(
                    targets = targets,
                    monthYear = monthYear,
                    amount = amount,
                    status = status,
                    paymentDate = dateStr,
                    periodStr = periodStr,
                    paymentMethod = paymentMethod
                )
            } else {
                val resolvedUid = targetUserUid.ifBlank { currentUser.value.uid }
                val resolvedName = targetUserName.ifBlank { currentUser.value.fullName }
                firestoreRepo.addBill(
                    targetUid = resolvedUid,
                    targetUserName = resolvedName,
                    monthYear = monthYear,
                    amount = amount,
                    status = status,
                    paymentDate = dateStr,
                    periodStr = periodStr,
                    paymentMethod = paymentMethod
                )
            }
            handleMutationResult(result, "Gagal menambahkan tagihan iuran.")
        }
    }

    fun deleteBill(id: Long) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.deleteBill(id)
            handleMutationResult(result, "Gagal menghapus tagihan iuran.")
        }
    }

    fun payBill(bill: BillEntity, paymentMethod: String = bill.paymentMethod) {
        viewModelScope.launch {
            val dateStr = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date())
            val periodStr = SimpleDateFormat("MMMM yyyy", Locale("id", "ID")).format(Date())
            val payerName = if (isCurrentUserAdmin() && bill.ownerUid.isNotBlank() && bill.ownerUid != currentUser.value.uid) {
                users.value.firstOrNull { it.uid == bill.ownerUid }?.fullName?.ifBlank { currentUser.value.fullName }
                    ?: currentUser.value.fullName
            } else {
                currentUser.value.fullName
            }
            val result = firestoreRepo.payBill(
                bill = bill.copy(paymentMethod = paymentMethod),
                payerName = payerName,
                dateStr = dateStr,
                periodStr = periodStr
            )
            handleMutationResult(result, "Gagal memproses pembayaran iuran.")
        }
    }

    fun addUmkmProduct(title: String, category: String, seller: String, desc: String, price: Long, phone: String) {
        viewModelScope.launch {
            val result = firestoreRepo.addUmkmProduct(title, category, seller, desc, price, phone)
            handleMutationResult(result, "Gagal menambahkan produk UMKM.")
        }
    }

    fun deleteUmkm(id: Long) {
        viewModelScope.launch {
            val result = firestoreRepo.deleteUmkm(id)
            handleMutationResult(result, "Gagal menghapus produk UMKM.")
        }
    }

    fun addOrphan(name: String, age: String, education: String, schoolStatus: String, guardian: String, bansos: String) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.addOrphan(name, age, education, schoolStatus, guardian, bansos)
            handleMutationResult(result, "Gagal menambahkan data anak yatim.")
        }
    }

    fun deleteOrphan(id: Long) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.deleteOrphan(id)
            handleMutationResult(result, "Gagal menghapus data anak yatim.")
        }
    }

    fun addNews(title: String, content: String, category: String) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val dateStr = SimpleDateFormat("d MMMM yyyy", Locale("id", "ID")).format(Date())
            val result = firestoreRepo.addNews(
                title = title,
                content = content,
                category = category,
                dateStr = dateStr,
                publisher = "Diterbitkan oleh ${currentUser.value.fullName}"
            )
            handleMutationResult(result, "Gagal menerbitkan pengumuman.")
        }
    }

    fun deleteNews(id: Long) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.deleteNews(id)
            handleMutationResult(result, "Gagal menghapus pengumuman.")
        }
    }

    fun addProject(title: String, location: String, budget: Long, progress: Int, status: String, targetDate: String, funds: String) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val startDate = SimpleDateFormat("dd MMMM yyyy", Locale("id", "ID")).format(Date())
            val result = firestoreRepo.addProject(title, location, budget, progress, status, startDate, targetDate, funds)
            handleMutationResult(result, "Gagal menambahkan proyek pembangunan.")
        }
    }

    fun updateProjectProgress(project: DevelopmentProjectEntity, newProgress: Int, newStatus: String) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.updateProjectProgress(project, newProgress, newStatus)
            handleMutationResult(result, "Gagal memperbarui progres proyek.")
        }
    }

    fun sendMessage(
        toUser: String,
        messageText: String,
        imageUrl: String = "",
        onComplete: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val user = currentUser.value
            val userList = users.value
            val canonicalRecipient = resolveCanonicalChatPartner(toUser, userList)

            val recipientUser = userList.firstOrNull { candidate ->
                candidate.uid != authUid && (
                    candidate.fullName.equals(canonicalRecipient, ignoreCase = true) ||
                        (candidate.username.isNotBlank() && candidate.username.equals(canonicalRecipient, ignoreCase = true)) ||
                        candidate.fullName.equals(toUser.trim(), ignoreCase = true)
                    )
            } ?: if (canonicalRecipient.contains("admin", ignoreCase = true) || toUser.contains("admin", ignoreCase = true)) {
                userList.firstOrNull { it.uid != authUid && isPrimaryAdmin(it) }
                    ?: userList.firstOrNull { it.uid != authUid && it.role.equals("ADMIN", ignoreCase = true) }
            } else {
                null
            }

            val recipientUid = recipientUser?.uid?.takeIf { it.isNotBlank() }
                ?: recipientUser?.let { firestoreRepo.resolveDocId("users", it.id) }
                ?: allMessages.value.firstOrNull {
                    it.partnerUid.isNotBlank() && isSameChatPartner(it.conversationWith, toUser, userList)
                }?.partnerUid
                ?: ""

            if (recipientUid.isBlank()) {
                val err = IllegalStateException("Pengguna tujuan belum ditemukan di Firebase.")
                _uiError.value = err.message
                onComplete(Result.failure(err))
                return@launch
            }

            val timeStr = SimpleDateFormat("d MMM HH.mm", Locale("id", "ID")).format(Date())
            val result = firestoreRepo.sendMessage(
                senderName = user.fullName,
                recipientUid = recipientUid,
                recipientName = recipientUser?.fullName?.ifBlank { canonicalRecipient } ?: canonicalRecipient,
                messageText = messageText,
                imageUrl = imageUrl,
                timeStr = timeStr
            )
            handleMutationResult(result, "Gagal mengirim pesan.")
            onComplete(result)
        }
    }

    fun deleteConversation(partnerName: String, partnerUid: String = "") {
        viewModelScope.launch {
            val resolvedUid = partnerUid.ifBlank {
                users.value.firstOrNull {
                    isSameChatPartner(it.fullName, partnerName, users.value)
                }?.uid.orEmpty()
            }
            val result = firestoreRepo.deleteConversation(partnerName, users.value, resolvedUid)
            handleMutationResult(result, "Gagal menghapus percakapan.")
        }
    }

    fun markAllNotificationsAsRead() {
        viewModelScope.launch {
            notifications.value.filter { !it.isRead }.forEach { notif ->
                firestoreRepo.markNotificationAsRead(notif.id)
            }
        }
    }

    fun clearAllNotifications() {
        val currentList = notifications.value
        if (currentList.isEmpty()) return
        val newClearedIds = currentList.map { it.id.toString() }.toSet()
        val updatedCleared = _clearedNotificationIds.value + newClearedIds
        _clearedNotificationIds.value = updatedCleared
        clearedNotifPrefs?.edit()?.putStringSet(clearedNotifPrefsKey, updatedCleared)?.apply()

        viewModelScope.launch {
            currentList.filter { !it.isRead }.forEach { notif ->
                firestoreRepo.markNotificationAsRead(notif.id)
            }
        }
    }

    fun addBansosProgram(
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
    ) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.addBansosProgram(
                name,
                category,
                benefitAmount,
                schedule,
                distributionLocation,
                status,
                quota,
                criteria,
                requiredDocuments,
                description
            )
            handleMutationResult(result, "Gagal menambahkan program bansos.")
        }
    }

    fun updateBansosProgramStatus(program: BansosProgramEntity, newStatus: String, newDisbursedCount: Int) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.updateBansosProgramStatus(program, newStatus, newDisbursedCount)
            handleMutationResult(result, "Gagal memperbarui status bansos.")
        }
    }

    fun deleteBansosProgram(id: Long) {
        if (!isCurrentUserAdmin()) return
        viewModelScope.launch {
            val result = firestoreRepo.deleteBansosProgram(id)
            handleMutationResult(result, "Gagal menghapus program bansos.")
        }
    }
}

fun resolveCanonicalChatPartner(rawName: String, users: List<UserEntity>): String {
    val cleaned = rawName.trim()
    if (cleaned.isEmpty()) return ""

    users.firstOrNull {
        it.fullName.equals(cleaned, ignoreCase = true)
    }?.let { return it.fullName }

    val usernameMatches = users.filter {
        it.username.isNotBlank() && it.username.equals(cleaned, ignoreCase = true)
    }
    if (usernameMatches.size == 1) {
        return usernameMatches.first().fullName
    }

    if (cleaned.endsWith("...")) {
        val prefix = cleaned.removeSuffix("...").trim()
        if (prefix.length >= 3) {
            users.firstOrNull {
                it.fullName.startsWith(prefix, ignoreCase = true)
            }?.let { return it.fullName }
        }
    }

    if (cleaned.length >= 3) {
        val wordMatches = users.filter {
            it.fullName.startsWith("$cleaned ", ignoreCase = true)
        }
        if (wordMatches.size == 1) {
            return wordMatches.first().fullName
        }
        if (cleaned.equals("Administrator", ignoreCase = true) || cleaned.equals("Admin", ignoreCase = true)) {
            users.firstOrNull { isPrimaryAdmin(it) }?.let { return it.fullName }
            users.firstOrNull { it.role.equals("ADMIN", ignoreCase = true) }?.let { return it.fullName }
        }
    }

    return cleaned
}

fun isSameChatPartner(partnerA: String, partnerB: String, users: List<UserEntity>): Boolean {
    val a = partnerA.trim()
    val b = partnerB.trim()
    if (a.isEmpty() || b.isEmpty()) return false
    if (a.equals(b, ignoreCase = true)) return true

    val canonicalA = resolveCanonicalChatPartner(a, users)
    val canonicalB = resolveCanonicalChatPartner(b, users)
    if (canonicalA.equals(canonicalB, ignoreCase = true)) return true

    if (a.endsWith("...")) {
        val prefix = a.removeSuffix("...").trim()
        if (prefix.length >= 3 && b.startsWith(prefix, ignoreCase = true)) return true
    }
    if (b.endsWith("...")) {
        val prefix = b.removeSuffix("...").trim()
        if (prefix.length >= 3 && a.startsWith(prefix, ignoreCase = true)) return true
    }
    return false
}

fun isPrimaryAdmin(user: UserEntity): Boolean = user.primaryAdmin
