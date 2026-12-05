package com.example.ui.screens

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
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.*
import com.example.ui.components.UserAvatar
import com.example.ui.theme.*
import java.text.NumberFormat
import java.util.Locale

@Composable
fun HomeScreen(
    currentUser: UserEntity,
    finances: List<FinanceEntity>,
    newsList: List<NewsEntity>,
    unreadComplaintsCount: Int = 0,
    onNavigate: (String) -> Unit,
    onUserClick: (String) -> Unit = {},
    onOpenAppSettings: () -> Unit = {}
) {
    val totalIncome = finances.filter { it.type == "PEMASUKAN" }.sumOf { it.amount }
    val totalExpense = finances.filter { it.type == "PENGELUARAN" }.sumOf { it.amount }
    val currentBalance = (totalIncome - totalExpense).coerceAtLeast(0L)

    val saldoFormatted = "Rp " + NumberFormat.getNumberInstance(Locale("id", "ID")).format(currentBalance)
    val latestNews = newsList.firstOrNull()?.title ?: "Belum ada pengumuman"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Slate50)
            .verticalScroll(rememberScrollState())
    ) {
        // Green Curved Header
        Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0xFF16A34A),
                                Color(0xFF10B981)
                            )
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 20.dp)
            ) {
                Column {
                    // Top Row: INFO POS pill & Role switch
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.White.copy(alpha = 0.2f))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(Color.White),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "D",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = Color(0xFF16A34A)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "DESA BANGUNREJO",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = Color.White
                            )
                        }

                        // Top-right action: Pengaturan Aplikasi (ONLY for Admin Utama) or Role Status Pill
                        val isPrimaryAdminUser = com.example.isPrimaryAdmin(currentUser)
                        if (isPrimaryAdminUser) {
                            IconButton(
                                onClick = onOpenAppSettings,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.22f))
                                    .testTag("btn_app_settings_home")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = "Pengaturan Aplikasi",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color.White,
                                modifier = Modifier.testTag("btn_switch_role")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (currentUser.role == "ADMIN") Icons.Default.AdminPanelSettings else Icons.Default.Person,
                                        contentDescription = null,
                                        tint = if (currentUser.role == "ADMIN") Color(0xFF15803D) else Color(0xFF6D28D9),
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (currentUser.role == "ADMIN") "Admin Desa" else "Warga Desa",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (currentUser.role == "ADMIN") Color(0xFF15803D) else Color(0xFF6D28D9)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    // User Profile Row
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clickable { onNavigate("profil") }
                    ) {
                        UserAvatar(
                            avatarUrl = currentUser.avatarUrl,
                            name = currentUser.fullName,
                            size = 60.dp,
                            border = BorderStroke(2.dp, Color.White),
                            backgroundColor = Color.White.copy(alpha = 0.3f),
                            textColor = Color.White,
                            textSize = 24.sp
                        )

                        Spacer(modifier = Modifier.width(16.dp))

                        Column {
                            Text(
                                text = "Halo, ${currentUser.fullName}",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onUserClick(currentUser.fullName) }
                                    .testTag("home_user_name")
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.VerifiedUser,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "AKUN TERVERIFIKASI",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White.copy(alpha = 0.9f)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    // Translucent Pills: Saldo Keuangan & Info Terbaru
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Saldo Keuangan
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.White.copy(alpha = 0.22f))
                                .clickable { onNavigate("keuangan") }
                                .padding(16.dp)
                                .testTag("card_saldo_home")
                        ) {
                            Column {
                                Text(
                                    text = "SALDO KEUANGAN",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White.copy(alpha = 0.85f)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = saldoFormatted,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }

                        // Info Terbaru
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.White.copy(alpha = 0.22f))
                                .clickable { onNavigate("pengumuman") }
                                .padding(16.dp)
                                .testTag("card_info_home")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "INFO TERBARU",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White.copy(alpha = 0.85f)
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = latestNews,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.Campaign,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
        }

        // Section: LAYANAN DIGITAL
        Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp)
            ) {
                Text(
                    text = "LAYANAN DIGITAL",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Slate500,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(16.dp))

                // 3x3 Grid of digital services matching screenshots
                val services = listOf(
                    ServiceItem("Daftar Warga", Icons.Default.Groups, ServiceWarga, "daftar_warga"),
                    ServiceItem("Pengaduan", Icons.Default.ChatBubble, ServicePengaduan, "pengaduan", badgeCount = unreadComplaintsCount),
                    ServiceItem("Pengumuman", Icons.Default.Campaign, ServicePengumuman, "pengumuman"),
                    ServiceItem("Surat", Icons.Default.Description, ServiceSurat, "surat"),
                    ServiceItem("Iuran", Icons.Default.CreditCard, ServiceIuran, "iuran"),
                    ServiceItem("Keuangan", Icons.Default.AccountBalanceWallet, ServiceKeuangan, "keuangan"),
                    ServiceItem("UMKM", Icons.Default.Storefront, ServiceUmkm, "umkm"),
                    ServiceItem("Bansos", Icons.Default.VolunteerActivism, ServiceBansos, "bansos"),
                    ServiceItem("Anak Yatim", Icons.Default.Favorite, ServiceAnakYatim, "anak_yatim"),
                    ServiceItem("Pengguna\nAplikasi", Icons.Default.PeopleOutline, ServicePengguna, "pengguna")
                )

                // Render in rows of 4 or 3
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    services.chunked(4).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            rowItems.forEach { item ->
                                ServiceGridButton(
                                    title = item.title,
                                    icon = item.icon,
                                    color = item.color,
                                    route = item.route,
                                    badgeCount = item.badgeCount,
                                    onClick = { onNavigate(item.route) }
                                )
                            }
                            // Fill empty slots if last row has less than 4 items
                            repeat(4 - rowItems.size) {
                                Spacer(modifier = Modifier.width(72.dp))
                            }
                        }
                    }
                }
        }

        Spacer(modifier = Modifier.height(80.dp))
    }
}

private data class ServiceItem(
    val title: String,
    val icon: ImageVector,
    val color: Color,
    val route: String,
    val badgeCount: Int = 0
)

@Composable
private fun ServiceGridButton(
    title: String,
    icon: ImageVector,
    color: Color,
    route: String,
    badgeCount: Int = 0,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(76.dp)
            .clickable(onClick = onClick)
            .testTag("service_item_${title.replace("\n", "_").lowercase()}")
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(color),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }
            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .offset(x = 4.dp, y = (-4).dp)
                        .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFEF4444))
                        .border(1.5.dp, Color.White, CircleShape)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                        .testTag("service_badge_$route"),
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
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = title,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = Slate800,
            lineHeight = 13.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            maxLines = 2
        )
    }
}
