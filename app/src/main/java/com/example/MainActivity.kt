package com.example

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.auth.AuthService
import com.example.data.auth.attemptAutoSignIn
import com.example.data.auth.authStateFlow
import com.example.data.auth.onGoogleSignInClicked
import com.example.data.auth.signOutGoogle
import com.example.data.remote.FirestoreDesaRepository
import com.example.data.remote.PendingRegistration
import com.example.ui.components.CloudinarySettingsDialog
import com.example.ui.components.DesaBottomBar
import com.example.ui.screens.*
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.VillageGreen
import com.example.util.NotificationHelper
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

data class PushDeepLink(
    val screen: String,
    val chatPartner: String?,
    val nonce: Long = System.nanoTime()
)

class MainActivity : ComponentActivity() {
    private val pushDeepLinkState = mutableStateOf<PushDeepLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        extractDeepLink(intent)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                DesaDigitalApp(
                    deepLink = pushDeepLinkState.value,
                    onConsumeDeepLink = { pushDeepLinkState.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractDeepLink(intent)
    }

    private fun extractDeepLink(intent: Intent?) {
        val targetScreen = intent?.getStringExtra(NotificationHelper.EXTRA_TARGET_SCREEN)
        if (!targetScreen.isNullOrBlank()) {
            val chatPartner = intent.getStringExtra(NotificationHelper.EXTRA_CHAT_PARTNER)
            pushDeepLinkState.value = PushDeepLink(targetScreen, chatPartner)
            intent.removeExtra(NotificationHelper.EXTRA_TARGET_SCREEN)
            intent.removeExtra(NotificationHelper.EXTRA_CHAT_PARTNER)
        }
    }
}

@Composable
fun DesaDigitalApp(
    deepLink: PushDeepLink? = null,
    onConsumeDeepLink: () -> Unit = {}
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    LaunchedEffect(Unit) {
        NotificationHelper.clearAllSystemNotifications(appContext)
    }

    val firebaseUser by Firebase.auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

    var authScreen by remember { mutableStateOf("landing") }
    var authLoading by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    var pendingRegistration by remember { mutableStateOf<PendingRegistration?>(null) }

    LaunchedEffect(Unit) {
        attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = {
                authLoading = false
                authError = null
            },
            onUnauthenticated = {
                authLoading = false
            },
            scope = scope
        )
    }

    val activeUser = firebaseUser
    if (activeUser == null) {
        val triggerGoogleSignIn = {
            pendingRegistration = null
            authLoading = true
            authError = null
            onGoogleSignInClicked(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = {
                    authLoading = false
                    authError = null
                },
                onAuthError = { msg ->
                    authLoading = false
                    authError = msg
                },
                scope = scope,
                onAuthCancelled = {
                    authLoading = false
                }
            )
        }

        val triggerPasswordLogin: (String, String) -> Unit = { identifier, password ->
            pendingRegistration = null
            authLoading = true
            authError = null
            scope.launch {
                val res = AuthService.signInWithIdentifierAndPassword(
                    context = context,
                    identifier = identifier,
                    password = password
                )
                res.onSuccess {
                    authLoading = false
                    authError = null
                }.onFailure { err ->
                    authLoading = false
                    authError = err.message ?: "Gagal masuk ke akun."
                }
            }
        }

        val triggerPasswordRegister: (PendingRegistration, String) -> Unit = { pending, password ->
            pendingRegistration = pending
            authLoading = true
            authError = null
            scope.launch {
                val res = AuthService.registerWithPhoneAndPassword(
                    context = context,
                    fullName = pending.fullName,
                    phone = pending.phone,
                    password = password
                )
                res.onSuccess {
                    authLoading = false
                    authError = null
                }.onFailure { err ->
                    pendingRegistration = null
                    authLoading = false
                    authError = err.message ?: "Pendaftaran gagal."
                }
            }
        }

        when (authScreen) {
            "login" -> LoginScreen(
                onBack = {
                    authError = null
                    authScreen = "landing"
                },
                onNavigateToRegister = {
                    authError = null
                    authScreen = "register"
                },
                onPasswordLogin = triggerPasswordLogin,
                onGoogleSignIn = triggerGoogleSignIn,
                isLoading = authLoading,
                errorMessage = authError
            )

            "register" -> RegisterScreen(
                onBack = {
                    authError = null
                    authScreen = "landing"
                },
                onNavigateToLogin = {
                    authError = null
                    authScreen = "login"
                },
                onRegisterWithPassword = triggerPasswordRegister,
                onGoogleSignIn = triggerGoogleSignIn,
                isLoading = authLoading,
                externalError = authError
            )

            else -> LandingAuthScreen(
                onGoogleSignIn = triggerGoogleSignIn,
                onNavigateToLogin = {
                    authError = null
                    authScreen = "login"
                },
                onNavigateToRegister = {
                    authError = null
                    authScreen = "register"
                },
                isLoading = authLoading,
                errorMessage = authError
            )
        }
    } else {
        key(activeUser.uid) {
            AuthenticatedDesaContent(
                firebaseUser = activeUser,
                initialRegistration = pendingRegistration,
                deepLink = deepLink,
                onConsumeDeepLink = onConsumeDeepLink,
                onConsumeRegistration = {
                    pendingRegistration = null
                    authLoading = false
                    authError = null
                },
                onSignOut = {
                    pendingRegistration = null
                    signOutGoogle(credentialManager, scope) {
                        authScreen = "landing"
                        authError = null
                        authLoading = false
                    }
                }
            )
        }
    }
}

