package com.example.ui.components

import android.net.Uri
import android.util.Log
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
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.data.remote.PagingUiState
import com.example.ui.theme.*
import java.io.File

@Composable
fun UserAvatar(
    avatarUrl: String?,
    name: String,
    size: Dp = 40.dp,
    modifier: Modifier = Modifier,
    border: BorderStroke? = null,
    backgroundColor: Color = VillageGreenLight,
    textColor: Color = VillageGreenDeep,
    textSize: TextUnit = 16.sp,
    showUploadBadge: Boolean = false,
    onUploadClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    Box(
        modifier = modifier
            .size(size)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = backgroundColor,
            border = border,
            modifier = Modifier.fillMaxSize()
        ) {
            val normalizedAvatar = normalizeCloudImageUrl(avatarUrl.orEmpty())
            val initialFallback: @Composable () -> Unit = {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = name.trim().take(1).uppercase().ifBlank { "U" },
                        fontSize = textSize,
                        fontWeight = FontWeight.Bold,
                        color = textColor
                    )
                }
            }
            if (normalizedAvatar.isNotBlank()) {
                SubcomposeAsyncImage(
                    model = normalizedAvatar,
                    contentDescription = "Foto profil $name",
                    contentScale = ContentScale.Crop,
                    loading = { initialFallback() },
                    error = { initialFallback() },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                initialFallback()
            }
        }

        if (showUploadBadge) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size((size.value * 0.36f).coerceIn(24f, 36f).dp)
                    .clip(CircleShape)
                    .background(VillageGreen)
                    .border(2.dp, Color.White, CircleShape)
                    .clickable { onUploadClick?.invoke() }
                    .testTag("btn_avatar_upload_badge"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.CameraAlt,
                    contentDescription = "Unggah Foto",
                    tint = Color.White,
                    modifier = Modifier.size((size.value * 0.2f).coerceIn(14f, 20f).dp)
                )
            }
        }
    }
}

@Composable
fun DesaTopAppBar(
    title: String,
    onBackClick: (() -> Unit)? = null,
    userAvatarUrl: String? = null,
    userName: String? = null,
    onAvatarClick: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Surface(
        color = Color.White,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBackClick != null) {
                IconButton(
                    onClick = onBackClick,
                    modifier = Modifier.testTag("btn_back")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Kembali",
                        tint = Slate900
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
            } else {
                Spacer(modifier = Modifier.width(4.dp))
            }

            Text(
                text = title,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Slate900,
                modifier = Modifier.weight(1f)
            )

            actions()
        }
    }
}

@Composable
fun DesaSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholderText: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color.White,
        shadowElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, Slate200, RoundedCornerShape(24.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = "Cari",
                tint = Slate400,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            androidx.compose.foundation.text.BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("search_input"),
                decorationBox = { innerTextField ->
                    if (query.isEmpty()) {
                        Text(
                            text = placeholderText,
                            fontSize = 15.sp,
                            color = Slate400
                        )
                    }
                    innerTextField()
                }
            )
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(20.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Hapus",
                        tint = Slate400,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun RoleBadge(
    role: String,
    isPrimaryAdmin: Boolean = false,
    modifier: Modifier = Modifier
) {
    val isAdmin = role.equals("ADMIN", ignoreCase = true)
    val bgColor = when {
        isPrimaryAdmin -> Color(0xFFEDE9FE)
        isAdmin -> Color(0xFFDCFCE7)
        else -> Color(0xFFF1F5F9)
    }
    val textColor = when {
        isPrimaryAdmin -> Color(0xFF5B21B6)
        isAdmin -> Color(0xFF15803D)
        else -> Slate700
    }
    val borderColor = if (isPrimaryAdmin) Color(0xFFC4B5FD) else Color.Transparent

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .then(
                if (isPrimaryAdmin) Modifier.border(1.dp, borderColor, RoundedCornerShape(12.dp))
                else Modifier
            )
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        if (isPrimaryAdmin) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = textColor,
                modifier = Modifier.size(12.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        Text(
            text = if (isPrimaryAdmin) "ADMIN UTAMA" else role.uppercase(),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = textColor
        )
    }
}

@Composable
fun StatusBadge(
    status: String,
    modifier: Modifier = Modifier
) {
    val (bgColor, textColor, icon) = when (status.uppercase()) {
        "DIPROSES" -> Triple(StatusDiprosesBg, StatusDiprosesText, Icons.Default.AccessTime)
        "SELESAI", "LUNAS", "SETUJU" -> Triple(StatusSelesaiBg, StatusSelesaiText, Icons.Default.CheckCircle)
        "MENUNGGU", "PENDING" -> Triple(StatusPendingBg, StatusPendingText, Icons.Default.ErrorOutline)
        "DITOLAK" -> Triple(Color(0xFFFFE4E6), Color(0xFFE11D48), Icons.Default.Cancel)
        else -> Triple(Slate100, Slate700, Icons.Default.Info)
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = textColor,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = status.uppercase(),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = textColor
        )
    }
}

