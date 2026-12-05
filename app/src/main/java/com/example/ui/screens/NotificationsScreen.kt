package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.NotificationItemEntity
import com.example.data.remote.PagingUiState
import com.example.ui.components.DesaTopAppBar
import com.example.ui.components.PaginationFooter
import com.example.ui.theme.*
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NotificationsScreen(
    notifications: List<NotificationItemEntity>,
    onBack: () -> Unit = {},
    onMarkAllAsRead: () -> Unit,
    onClearAllNotifications: () -> Unit = {},
    onNotificationClick: (NotificationItemEntity) -> Unit,
    notificationsPaging: PagingUiState = PagingUiState(),
    onLoadMore: () -> Unit = {}
) {
    BackHandler(onBack = onBack)

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMillis = System.currentTimeMillis()
        }
    }

    Scaffold(
        topBar = {
            DesaTopAppBar(
                title = "Notifikasi",
                onBackClick = onBack,
                actions = {
                    if (notifications.isNotEmpty()) {
                        IconButton(
                            onClick = onMarkAllAsRead,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("btn_mark_all_read")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DoneAll,
                                contentDescription = "Tandai semua dibaca",
                                tint = VillageGreenDark
                            )
                        }
                    }
                }
            )
        },
        containerColor = Slate50
    ) { padding ->
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            if (notifications.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color.White,
                    shadowElevation = 1.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(Slate100),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.NotificationsNone,
                                contentDescription = null,
                                tint = Slate400,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Tidak ada pemberitahuan",
                            color = Slate800,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                       
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${notifications.size} Pemberitahuan",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Slate600
                    )

                    OutlinedButton(
                        onClick = { showClearConfirmDialog = true },
                        border = BorderStroke(1.dp, Color(0xFFFCA5A5)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color(0xFFFEF2F2),
                            contentColor = Color(0xFFDC2626)
                        ),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("btn_clear_notifications")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteSweep,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Bersihkan Pemberitahuan",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                notifications.forEach { item ->
                    key(item.id) {
                        val (circleBg, iconColor, icon) = when (item.type) {
                            "COMPLAINT" -> Triple(Color(0xFFDCFCE7), Color(0xFF16A34A), Icons.Default.ChatBubble)
                            "LETTER" -> Triple(Color(0xFFFEF3C7), Color(0xFFD97706), Icons.Default.Description)
                            "ANNOUNCEMENT" -> Triple(Color(0xFFE0F2FE), Color(0xFF0284C7), Icons.Default.Campaign)
                            "ROLE_CHANGE" -> Triple(Color(0xFFEDE9FE), Color(0xFF7C3AED), Icons.Default.AdminPanelSettings)
                            else -> Triple(Color(0xFFEDE9FE), Color(0xFF7C3AED), Icons.Default.Notifications)
                        }
                        val formattedTime = formatNotificationRelativeTime(
                            createdAtMillis = item.createdAtMillis,
                            fallback = item.timeAgo,
                            nowMillis = nowMillis
                        )

                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color.White,
                            shadowElevation = 1.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onNotificationClick(item) }
                                .testTag("notif_item_${item.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(circleBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = iconColor,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.width(14.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.message,
                                        fontSize = 14.sp,
                                        fontWeight = if (item.isRead) FontWeight.Normal else FontWeight.SemiBold,
                                        color = Slate900,
                                        lineHeight = 20.sp
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = formattedTime,
                                        fontSize = 12.sp,
                                        color = Slate400
                                    )
                                }

                                if (!item.isRead) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFFEF4444))
                                    )
                                }
                            }
                        }
                    }
                }
            }

            PaginationFooter(
                paging = notificationsPaging,
                onLoadMore = onLoadMore,
                label = "Muat Notifikasi Lebih Lama",
                loadingLabel = "Memuat notifikasi...",
                testTag = "btn_load_more_notifications"
            )

            Spacer(modifier = Modifier.height(72.dp))
        }
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            containerColor = Color.White,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Bersihkan Pemberitahuan?",
                    fontWeight = FontWeight.Bold,
                    color = Slate900
                )
            },
            /*text = {
                Text(
                    text = "Semua pemberitahuan saat ini akan dibersihkan dari halaman notifikasi Anda.",
                    fontSize = 14.sp,
                    color = Slate600
                )
            },*/
            confirmButton = {
                Button(
                    onClick = {
                        onClearAllNotifications()
                        showClearConfirmDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                    modifier = Modifier.testTag("btn_confirm_clear_notifications")
                ) {
                    Text("Bersihkan", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearConfirmDialog = false },
                    modifier = Modifier.testTag("btn_cancel_clear_notifications")
                ) {
                    Text("Batal")
                }
            }
        )
    }
}

fun formatNotificationRelativeTime(
    createdAtMillis: Long,
    fallback: String = "Baru saja",
    nowMillis: Long = System.currentTimeMillis()
): String {
    if (createdAtMillis <= 0L) return fallback.ifBlank { "Baru saja" }
    val diff = (nowMillis - createdAtMillis).coerceAtLeast(0L)
    val locale = Locale("id", "ID")
    val clockStr = SimpleDateFormat("HH.mm", locale).format(Date(createdAtMillis))
    val dateStr = SimpleDateFormat("d MMM yyyy", locale).format(Date(createdAtMillis))
    return when {
        diff < 60_000L -> "Baru saja • $clockStr"
        diff < 3_600_000L -> "${diff / 60_000L} menit lalu • $clockStr"
        diff < 86_400_000L -> "${diff / 3_600_000L} jam lalu • $clockStr"
        diff < 172_800_000L -> "Kemarin • $clockStr"
        diff < 7 * 86_400_000L -> "${diff / 86_400_000L} hari lalu • $clockStr"
        else -> "$dateStr • $clockStr"
    }
}
