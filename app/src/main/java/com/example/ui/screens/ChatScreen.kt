package com.example.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.MainViewModel
import com.example.data.model.ChatMessageEntity
import com.example.data.model.UserEntity
import com.example.ui.components.CloudImageAttachment
import com.example.ui.components.DesaSearchBar
import com.example.ui.components.DesaTopAppBar
import com.example.ui.components.PaginationFooter
import com.example.ui.components.PhotoSourceChooserDialog
import com.example.ui.components.UserAvatar
import com.example.ui.theme.*
import com.example.util.ImageStorageHelper
import com.example.util.OpenImageFileManagerContract
import kotlinx.coroutines.launch

data class ConversationItem(
    val userName: String,
    val partnerUid: String,
    val lastMessage: ChatMessageEntity,
    val unreadCount: Int
)

@Composable
fun ChatScreen(
    viewModel: MainViewModel,
    currentUser: UserEntity,
    onBack: () -> Unit = {},
    onNewMessageClick: () -> Unit = {},
    onUserClick: (String) -> Unit = {}
) {
    val allMessages: List<ChatMessageEntity> by viewModel.allMessages.collectAsStateWithLifecycle(emptyList())
    val chatPaging by viewModel.chatMessagesPaging.collectAsStateWithLifecycle()
    val selectedChatUser by viewModel.selectedChatUser.collectAsStateWithLifecycle(null)
    val users by viewModel.users.collectAsStateWithLifecycle(emptyList())

    var searchQuery by remember { mutableStateOf("") }

    val conversations: List<ConversationItem> = remember(allMessages, users) {
        allMessages.groupBy { msg ->
            msg.partnerUid.ifBlank { com.example.resolveCanonicalChatPartner(msg.conversationWith, users) }
        }
            .map { entry ->
                val msgs = entry.value.sortedWith(
                    compareBy<ChatMessageEntity> { it.createdAtMillis }.thenBy { it.id }
                )
                val lastMsg = msgs.last()
                val partnerUid = msgs.firstOrNull { it.partnerUid.isNotBlank() }?.partnerUid.orEmpty()
                val matchedUser = if (partnerUid.isNotBlank()) {
                    users.firstOrNull { it.uid == partnerUid }
                } else {
                    null
                }
                val resolvedName = matchedUser?.fullName?.takeIf { it.isNotBlank() }
                    ?: com.example.resolveCanonicalChatPartner(
                        lastMsg.conversationWith.ifBlank { lastMsg.senderName },
                        users
                    ).ifBlank { "Warga" }
                val unreadCount = msgs.count { !it.isFromMe && !it.isRead }
                ConversationItem(
                    userName = resolvedName,
                    partnerUid = partnerUid,
                    lastMessage = lastMsg,
                    unreadCount = unreadCount
                )
            }
            .sortedWith(
                compareByDescending<ConversationItem> { it.lastMessage.createdAtMillis }
                    .thenByDescending { it.lastMessage.id }
            )
    }

    if (selectedChatUser != null) {
        ChatConversationView(
            targetUser = selectedChatUser!!,
            viewModel = viewModel,
            currentUser = currentUser,
            users = users,
            onBack = { viewModel.selectChatUser(null) },
            onUserClick = onUserClick
        )
    } else {
        BackHandler(onBack = onBack)

        Scaffold(
            topBar = {
                DesaTopAppBar(
                    title = "Pesan",
                    onBackClick = onBack
                )
            },
            floatingActionButton = {
                FloatingActionButton(
                    onClick = onNewMessageClick,
                    shape = CircleShape,
                    containerColor = VillageGreen,
                    contentColor = Color.White,
                    modifier = Modifier.testTag("fab_new_message")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Pesan baru"
                    )
                }
            },
            containerColor = Slate50
        ) { padding ->
            val filtered = conversations.filter {
                it.userName.contains(searchQuery, ignoreCase = true) ||
                    it.lastMessage.message.contains(searchQuery, ignoreCase = true)
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                DesaSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholderText = "Cari percakapan...",
                    modifier = Modifier.padding(bottom = 4.dp)
                )

                if (filtered.isEmpty()) {
                    Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 56.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(VillageGreenSoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ChatBubbleOutline,
                                        contentDescription = null,
                                        tint = VillageGreen,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "Belum ada percakapan",
                                    color = Slate700,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Ketuk tombol + di pojok kanan bawah untuk memulai pesan baru.",
                                    color = Slate400,
                                    fontSize = 13.sp
                                )
                            }
                        }
                } else {
                    filtered.forEach { item ->
                        key(item.partnerUid.ifBlank { item.userName }) {
                            val userName = item.userName
                            val lastMsg = item.lastMessage
                            val hasUnread = item.unreadCount > 0
                            val matchedUser = (if (item.partnerUid.isNotBlank()) {
                                users.firstOrNull { it.uid == item.partnerUid }
                            } else {
                                null
                            }) ?: users.firstOrNull {
                                it.fullName.equals(userName, ignoreCase = true)
                            }

                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = if (hasUnread) Color(0xFFF0FDF4) else Color.White,
                                border = if (hasUnread) BorderStroke(1.dp, VillageGreen.copy(alpha = 0.4f)) else null,
                                shadowElevation = 1.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.selectChatUser(userName) }
                                    .testTag("chat_conversation_${userName.lowercase()}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    UserAvatar(
                                        avatarUrl = matchedUser?.avatarUrl,
                                        name = userName,
                                        size = 50.dp,
                                        textSize = 19.sp,
                                        border = BorderStroke(
                                            1.5.dp,
                                            if (matchedUser?.role.equals("ADMIN", ignoreCase = true)) {
                                                Color(0xFF7C3AED)
                                            } else {
                                                VillageGreen
                                            }
                                        ),
                                        onClick = { onUserClick(userName) }
                                    )

                                    Spacer(modifier = Modifier.width(14.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = userName,
                                                    fontSize = 16.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Slate900,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier
                                                        .testTag("chat_user_name_${userName.lowercase()}")
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = lastMsg.timestamp,
                                                fontSize = 12.sp,
                                                fontWeight = if (hasUnread) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (hasUnread) VillageGreenDark else Slate400
                                            )
                                        }

                                        Spacer(modifier = Modifier.height(4.dp))

                                        val previewText = when {
                                            lastMsg.imageUrl.isNotBlank() && lastMsg.message.isBlank() ->
                                                (if (lastMsg.isFromMe) "Anda: " else "") + "Mengirim gambar"
                                            lastMsg.imageUrl.isNotBlank() ->
                                                (if (lastMsg.isFromMe) "Anda: " else "") + "[Foto] ${lastMsg.message}"
                                            else ->
                                                (if (lastMsg.isFromMe) "Anda: " else "") + lastMsg.message
                                        }

                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                if (lastMsg.isFromMe) {
                                                    Icon(
                                                        imageVector = if (lastMsg.isRead) Icons.Default.DoneAll else Icons.Default.Done,
                                                        contentDescription = null,
                                                        tint = if (lastMsg.isRead) VillageGreen else Slate400,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                }
                                                if (lastMsg.imageUrl.isNotBlank()) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Image,
                                                        contentDescription = null,
                                                        tint = VillageGreenDark,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                }
                                                Text(
                                                    text = previewText,
                                                    fontSize = 13.sp,
                                                    fontWeight = if (hasUnread) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = if (hasUnread) Slate900 else Slate600,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (hasUnread) {
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Box(
                                                    modifier = Modifier
                                                        .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                                                        .clip(CircleShape)
                                                        .background(VillageGreen)
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                        .testTag("chat_unread_badge_${userName.lowercase()}"),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = if (item.unreadCount > 9) "9+" else item.unreadCount.toString(),
                                                        color = Color.White,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                PaginationFooter(
                    paging = chatPaging,
                    onLoadMore = { viewModel.loadMoreChatMessages() },
                    label = "Muat Percakapan Lebih Banyak",
                    loadingLabel = "Memuat percakapan...",
                    testTag = "btn_load_more_chats"
                )

                Spacer(modifier = Modifier.height(72.dp))
            }
        }
    }
}

@Composable
private fun ChatConversationView(
    targetUser: String,
    viewModel: MainViewModel,
    currentUser: UserEntity,
    users: List<UserEntity>,
    onBack: () -> Unit,
    onUserClick: (String) -> Unit = {}
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    val messages by viewModel.getMessagesWith(targetUser).collectAsStateWithLifecycle(emptyList())
    val chatPaging by viewModel.chatMessagesPaging.collectAsStateWithLifecycle()
    var inputMessage by remember { mutableStateOf("") }
    var pendingImageUri by remember { mutableStateOf<String?>(null) }
    var isProcessingImage by remember { mutableStateOf(false) }
    var isSendingMessage by remember { mutableStateOf(false) }
    var fullscreenImageUrl by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showPhotoSourceDialog by remember { mutableStateOf(false) }

    val matchedTargetUser = remember(users, targetUser) {
        users.firstOrNull {
            it.fullName.equals(targetUser, ignoreCase = true) ||
                (it.username.isNotBlank() && it.username.equals(targetUser, ignoreCase = true))
        }
    }
    val partnerUid = remember(matchedTargetUser, messages) {
        matchedTargetUser?.uid?.takeIf { it.isNotBlank() }
            ?: messages.firstOrNull { it.partnerUid.isNotBlank() }?.partnerUid.orEmpty()
    }
    val hasUnreadInConversation = remember(messages) {
        messages.any { !it.isFromMe && !it.isRead }
    }

    LaunchedEffect(targetUser, partnerUid, hasUnreadInConversation) {
        if (hasUnreadInConversation) {
            viewModel.markConversationAsRead(targetUser, partnerUid)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        uri?.let { picked ->
            isProcessingImage = true
            coroutineScope.launch {
                val savedPath = ImageStorageHelper.savePickedImageToInternalStorage(context, picked)
                pendingImageUri = savedPath
                isProcessingImage = false
            }
        }
    }

    var imageToExportUrl by remember { mutableStateOf<String?>(null) }

    val saveImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/jpeg")
    ) { uri: Uri? ->
        val sourceUrl = imageToExportUrl
        imageToExportUrl = null
        if (uri == null || sourceUrl.isNullOrBlank()) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val res = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    ImageStorageHelper.exportImageToStream(context, sourceUrl, out).getOrThrow()
                } ?: throw IllegalStateException("Tidak dapat menyimpan gambar.")
            }
            res.onSuccess {
                Toast.makeText(context, "Gambar berhasil disimpan.", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, err.message ?: "Gagal menyimpan gambar.", Toast.LENGTH_LONG).show()
            }
        }
    }

    val fileManagerPickerLauncher = rememberLauncherForActivityResult(
        contract = OpenImageFileManagerContract()
    ) { uri: Uri? ->
        uri?.let { picked ->
            isProcessingImage = true
            coroutineScope.launch {
                val savedPath = ImageStorageHelper.savePickedImageToInternalStorage(context, picked)
                pendingImageUri = savedPath
                isProcessingImage = false
            }
        }
    }

    var hasInitialScrolled by remember(targetUser) { mutableStateOf(false) }
    var lastTailKey by remember(targetUser) { mutableStateOf<String?>(null) }
    val currentTailKey = messages.lastOrNull()?.let { "${it.id}_${it.createdAtMillis}" }

    LaunchedEffect(currentTailKey) {
        if (messages.isNotEmpty() && currentTailKey != null) {
            if (!hasInitialScrolled || lastTailKey != currentTailKey) {
                scrollState.animateScrollTo(scrollState.maxValue)
                hasInitialScrolled = true
            }
            lastTailKey = currentTailKey
        }
    }

    Scaffold(
        topBar = {
            Surface(
                color = Color.White,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("btn_back_chat")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Kembali",
                            tint = Slate900
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onUserClick(targetUser) }
                            .padding(vertical = 2.dp)
                            .testTag("chat_header_user")
                    ) {
                        UserAvatar(
                            avatarUrl = matchedTargetUser?.avatarUrl,
                            name = targetUser,
                            size = 40.dp,
                            textSize = 15.sp,
                            border = BorderStroke(
                                1.5.dp,
                                if (matchedTargetUser?.role.equals("ADMIN", ignoreCase = true)) {
                                    Color(0xFF7C3AED)
                                } else {
                                    VillageGreen
                                }
                            )
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = targetUser,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = Slate900,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    matchedTargetUser?.role.equals("ADMIN", ignoreCase = true) -> "Administrator Desa"
                                    matchedTargetUser != null -> "Warga Desa"
                                    else -> "Percakapan Langsung"
                                },
                                fontSize = 12.sp,
                                color = VillageGreenDark
                            )
                        }
                    }
                    if (messages.isNotEmpty()) {
                        IconButton(
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("btn_delete_conversation")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "Hapus percakapan",
                                tint = Slate500
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            val canSend = (inputMessage.isNotBlank() || !pendingImageUri.isNullOrBlank()) &&
                !isProcessingImage &&
                !isSendingMessage
            Surface(
                color = Color.White,
                shadowElevation = 10.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Pending image preview
                    AnimatedVisibility(visible = !pendingImageUri.isNullOrBlank() || isProcessingImage) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Slate50,
                            border = BorderStroke(1.dp, Slate200),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isProcessingImage) {
                                    Box(
                                        modifier = Modifier
                                            .size(54.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Slate100),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(22.dp),
                                            strokeWidth = 2.dp,
                                            color = VillageGreen
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = "Memproses gambar...",
                                        fontSize = 12.sp,
                                        color = Slate600
                                    )
                                } else if (!pendingImageUri.isNullOrBlank()) {
                                    AsyncImage(
                                        model = pendingImageUri,
                                        contentDescription = "Pratinjau gambar chat",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Gambar siap dikirim",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Slate800
                                        )
                                        Text(
                                            text = "Tambahkan keterangan atau langsung kirim",
                                            fontSize = 11.sp,
                                            color = Slate500
                                        )
                                    }
                                    IconButton(
                                        onClick = { pendingImageUri = null },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("btn_remove_chat_image")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Cancel,
                                            contentDescription = "Hapus gambar",
                                            tint = Color(0xFFE11D48)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        IconButton(
                            onClick = { showPhotoSourceDialog = true },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(VillageGreenSoft)
                                .testTag("btn_attach_chat_image")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AddPhotoAlternate,
                                contentDescription = "Kirim gambar",
                                tint = VillageGreenDark
                            )
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        OutlinedTextField(
                            value = inputMessage,
                            onValueChange = { inputMessage = it },
                            placeholder = { Text("Ketik pesan...", fontSize = 14.sp, color = Slate400) },
                            maxLines = 4,
                            shape = RoundedCornerShape(22.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = VillageGreen,
                                unfocusedBorderColor = Slate200,
                                focusedContainerColor = Slate50,
                                unfocusedContainerColor = Slate50
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("input_chat_message")
                        )

                        Spacer(modifier = Modifier.width(8.dp))

                        IconButton(
                            onClick = {
                                val trimmed = inputMessage.trim()
                                val imageToSend = pendingImageUri.orEmpty()
                                if ((trimmed.isNotEmpty() || imageToSend.isNotEmpty()) && !isSendingMessage) {
                                    isSendingMessage = true
                                    viewModel.sendMessage(targetUser, trimmed, imageToSend) { result ->
                                        isSendingMessage = false
                                        if (result.isSuccess) {
                                            if (imageToSend.isNotEmpty()) {
                                                Toast.makeText(context, "Gambar berhasil dikirim ke cloud.", Toast.LENGTH_SHORT).show()
                                            }
                                            inputMessage = ""
                                            pendingImageUri = null
                                        }
                                    }
                                }
                            },
                            enabled = canSend,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(if (canSend) VillageGreen else Slate200)
                                .testTag("btn_send_chat")
                        ) {
                            if (isSendingMessage) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = VillageGreenDark
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Kirim pesan",
                                    tint = if (canSend) Color.White else Slate400
                                )
                            }
                        }
                    }
                }
            }
        },
        containerColor = Slate50
    ) { padding ->
        if (messages.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                UserAvatar(
                    avatarUrl = matchedTargetUser?.avatarUrl,
                        name = targetUser,
                        size = 68.dp,
                        textSize = 26.sp,
                        border = BorderStroke(2.dp, VillageGreen),
                        onClick = { onUserClick(targetUser) }
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Mulai percakapan dengan $targetUser",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Slate800,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onUserClick(targetUser) }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("chat_empty_user_name")
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Kirim pesan teks atau gambar langsung di sini.",
                        fontSize = 13.sp,
                        color = Slate500
                    )
                    if (chatPaging.hasMore || chatPaging.isLoadingMore) {
                        Spacer(modifier = Modifier.height(16.dp))
                        PaginationFooter(
                            paging = chatPaging,
                            onLoadMore = { viewModel.loadMoreConversationMessages(targetUser) },
                            label = "Cari Riwayat Pesan Lebih Lama",
                            loadingLabel = "Memuat pesan lama...",
                            testTag = "btn_load_more_messages_empty"
                        )
                    }
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                PaginationFooter(
                    paging = chatPaging,
                    onLoadMore = { viewModel.loadMoreConversationMessages(targetUser) },
                    label = "Muat Pesan Lebih Lama",
                    loadingLabel = "Memuat pesan lama...",
                    testTag = "btn_load_more_messages"
                )
                messages.forEach { msg ->
                    key(msg.id) {
                        val isMe = msg.isFromMe
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = if (isMe) Alignment.CenterEnd else Alignment.CenterStart
                    ) {
                        Column(
                            horizontalAlignment = if (isMe) Alignment.End else Alignment.Start,
                            modifier = Modifier.widthIn(max = 285.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(
                                    topStart = 18.dp,
                                    topEnd = 18.dp,
                                    bottomStart = if (isMe) 18.dp else 4.dp,
                                    bottomEnd = if (isMe) 4.dp else 18.dp
                                ),
                                color = if (isMe) VillageGreen else Color.White,
                                shadowElevation = 1.dp
                            ) {
                                Column(
                                    modifier = Modifier.padding(
                                        horizontal = if (msg.imageUrl.isNotBlank()) 8.dp else 14.dp,
                                        vertical = if (msg.imageUrl.isNotBlank()) 8.dp else 10.dp
                                    )
                                ) {
                                    if (msg.imageUrl.isNotBlank()) {
                                        Box(
                                            modifier = Modifier
                                                .widthIn(min = 210.dp)
                                                .fillMaxWidth()
                                                .height(190.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .border(
                                                    1.dp,
                                                    if (isMe) Color.White.copy(alpha = 0.25f) else Slate200,
                                                    RoundedCornerShape(12.dp)
                                                )
                                                .clickable { fullscreenImageUrl = msg.imageUrl }
                                                .testTag("chat_image_${msg.id}")
                                        ) {
                                            CloudImageAttachment(
                                                model = msg.imageUrl,
                                                contentDescription = "Lampiran gambar pesan",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = Color.Black.copy(alpha = 0.5f),
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.ZoomIn,
                                                    contentDescription = "Perbesar gambar",
                                                    tint = Color.White,
                                                    modifier = Modifier
                                                        .padding(4.dp)
                                                        .size(14.dp)
                                                )
                                            }
                                        }
                                    }

                                    if (msg.message.isNotBlank()) {
                                        Text(
                                            text = msg.message,
                                            fontSize = 14.sp,
                                            color = if (isMe) Color.White else Slate900,
                                            modifier = Modifier.padding(
                                                horizontal = if (msg.imageUrl.isNotBlank()) 6.dp else 0.dp,
                                                vertical = if (msg.imageUrl.isNotBlank()) 6.dp else 0.dp
                                            )
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    text = msg.timestamp,
                                    fontSize = 10.sp,
                                    color = Slate400
                                )
                                if (isMe) {
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = if (msg.isRead) Icons.Default.DoneAll else Icons.Default.Done,
                                        contentDescription = if (msg.isRead) "Sudah dibaca" else "Terkirim",
                                        tint = if (msg.isRead) VillageGreen else Slate400,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    // Delete Conversation Confirmation Dialog
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Hapus Percakapan?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "Seluruh riwayat pesan dengan $targetUser akan dihapus.",
                    fontSize = 13.sp,
                    color = Slate600
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        viewModel.deleteConversation(targetUser, partnerUid)
                        onBack()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE11D48))
                ) {
                    Text("Hapus")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Batal")
                }
            }
        )
    }

    // Full-screen Chat Image Viewer
    fullscreenImageUrl?.let { imgUrl ->
        Dialog(
            onDismissRequest = { fullscreenImageUrl = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.95f))
                    .clickable { fullscreenImageUrl = null }
            ) {
                CloudImageAttachment(
                    model = imgUrl,
                    contentDescription = "Pratinjau gambar penuh",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(16.dp)
                ) {
                    IconButton(
                        onClick = {
                            imageToExportUrl = imgUrl
                            saveImageLauncher.launch("gambar_chat_${System.currentTimeMillis()}.jpg")
                        },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f))
                            .minimumInteractiveComponentSize()
                            .testTag("btn_save_chat_image")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Simpan gambar",
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = { fullscreenImageUrl = null },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f))
                            .minimumInteractiveComponentSize()
                            .testTag("btn_close_chat_image")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Tutup gambar",
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }

    if (showPhotoSourceDialog) {
        PhotoSourceChooserDialog(
            onDismiss = { showPhotoSourceDialog = false },
            onPickFromFileManager = {
                try {
                    fileManagerPickerLauncher.launch(Unit)
                } catch (_: Exception) {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }
            },
            onPickFromGallery = {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
        )
    }
}