@Composable
fun DesaBottomBar(
    currentScreen: String,
    unreadNotifCount: Int,
    unreadChatCount: Int = 0,
    userAvatarUrl: String? = null,
    onNavigate: (String) -> Unit
) {
    Surface(
        color = Color.White,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomNavItem(
                title = "Beranda",
                icon = Icons.Outlined.Home,
                selectedIcon = Icons.Filled.Home,
                isSelected = currentScreen == "beranda",
                onClick = { onNavigate("beranda") },
                testTag = "nav_beranda"
            )
            BottomNavItem(
                title = "Pesan",
                icon = Icons.Outlined.ChatBubbleOutline,
                selectedIcon = Icons.Filled.ChatBubble,
                isSelected = currentScreen == "pesan" || currentScreen == "pesan_baru",
                badgeCount = unreadChatCount,
                onClick = { onNavigate("pesan") },
                testTag = "nav_pesan"
            )
            BottomNavItem(
                title = "Notifikasi",
                icon = Icons.Outlined.Notifications,
                selectedIcon = Icons.Filled.Notifications,
                isSelected = currentScreen == "notifikasi",
                badgeCount = unreadNotifCount,
                onClick = { onNavigate("notifikasi") },
                testTag = "nav_notifikasi"
            )
            BottomNavItem(
                title = "Profil",
                icon = Icons.Outlined.Person,
                selectedIcon = Icons.Filled.Person,
                isSelected = currentScreen == "profil",
                avatarUrl = userAvatarUrl,
                onClick = { onNavigate("profil") },
                testTag = "nav_profil"
            )
        }
    }
}

@Composable
private fun BottomNavItem(
    title: String,
    icon: ImageVector,
    selectedIcon: ImageVector,
    isSelected: Boolean,
    avatarUrl: String? = null,
    badgeCount: Int = 0,
    onClick: () -> Unit,
    testTag: String
) {
    val activeColor = VillageGreen
    val inactiveColor = Slate400

    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) VillageGreenLight.copy(alpha = 0.5f) else Color.Transparent),
                contentAlignment = Alignment.Center
            ) {
                val normalizedNavAvatar = normalizeCloudImageUrl(avatarUrl.orEmpty())
                val navIconFallback: @Composable () -> Unit = {
                    Icon(
                        imageVector = if (isSelected) selectedIcon else icon,
                        contentDescription = title,
                        tint = if (isSelected) activeColor else inactiveColor,
                        modifier = Modifier.size(24.dp)
                    )
                }
                if (normalizedNavAvatar.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) activeColor else Slate300,
                                shape = CircleShape
                            )
                    ) {
                        SubcomposeAsyncImage(
                            model = normalizedNavAvatar,
                            contentDescription = title,
                            contentScale = ContentScale.Crop,
                            loading = { navIconFallback() },
                            error = { navIconFallback() },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else {
                    navIconFallback()
                }
            }

            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .offset(x = 2.dp, y = (-2).dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFEF4444)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (badgeCount > 9) "9+" else badgeCount.toString(),
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = if (isSelected) activeColor else inactiveColor
        )
    }
}

