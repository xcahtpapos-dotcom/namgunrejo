package com.example.ui.screens

import android.widget.Toast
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.ui.components.DesaTopAppBar
import com.example.ui.theme.*

@Composable
fun AppSettingsScreen(
    cloudinaryConfig: Pair<String, String>,
    onBack: () -> Unit,
    onNavigate: (String) -> Unit,
    onSaveCloudinaryConfig: (
        cloudName: String,
        uploadPreset: String,
        onComplete: (Result<Unit>) -> Unit
    ) -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    var cloudName by remember(cloudinaryConfig.first) { mutableStateOf(cloudinaryConfig.first) }
    var uploadPreset by remember(cloudinaryConfig.second) { mutableStateOf(cloudinaryConfig.second) }
    var isSaving by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val isMediaConfigured = cloudinaryConfig.first.isNotBlank() && cloudinaryConfig.second.isNotBlank()

    Scaffold(
        topBar = {
            DesaTopAppBar(
                title = "Pengaturan Aplikasi",
                onBackClick = onBack
            )
        },
        containerColor = Slate50
    ) { padding ->
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // Admin Utama Banner
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFFF0FDF4),
                border = BorderStroke(1.dp, Color(0xFFBBF7D0)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(VillageGreen.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.AdminPanelSettings,
                            contentDescription = null,
                            tint = VillageGreenDark,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Khusus Admin Utama",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Slate900
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Menu ini hanya tampil pada halaman Admin Utama untuk mengelola konfigurasi global aplikasi Desa Bangunrejo.",
                            fontSize = 12.sp,
                            color = Slate600,
                            lineHeight = 17.sp
                        )
                    }
                }
            }

            // Cloudinary Cloud Media Settings Card
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color.White,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CloudUpload,
                                contentDescription = null,
                                tint = VillageGreen,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "PENGATURAN CLOUD",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Slate500,
                                letterSpacing = 0.8.sp
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isMediaConfigured) Color(0xFFE8F7F0) else Color(0xFFFFF1F2)
                        ) {
                            Text(
                                text = if (isMediaConfigured) "Aktif" else "Belum Diatur",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isMediaConfigured) Color(0xFF047857) else Color(0xFFBE123C),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Text(
                        text = "Masukkan Cloud Name dan Upload Preset (Mode: Unsigned) dari Dashboard Cloudinary. Setelah disimpan, pengaturan langsung tersinkronisasi ke seluruh perangkat Admin & Warga.",
                        fontSize = 12.sp,
                        color = Slate600,
                        lineHeight = 18.sp
                    )

                    validationError?.let { err ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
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
                        shape = RoundedCornerShape(14.dp),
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
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_cloudinary_upload_preset")
                    )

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
                                    isSaving = true
                                    onSaveCloudinaryConfig(cleanCloud, cleanPreset) { res ->
                                        isSaving = false
                                        res.onSuccess {
                                            Toast.makeText(
                                                context,
                                                "Pengaturan Cloud berhasil disimpan dan disinkronkan.",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }.onFailure { err ->
                                            validationError = err.message ?: "Gagal menyimpan pengaturan cloud."
                                        }
                                    }
                                }
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = VillageGreen),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("btn_save_cloudinary_config")
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = Color.White,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Menyimpan...")
                        } else {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Simpan Pengaturan Cloud",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }

            // System & Quick Admin Controls Card
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color.White,
                shadowElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "INFORMASI & KONTROL APLIKASI",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Slate500,
                        letterSpacing = 0.8.sp
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Sync,
                            contentDescription = null,
                            tint = VillageGreen,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Penyimpanan Media Foto",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Slate800
                            )
                            Text(
                                text = if (isMediaConfigured) {
                                    "Cloudinary Aktif (${cloudinaryConfig.first}) + Cadangan Cloud Firebase"
                                } else {
                                    "Cadangan Cloud Firebase Aktif (Cloudinary belum diatur)"
                                },
                                fontSize = 12.sp,
                                color = Slate500
                            )
                        }
                    }

                    HorizontalDivider(color = Slate100)

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onNavigate("pengguna") }
                            .padding(vertical = 4.dp)
                            .testTag("btn_settings_manage_users")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PeopleOutline,
                            contentDescription = null,
                            tint = ServicePengguna,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Kelola Pengguna & Hak Akses",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Slate800
                            )
                            Text(
                                text = "Atur peran Admin Desa atau Warga",
                                fontSize = 12.sp,
                                color = Slate500
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = Slate400
                        )
                    }

                    HorizontalDivider(color = Slate100)

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = Slate500,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Versi Aplikasi",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Slate800
                            )
                            Text(
                                text = "Desa Bangunrejo v${BuildConfig.VERSION_NAME}",
                                fontSize = 12.sp,
                                color = Slate500
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