@Composable
private fun AuthenticatedDesaContent(
    firebaseUser: FirebaseUser,
    initialRegistration: PendingRegistration?,
    deepLink: PushDeepLink?,
    onConsumeDeepLink: () -> Unit,
    onConsumeRegistration: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val appContext = context.applicationContext

    val viewModel: MainViewModel = viewModel(
        key = firebaseUser.uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val firestoreDb = FirebaseFirestore.getInstance(
                    app.getString(R.string.firestore_database_id)
                )
                val repo = FirestoreDesaRepository(firestoreDb, appContext = appContext)
                MainViewModel(
                    firestoreRepo = repo,
                    authUid = firebaseUser.uid,
                    authEmail = firebaseUser.email ?: "",
                    authEmailVerified = firebaseUser.isEmailVerified,
                    authDisplayName = firebaseUser.displayName ?: "",
                    authPhotoUrl = firebaseUser.photoUrl?.toString() ?: "",
                    pendingRegistration = initialRegistration,
                    appContext = appContext
                )
            }
        }
    )

    LaunchedEffect(firebaseUser.uid) {
        onConsumeRegistration()
    }

    LaunchedEffect(deepLink) {
        deepLink?.let { target ->
            if (target.screen == "pesan") {
                viewModel.openChatFromPush(target.chatPartner)
            } else {
                viewModel.navigateTo(target.screen)
            }
            onConsumeDeepLink()
        }
    }

    val uiError by viewModel.uiError.collectAsStateWithLifecycle()
    uiError?.let { msg ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { viewModel.clearUiError() },
            title = { Text("Terjadi Kendala") },
            text = { Text(msg) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { viewModel.clearUiError() }) {
                    Text("Tutup")
                }
            }
        )
    }

    val isAccountDeleted by viewModel.isAccountDeleted.collectAsStateWithLifecycle()
    val profileReady by viewModel.profileReady.collectAsStateWithLifecycle()

    LaunchedEffect(isAccountDeleted) {
        if (isAccountDeleted) {
            Toast.makeText(
                context,
                "Akun Anda telah dihapus oleh Administrator dan tidak dapat digunakan lagi.",
                Toast.LENGTH_LONG
            ).show()
            onSignOut()
        }
    }

    if (isAccountDeleted || !profileReady) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = VillageGreen)
        }
        return
    }

    val currentUser by viewModel.currentUser.collectAsStateWithLifecycle()
    val activeScreen by viewModel.activeScreen.collectAsStateWithLifecycle()
    val unreadNotifCount by viewModel.unreadNotifCount.collectAsStateWithLifecycle()
    val unreadChatCount by viewModel.unreadChatCount.collectAsStateWithLifecycle()
    val unreadComplaintsCount by viewModel.unreadComplaintsCount.collectAsStateWithLifecycle()

    val complaints by viewModel.complaints.collectAsStateWithLifecycle()
    val finances by viewModel.finances.collectAsStateWithLifecycle()
    val newsList by viewModel.newsList.collectAsStateWithLifecycle()
    val notifications by viewModel.notifications.collectAsStateWithLifecycle()
    val users by viewModel.users.collectAsStateWithLifecycle()
    val allMessages by viewModel.allMessages.collectAsStateWithLifecycle()
    val selectedUser by viewModel.selectedUser.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    val cloudinarySetupRequested by viewModel.cloudinarySetupRequested.collectAsStateWithLifecycle()
    val cloudinaryConfig by viewModel.cloudinaryConfig.collectAsStateWithLifecycle()
    var isSavingCloudinary by remember { mutableStateOf(false) }

    if (cloudinarySetupRequested && isPrimaryAdmin(currentUser)) {
        CloudinarySettingsDialog(
            initialCloudName = cloudinaryConfig.first,
            initialUploadPreset = cloudinaryConfig.second,
            isSaving = isSavingCloudinary,
            onDismiss = {
                if (!isSavingCloudinary) viewModel.dismissCloudinarySetupPrompt()
            },
            onSave = { cloudName, uploadPreset ->
                isSavingCloudinary = true
                viewModel.saveCloudinaryConfig(cloudName, uploadPreset) { res ->
                    isSavingCloudinary = false
                    if (res.isSuccess) {
                        Toast.makeText(
                            context,
                            "Konfigurasi Cloudinary berhasil disimpan dan disinkronkan.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )
    }

    val showBottomBar = activeScreen != "detail_pengguna" && activeScreen != "pengaturan_aplikasi"

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            if (showBottomBar) {
                DesaBottomBar(
                    currentScreen = activeScreen,
                    unreadNotifCount = unreadNotifCount,
                    unreadChatCount = unreadChatCount,
                    userAvatarUrl = currentUser.avatarUrl,
                    onNavigate = { target ->
                        viewModel.selectUser(null)
                        viewModel.selectComplaint(null)
                        viewModel.selectChatUser(null)
                        viewModel.navigateTo(target)
                    }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = if (showBottomBar) innerPadding.calculateBottomPadding() else Dp(0f))
                .let {
                    if (showBottomBar) it.consumeWindowInsets(WindowInsets.navigationBars) else it
                }
        ) {
            when (activeScreen) {
                "beranda" -> HomeScreen(
                    currentUser = currentUser,
                    finances = finances,
                    newsList = newsList,
                    unreadComplaintsCount = unreadComplaintsCount,
                    onNavigate = { viewModel.navigateTo(it) },
                    onUserClick = { viewModel.openUserDetailByName(it) },
                    onOpenAppSettings = { viewModel.navigateTo("pengaturan_aplikasi") }
                )

                "pengaturan_aplikasi" -> {
                    if (isPrimaryAdmin(currentUser)) {
                        AppSettingsScreen(
                            cloudinaryConfig = cloudinaryConfig,
                            onBack = { viewModel.navigateTo("beranda") },
                            onNavigate = { viewModel.navigateTo(it) },
                            onSaveCloudinaryConfig = { cloudName, uploadPreset, onComplete ->
                                viewModel.saveCloudinaryConfig(cloudName, uploadPreset, onComplete)
                            }
                        )
                    } else {
                        LaunchedEffect(Unit) {
                            viewModel.navigateTo("beranda")
                        }
                    }
                }

                "pesan" -> ChatScreen(
                    viewModel = viewModel,
                    currentUser = currentUser,
                    onBack = { viewModel.navigateTo("beranda") },
                    onNewMessageClick = { viewModel.navigateTo("pesan_baru") },
                    onUserClick = { viewModel.openUserDetailByName(it) }
                )

                "pesan_baru" -> {
                    val usersPaging by viewModel.usersPaging.collectAsStateWithLifecycle()
                    NewMessageScreen(
                        currentUser = currentUser,
                        users = users,
                        allMessages = allMessages,
                        onBack = { viewModel.navigateTo("pesan") },
                        onSelectRecipient = { recipient ->
                            viewModel.selectChatUser(recipient.fullName)
                            viewModel.navigateTo("pesan")
                        },
                        onUserClick = { viewModel.openUserDetail(it) },
                        usersPaging = usersPaging,
                        onLoadMoreUsers = { viewModel.loadMoreUsers() }
                    )
                }

                "notifikasi" -> {
                    val notificationsPaging by viewModel.notificationsPaging.collectAsStateWithLifecycle()
                    NotificationsScreen(
                        notifications = notifications,
                        onBack = { viewModel.navigateTo("beranda") },
                        onMarkAllAsRead = { viewModel.markAllNotificationsAsRead() },
                        onClearAllNotifications = { viewModel.clearAllNotifications() },
                        onNotificationClick = { notif ->
                            when {
                                notif.type == "COMPLAINT" -> viewModel.openComplaintFromNotification(notif)
                                notif.type == "ROLE_CHANGE" || notif.title.equals("Hak Akses Diperbarui", ignoreCase = true) -> {
                                    viewModel.openUserFromNotification(notif)
                                }
                                notif.type == "LETTER" -> {
                                    viewModel.markNotificationAsRead(notif.id)
                                    viewModel.navigateTo("surat")
                                }
                                notif.type == "ANNOUNCEMENT" -> {
                                    viewModel.markNotificationAsRead(notif.id)
                                    viewModel.navigateTo("pengumuman")
                                }
                                notif.type == "FINANCE" -> {
                                    viewModel.markNotificationAsRead(notif.id)
                                    viewModel.navigateTo("keuangan")
                                }
                                else -> {
                                    viewModel.markNotificationAsRead(notif.id)
                                    viewModel.navigateTo("beranda")
                                }
                            }
                        },
                        notificationsPaging = notificationsPaging,
                        onLoadMore = { viewModel.loadMoreNotifications() }
                    )
                }

                "profil" -> {
                    val letters by viewModel.letters.collectAsStateWithLifecycle()
                    ProfileScreen(
                        currentUser = currentUser,
                        complaints = complaints,
                        letters = letters,
                        onBack = { viewModel.closeProfile() },
                        onNavigate = { viewModel.navigateTo(it) },
                        onUpdateProfile = { name, username, phone, address, onResult ->
                            viewModel.updateProfile(
                                name = name,
                                username = username,
                                phone = phone,
                                address = address,
                                onResult = onResult
                            )
                        },
                        onUpdateAvatar = { avatarUri, onComplete ->
                            viewModel.updateAvatar(avatarUri, onComplete)
                        },
                        onLogout = onSignOut
                    )
                }

                "daftar_warga" -> {
                    val citizens by viewModel.citizens.collectAsStateWithLifecycle()
                    val citizensPaging by viewModel.citizensPaging.collectAsStateWithLifecycle()
                    CitizenListScreen(
                        citizens = citizens,
                        currentUser = currentUser,
                        onBack = { viewModel.navigateTo("beranda") },
                        onAddCitizen = { name, nik, noKk, addr, rt, rw, ratio, gender, birthInfo, occupation, religion, bansos ->
                            viewModel.addCitizen(name, nik, noKk, addr, rt, rw, ratio, gender, birthInfo, occupation, religion, bansos)
                        },
                        onUpdateCitizen = { citizen, name, nik, noKk, addr, rt, rw, ratio, gender, birthInfo, occupation, religion, bansos ->
                            viewModel.updateCitizen(citizen, name, nik, noKk, addr, rt, rw, ratio, gender, birthInfo, occupation, religion, bansos)
                        },
                        onDeleteCitizen = { viewModel.deleteCitizen(it) },
                        onImportCitizensBulk = { rows, onComplete ->
                            viewModel.importCitizensBulk(rows, onComplete)
                        },
                        onSyncCloud = { viewModel.triggerCloudSync() },
                        syncStatus = syncStatus,
                        citizensPaging = citizensPaging,
                        onLoadMore = { viewModel.loadMoreCitizens() }
                    )
                }

                "pengaduan" -> ComplaintsScreen(
                    viewModel = viewModel,
                    currentUser = currentUser,
                    complaints = complaints,
                    onBack = { viewModel.navigateTo("beranda") }
                )

                "surat" -> {
                    val letters by viewModel.letters.collectAsStateWithLifecycle()
                    val lettersPaging by viewModel.lettersPaging.collectAsStateWithLifecycle()
                    LettersScreen(
                        currentUser = currentUser,
                        letters = letters,
                        users = users,
                        onBack = { viewModel.navigateTo("beranda") },
                        onSubmitLetter = { type, purpose, name, nik, birthInfo, gender, religion, occupation, address ->
                            viewModel.submitLetter(
                                letterType = type,
                                purpose = purpose,
                                citizenName = name,
                                citizenNik = nik,
                                citizenBirthInfo = birthInfo,
                                citizenGender = gender,
                                citizenReligion = religion,
                                citizenOccupation = occupation,
                                citizenAddress = address
                            )
                        },
                        onUpdateLetterStatus = { letter, status, notes ->
                            viewModel.updateLetterStatus(letter, status, notes)
                        },
                        onDeleteLetter = { viewModel.deleteLetter(it) },
                        onUserClick = { viewModel.openUserDetailByName(it) },
                        lettersPaging = lettersPaging,
                        onLoadMore = { viewModel.loadMoreLetters() }
                    )
                }

                "iuran" -> {
                    val bills by viewModel.bills.collectAsStateWithLifecycle()
                    val billsPaging by viewModel.billsPaging.collectAsStateWithLifecycle()
                    BillsScreen(
                        bills = bills,
                        currentUser = currentUser,
                        users = users,
                        onBack = { viewModel.navigateTo("beranda") },
                        onPayBill = { bill, method -> viewModel.payBill(bill, method) },
                        onAddBill = { monthYear, amount, targetUid, targetName, assignToAll, status, method ->
                            viewModel.addBill(
                                monthYear = monthYear,
                                amount = amount,
                                targetUserUid = targetUid,
                                targetUserName = targetName,
                                assignToAllWarga = assignToAll,
                                status = status,
                                paymentMethod = method
                            )
                        },
                        onDeleteBill = { viewModel.deleteBill(it) },
                        billsPaging = billsPaging,
                        onLoadMore = { viewModel.loadMoreBills() }
                    )
                }

                "keuangan" -> {
                    val financesPaging by viewModel.financesPaging.collectAsStateWithLifecycle()
                    FinanceScreen(
                        currentUser = currentUser,
                        finances = finances,
                        onBack = { viewModel.navigateTo("beranda") },
                        onAddTransaction = { title, type, amount, category, notes ->
                            viewModel.addFinanceTransaction(title, type, amount, category, notes)
                        },
                        onDeleteTransaction = { viewModel.deleteFinance(it) },
                        financesPaging = financesPaging,
                        onLoadMore = { viewModel.loadMoreFinances() }
                    )
                }

                "umkm" -> {
                    val umkmList by viewModel.umkmList.collectAsStateWithLifecycle()
                    val umkmPaging by viewModel.umkmPaging.collectAsStateWithLifecycle()
                    UmkmScreen(
                        currentUser = currentUser,
                        umkmList = umkmList,
                        onBack = { viewModel.navigateTo("beranda") },
                        onAddUmkm = { title, category, seller, desc, price, phone ->
                            viewModel.addUmkmProduct(title, category, seller, desc, price, phone)
                        },
                        onDeleteUmkm = { viewModel.deleteUmkm(it) },
                        onUserClick = { viewModel.openUserDetailByName(it) },
                        umkmPaging = umkmPaging,
                        onLoadMore = { viewModel.loadMoreUmkm() }
                    )
                }

                "anak_yatim" -> {
                    val orphans by viewModel.orphans.collectAsStateWithLifecycle()
                    val orphansPaging by viewModel.orphansPaging.collectAsStateWithLifecycle()
                    OrphansScreen(
                        currentUser = currentUser,
                        orphans = orphans,
                        onBack = { viewModel.navigateTo("beranda") },
                        onAddOrphan = { name, age, edu, status, guardian, bansos ->
                            viewModel.addOrphan(name, age, edu, status, guardian, bansos)
                        },
                        onDeleteOrphan = { viewModel.deleteOrphan(it) },
                        orphansPaging = orphansPaging,
                        onLoadMore = { viewModel.loadMoreOrphans() }
                    )
                }

                "bansos" -> {
                    val bansosPrograms by viewModel.bansosPrograms.collectAsStateWithLifecycle()
                    val bansosPaging by viewModel.bansosPaging.collectAsStateWithLifecycle()
                    val citizens by viewModel.citizens.collectAsStateWithLifecycle()
                    val citizensPaging by viewModel.citizensPaging.collectAsStateWithLifecycle()
                    val orphans by viewModel.orphans.collectAsStateWithLifecycle()
                    BansosScreen(
                        currentUser = currentUser,
                        bansosPrograms = bansosPrograms,
                        citizens = citizens,
                        orphans = orphans,
                        onBack = { viewModel.navigateTo("beranda") },
                        onAddProgram = { name, cat, amount, schedule, loc, status, quota, criteria, docs, desc ->
                            viewModel.addBansosProgram(name, cat, amount, schedule, loc, status, quota, criteria, docs, desc)
                        },
                        onUpdateStatus = { program, newStatus, newDisbursed ->
                            viewModel.updateBansosProgramStatus(program, newStatus, newDisbursed)
                        },
                        onDeleteProgram = { viewModel.deleteBansosProgram(it) },
                        onAskAdmin = {
                            val adminPartner = users.firstOrNull { isPrimaryAdmin(it) }?.fullName
                                ?: users.firstOrNull { it.role.equals("ADMIN", ignoreCase = true) }?.fullName
                                ?: "Admin"
                            viewModel.selectChatUser(adminPartner)
                            viewModel.navigateTo("pesan")
                        },
                        onRequestSktm = { viewModel.navigateTo("surat") },
                        onUserClick = { viewModel.openUserDetailByName(it) },
                        bansosPaging = bansosPaging,
                        onLoadMorePrograms = { viewModel.loadMoreBansosPrograms() },
                        citizensPaging = citizensPaging,
                        onLoadMoreCitizens = { viewModel.loadMoreCitizens() }
                    )
                }

                "pengumuman" -> {
                    val newsPaging by viewModel.newsPaging.collectAsStateWithLifecycle()
                    NewsScreen(
                        currentUser = currentUser,
                        newsList = newsList,
                        onBack = { viewModel.navigateTo("beranda") },
                        onAddNews = { title, content, cat -> viewModel.addNews(title, content, cat) },
                        onDeleteNews = { viewModel.deleteNews(it) },
                        onUserClick = { viewModel.openUserDetailByName(it) },
                        newsPaging = newsPaging,
                        onLoadMore = { viewModel.loadMoreNews() }
                    )
                }

                "pengguna" -> {
                    val citizens by viewModel.citizens.collectAsStateWithLifecycle()
                    val letters by viewModel.letters.collectAsStateWithLifecycle()
                    val usersPaging by viewModel.usersPaging.collectAsStateWithLifecycle()
                    UsersListScreen(
                        currentUser = currentUser,
                        users = users,
                        selectedUser = selectedUser,
                        citizens = citizens,
                        complaints = complaints,
                        letters = letters,
                        onSelectUser = { target ->
                            val isSelfTarget = target != null && (
                                if (target.uid.isNotBlank() && currentUser.uid.isNotBlank()) {
                                    target.uid == currentUser.uid
                                } else {
                                    target.id == currentUser.id || target.fullName.equals(currentUser.fullName, ignoreCase = true)
                                }
                            )
                            if (isSelfTarget) {
                                viewModel.openUserDetail(target!!)
                            } else {
                                viewModel.selectUser(target)
                            }
                        },
                        onBack = {
                            viewModel.selectUser(null)
                            viewModel.navigateTo("beranda")
                        },
                        onChangeUserRole = { user, newRole -> viewModel.changeUserRole(user, newRole) },
                        onDeleteUser = { user -> viewModel.deleteUser(user) },
                        onStartChat = { targetUserName ->
                            viewModel.selectUser(null)
                            if (targetUserName.equals(currentUser.fullName, ignoreCase = true)) {
                                viewModel.selectChatUser(null)
                            } else {
                                viewModel.selectChatUser(targetUserName)
                            }
                            viewModel.navigateTo("pesan")
                        },
                        usersPaging = usersPaging,
                        onLoadMore = { viewModel.loadMoreUsers() }
                    )
                }

                "detail_pengguna" -> {
                    val citizens by viewModel.citizens.collectAsStateWithLifecycle()
                    val letters by viewModel.letters.collectAsStateWithLifecycle()
                    val targetUser = selectedUser?.let { sel ->
                        users.firstOrNull {
                            if (sel.uid.isNotBlank() && it.uid.isNotBlank()) it.uid == sel.uid else it.id == sel.id
                        } ?: sel
                    }
                    val isSelfDetail = targetUser == null || (
                        if (targetUser.uid.isNotBlank() && currentUser.uid.isNotBlank()) {
                            targetUser.uid == currentUser.uid
                        } else {
                            targetUser.id == currentUser.id || targetUser.fullName.equals(currentUser.fullName, ignoreCase = true)
                        }
                    )
                    if (isSelfDetail) {
                        LaunchedEffect(Unit) {
                            viewModel.selectUser(null)
                            viewModel.navigateTo("profil")
                        }
                    } else {
                        UserDetailScreen(
                            user = targetUser,
                            currentUser = currentUser,
                            citizens = citizens,
                            complaints = complaints,
                            letters = letters,
                            onBack = { viewModel.closeUserDetail() },
                            onStartChat = { targetUserName ->
                                viewModel.selectUser(null)
                                if (targetUserName.equals(currentUser.fullName, ignoreCase = true)) {
                                    viewModel.selectChatUser(null)
                                } else {
                                    viewModel.selectChatUser(targetUserName)
                                }
                                viewModel.navigateTo("pesan")
                            },
                            onChangeUserRole = { user, newRole -> viewModel.changeUserRole(user, newRole) },
                            onDeleteUser = { user ->
                                viewModel.deleteUser(user)
                                viewModel.closeUserDetail()
                            }
                        )
                    }
                }

                else -> HomeScreen(
                    currentUser = currentUser,
                    finances = finances,
                    newsList = newsList,
                    unreadComplaintsCount = unreadComplaintsCount,
                    onNavigate = { viewModel.navigateTo(it) },
                    onUserClick = { viewModel.openUserDetailByName(it) },
                    onOpenAppSettings = { viewModel.navigateTo("pengaturan_aplikasi") }
                )
            }
        }
    }
}

@Composable
fun Greeting(name: String, modifier: Modifier = Modifier) {
    Text(text = "Hello $name!", modifier = modifier)
}

@Preview(showBackground = true)
@Composable
fun GreetingPreview() {
    MyApplicationTheme { Greeting("Android") }
}