@Composable
fun ProfileDetailRow(
    icon: ImageVector,
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(VillageGreenSoft),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = VillageGreenDark,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                fontSize = 11.sp,
                color = Slate400
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Slate900
            )
        }
    }
}

@Composable
fun ActivityStatBox(
    label: String,
    value: String,
    icon: ImageVector,
    tint: Color,
    bgColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = value,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Slate900
            )
            Text(
                text = label,
                fontSize = 11.sp,
                color = Slate600,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
fun PhotoSourceChooserDialog(
    onDismiss: () -> Unit,
    onPickFromFileManager: () -> Unit,
    onPickFromGallery: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.AddPhotoAlternate,
                    contentDescription = null,
                    tint = VillageGreen
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Pilih Sumber Foto", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Pilih cara mengambil foto dari perangkat Anda:",
                    fontSize = 13.sp,
                    color = Slate600
                )

                Button(
                    onClick = {
                        onDismiss()
                        onPickFromFileManager()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VillageGreen),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("btn_source_file_manager")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("File Manager / Folder", fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onPickFromGallery()
                    },
                    border = BorderStroke(1.dp, VillageGreen),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VillageGreenDark),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("btn_source_gallery")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PhotoLibrary,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Galeri Foto", fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal")
            }
        }
    )
}

private fun normalizeCloudImageUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    return if (trimmed.startsWith("http://res.cloudinary.com/", ignoreCase = true)) {
        "https://" + trimmed.substringAfter("://")
    } else {
        trimmed
    }
}

@Composable
fun CloudImageAttachment(
    model: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    val context = LocalContext.current
    val normalizedModel = remember(model) { normalizeCloudImageUrl(model) }
    var retryTick by remember(normalizedModel) { mutableIntStateOf(0) }

    val parsedUri = remember(normalizedModel) {
        runCatching { Uri.parse(normalizedModel) }.getOrNull()
    }
    val scheme = parsedUri?.scheme?.lowercase().orEmpty()
    val isMissingLocalFile = remember(normalizedModel, scheme) {
        if (scheme == "file") {
            val path = parsedUri?.path.orEmpty()
            path.isBlank() || !File(path).exists()
        } else {
            false
        }
    }

    if (normalizedModel.isBlank() || isMissingLocalFile) {
        Box(
            modifier = modifier.background(Slate100),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.BrokenImage,
                    contentDescription = null,
                    tint = Slate400,
                    modifier = Modifier.size(26.dp)
                )
                Text(
                    text = if (isMissingLocalFile) {
                        "Lampiran lama (sebelum cloud) tidak tersedia"
                    } else {
                        "Gambar tidak tersedia"
                    },
                    fontSize = 11.sp,
                    color = Slate500,
                    textAlign = TextAlign.Center
                )
            }
        }
        return
    }

    val imageRequest = remember(context, normalizedModel, retryTick) {
        ImageRequest.Builder(context)
            .data(normalizedModel)
            .crossfade(true)
            .setParameter("retry_tick", retryTick, memoryCacheKey = null)
            .build()
    }

    SubcomposeAsyncImage(
        model = imageRequest,
        contentDescription = contentDescription,
        contentScale = contentScale,
        loading = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Slate100),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = VillageGreen
                )
            }
        },
        error = { state ->
            val errDetail = state.result.throwable.localizedMessage?.take(90).orEmpty()
            LaunchedEffect(normalizedModel, retryTick) {
                Log.w(
                    "CloudImageAttachment",
                    "Gagal memuat gambar [$normalizedModel]",
                    state.result.throwable
                )
            }
            val canRetry = scheme == "https" || scheme == "http" || scheme == "desa-media"
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Slate100)
                    .then(
                        if (canRetry) Modifier.clickable { retryTick++ } else Modifier
                    ),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.BrokenImage,
                        contentDescription = null,
                        tint = Slate400,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = if (scheme == "content") {
                            "Foto lokal lama tidak dapat diakses"
                        } else {
                            "Gambar tidak dapat dimuat"
                        },
                        fontSize = 11.sp,
                        color = Slate500,
                        textAlign = TextAlign.Center
                    )
                    if (canRetry) {
                        Text(
                            text = "Ketuk untuk muat ulang",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = VillageGreenDark
                        )
                        if (errDetail.isNotBlank()) {
                            Text(
                                text = errDetail,
                                fontSize = 9.sp,
                                color = Slate400,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        },
        modifier = modifier
    )
}

@Composable
fun CloudinarySettingsDialog(
    initialCloudName: String,
    initialUploadPreset: String,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (cloudName: String, uploadPreset: String) -> Unit
) {
    var cloudName by remember(initialCloudName) { mutableStateOf(initialCloudName) }
    var uploadPreset by remember(initialUploadPreset) { mutableStateOf(initialUploadPreset) }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.CloudUpload,
                    contentDescription = null,
                    tint = VillageGreen
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Pengaturan Media Cloud",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFFF0FDF4),
                    border = BorderStroke(1.dp, Color(0xFFBBF7D0)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Masukkan Cloud Name dan Upload Preset (Mode: Unsigned) dari Dashboard Cloudinary Anda. Setelah disimpan, pengaturan otomatis aktif untuk seluruh perangkat Admin & Warga.",
                        fontSize = 12.sp,
                        color = Slate700,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                validationError?.let { err ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFFFF1F2),
                        border = BorderStroke(1.dp, Color(0xFFFECDD3)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = err,
                            fontSize = 12.sp,
                            color = Color(0xFFBE123C),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                OutlinedTextField(
                    value = cloudName,
                    onValueChange = {
                        cloudName = it.trim()
                        validationError = null
                    },
                    label = { Text("Cloudinary Cloud Name") },
                    placeholder = { Text("Contoh: nama_cloud_anda") },
                    singleLine = true,
                    enabled = !isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_cloudinary_cloud_name")
                )

                OutlinedTextField(
                    value = uploadPreset,
                    onValueChange = {
                        uploadPreset = it.trim()
                        validationError = null
                    },
                    label = { Text("Upload Preset (Unsigned)") },
                    placeholder = { Text("Contoh: nama_preset_unsigned") },
                    singleLine = true,
                    enabled = !isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_cloudinary_upload_preset")
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !isSaving,
                onClick = {
                    val cleanCloud = cloudName.trim()
                    val cleanPreset = uploadPreset.trim()
                    when {
                        cleanCloud.isEmpty() || cleanPreset.isEmpty() -> {
                            validationError = "Cloud Name dan Upload Preset tidak boleh kosong."
                        }
                        cleanCloud.contains(" ") || cleanPreset.contains(" ") -> {
                            validationError = "Cloud Name dan Upload Preset tidak boleh mengandung spasi."
                        }
                        else -> {
                            validationError = null
                            onSave(cleanCloud, cleanPreset)
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = VillageGreen),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("btn_save_cloudinary_config")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Simpan & Aktifkan")
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isSaving,
                onClick = onDismiss,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Text("Batal")
            }
        }
    )
}

@Composable
fun PaginationFooter(
    paging: PagingUiState,
    onLoadMore: () -> Unit,
    label: String = "Muat Lebih Banyak",
    loadingLabel: String = "Memuat data...",
    testTag: String = "btn_load_more",
    modifier: Modifier = Modifier
) {
    if (!paging.hasMore && !paging.isLoadingMore) return

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        OutlinedButton(
            onClick = onLoadMore,
            enabled = !paging.isLoadingMore && paging.hasMore,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, VillageGreen.copy(alpha = 0.45f)),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = VillageGreenSoft.copy(alpha = 0.65f),
                contentColor = VillageGreenDeep
            ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .testTag(testTag)
        ) {
            if (paging.isLoadingMore) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = VillageGreenDark
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = loadingLabel,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            } else {
                Icon(
                    imageVector = Icons.Default.ExpandMore,
                    contentDescription = label,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = label,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}


