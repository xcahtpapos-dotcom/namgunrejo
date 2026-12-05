package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.LetterEntity
import com.example.data.model.UserEntity
import com.example.data.remote.PagingUiState
import com.example.ui.components.DesaTopAppBar
import com.example.ui.components.PaginationFooter
import com.example.ui.components.StatusBadge
import com.example.ui.theme.*
import com.example.util.LetterPdfGenerator
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LettersScreen(
    currentUser: UserEntity,
    letters: List<LetterEntity>,
    users: List<UserEntity> = emptyList(),
    onBack: () -> Unit,
    onSubmitLetter: (
        type: String,
        purpose: String,
        name: String,
        nik: String,
        birthInfo: String,
        gender: String,
        religion: String,
        occupation: String,
        address: String
    ) -> Unit,
    onUpdateLetterStatus: (letter: LetterEntity, newStatus: String, notes: String) -> Unit,
    onDeleteLetter: (Long) -> Unit,
    onUserClick: (String) -> Unit = {},
    lettersPaging: PagingUiState = PagingUiState(),
    onLoadMore: () -> Unit = {}
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val letterTypes = listOf(
        "Surat Pengantar KTP",
        "Surat Keterangan Usaha (SKU)",
        "Surat Keterangan Domisili",
        "Surat Keterangan Tidak Mampu (SKTM)",
        "Surat Pengantar SKCK",
        "Surat Keterangan Kematian",
        "Surat Keterangan Kelahiran",
        "Surat Keterangan Pindah"
    )
    val religions = listOf("Islam", "Kristen", "Katolik", "Hindu", "Buddha", "Konghucu")

    var showCreateDialog by remember { mutableStateOf(false) }

    var selectedLetterForPreview by remember { mutableStateOf<LetterEntity?>(null) }
    var letterToProcess by remember { mutableStateOf<LetterEntity?>(null) }
    var letterToDelete by remember { mutableStateOf<LetterEntity?>(null) }
    var letterPendingDownload by remember { mutableStateOf<LetterEntity?>(null) }
    var isDownloadingPdf by remember { mutableStateOf(false) }

    val createPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val targetLetter = letterPendingDownload
        letterPendingDownload = null
        if (uri == null || targetLetter == null) return@rememberLauncherForActivityResult

        isDownloadingPdf = true
        scope.launch {
            val result = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    LetterPdfGenerator.writeLetterPdf(targetLetter, out).getOrThrow()
                } ?: throw IllegalStateException("Tidak dapat menyimpan file PDF.")
            }
            isDownloadingPdf = false
            result.onSuccess {
                Toast.makeText(
                    context,
                    "Dokumen surat berhasil didownload.",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    err.message ?: "Gagal mendownload dokumen surat.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val startDownloadPdf: (LetterEntity) -> Unit = { doc ->
        if (!isDownloadingPdf) {
            letterPendingDownload = doc
            createPdfLauncher.launch(LetterPdfGenerator.suggestedFileName(doc))
        }
    }

    Scaffold(
        topBar = {
            DesaTopAppBar(
                title = "Surat Pengantar",
                onBackClick = onBack,
                userAvatarUrl = currentUser.avatarUrl,
                userName = currentUser.fullName
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showCreateDialog = true },
                containerColor = VillageGreen,
                contentColor = Color.White,
                icon = { Icon(Icons.Default.Add, contentDescription = "Buat Pengajuan") },
                text = { Text("Buat Pengajuan", fontWeight = FontWeight.Bold) },
                modifier = Modifier.testTag("fab_buat_pengajuan_surat")
            )
        },
        containerColor = Slate50
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            // RIWAYAT PENGAJUAN SURAT
            Text(
                text = "RIWAYAT PENGAJUAN SURAT",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Slate500,
                letterSpacing = 1.sp
            )

            if (letters.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color.White,
                    shadowElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(VillageGreenSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Description,
                                contentDescription = null,
                                tint = VillageGreenDark,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Belum ada riwayat pengajuan surat",
                            color = Slate800,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Tekan tombol Buat Pengajuan untuk mengajukan surat baru.",
                            color = Slate500,
                            fontSize = 13.sp
                        )
                    }
                }
            } else {
                letters.forEach { letter ->
                    key(letter.id) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color.White,
                            shadowElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(18.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    StatusBadge(status = letter.status)
                                    Text(letter.requestDate, fontSize = 12.sp, color = Slate400)
                                }

                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = letter.letterType,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Slate900
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Keperluan: ${letter.purpose}",
                                    fontSize = 13.sp,
                                    color = Slate600
                                )
                                val submitterUserName = remember(letter.ownerUid, letter.submitterName, users, currentUser) {
                                    users.firstOrNull { it.uid.isNotBlank() && it.uid == letter.ownerUid }?.fullName
                                        ?.takeIf { it.isNotBlank() }
                                        ?: if (letter.ownerUid.isNotBlank() && letter.ownerUid == currentUser.uid) {
                                            currentUser.fullName
                                        } else {
                                            letter.submitterName
                                        }
                                }
                                if (submitterUserName.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onUserClick(submitterUserName) }
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                            .testTag("letter_citizen_${letter.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Person,
                                            contentDescription = null,
                                            tint = VillageGreenDark,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "Pemohon: $submitterUserName",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = VillageGreenDark
                                        )
                                    }
                                }

                                if (letter.letterNumber.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "No: ${letter.letterNumber}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = VillageGreenDark
                                    )
                                }

                                Spacer(modifier = Modifier.height(14.dp))

                                val isAdmin = currentUser.role.equals("ADMIN", ignoreCase = true)
                                val isOwner = if (letter.ownerUid.isNotBlank() && currentUser.uid.isNotBlank()) {
                                    letter.ownerUid == currentUser.uid
                                } else {
                                    letter.citizenName.equals(currentUser.fullName, ignoreCase = true)
                                }
                                val canDelete = isAdmin || isOwner

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (canDelete) {
                                        OutlinedButton(
                                            onClick = { letterToDelete = letter },
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, Color(0xFFFCA5A5)),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                containerColor = Color(0xFFFEF2F2),
                                                contentColor = Color(0xFFDC2626)
                                            ),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("btn_delete_letter_${letter.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = "Hapus surat",
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Hapus", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    } else {
                                        Spacer(modifier = Modifier.width(1.dp))
                                    }

                                    // If ready / approved -> replace Verifikasi with Download + Lihat Dokumen
                                    if (letter.status.equals("SELESAI", ignoreCase = true)) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            FilledTonalIconButton(
                                                onClick = { startDownloadPdf(letter) },
                                                enabled = !isDownloadingPdf,
                                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                                    containerColor = VillageGreenSoft,
                                                    contentColor = VillageGreenDeep
                                                ),
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("btn_download_letter_doc_${letter.id}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Download,
                                                    contentDescription = "Download Dokumen PDF",
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            Button(
                                                onClick = { selectedLetterForPreview = letter },
                                                shape = RoundedCornerShape(12.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = VillageGreen),
                                                modifier = Modifier.testTag("btn_view_letter_doc_${letter.id}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Description,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Lihat Dokumen", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    } else if (isAdmin) {
                                        // Admin verification action for non-approved letters
                                        Button(
                                            onClick = { letterToProcess = letter },
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = VillageGreen),
                                            modifier = Modifier.testTag("btn_verify_letter_${letter.id}")
                                        ) {
                                            Text("Verifikasi", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            PaginationFooter(
                paging = lettersPaging,
                onLoadMore = onLoadMore,
                label = "Muat Lebih Banyak Surat",
                testTag = "btn_load_more_letters"
            )

            Spacer(modifier = Modifier.height(84.dp))
        }
    }

    // Modal Buat Pengajuan Surat
    if (showCreateDialog) {
        var selectedType by remember { mutableStateOf("") }
        var isDropdownExpanded by remember { mutableStateOf(false) }
        var citizenName by remember { mutableStateOf("") }
        var citizenNik by remember { mutableStateOf("") }
        var citizenBirthInfo by remember { mutableStateOf("") }
        var citizenGender by remember { mutableStateOf("Laki-laki") }
        var citizenReligion by remember { mutableStateOf("Islam") }
        var citizenOccupation by remember { mutableStateOf("") }
        var citizenAddress by remember { mutableStateOf("") }
        var purposeText by remember { mutableStateOf("") }
        var formError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            containerColor = Color.White,
            shape = RoundedCornerShape(24.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = null,
                        tint = VillageGreen,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Ajukan Surat Baru",
                        fontWeight = FontWeight.Bold,
                        color = Slate900
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "JENIS SURAT",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Slate500,
                        letterSpacing = 0.5.sp
                    )

                    ExposedDropdownMenuBox(
                        expanded = isDropdownExpanded,
                        onExpandedChange = { isDropdownExpanded = !isDropdownExpanded }
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Slate100.copy(alpha = 0.6f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor()
                                .clickable { isDropdownExpanded = true }
                                .testTag("dropdown_jenis_surat")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (selectedType.isEmpty()) "Pilih Jenis Surat" else selectedType,
                                    fontSize = 14.sp,
                                    color = if (selectedType.isEmpty()) Slate400 else Slate800,
                                    fontWeight = if (selectedType.isEmpty()) FontWeight.Normal else FontWeight.Medium
                                )
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = Slate500
                                )
                            }
                        }

                        ExposedDropdownMenu(
                            expanded = isDropdownExpanded,
                            onDismissRequest = { isDropdownExpanded = false }
                        ) {
                            letterTypes.forEach { type ->
                                DropdownMenuItem(
                                    text = { Text(type, fontSize = 14.sp) },
                                    onClick = {
                                        selectedType = type
                                        isDropdownExpanded = false
                                        formError = null
                                    }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = citizenName,
                        onValueChange = {
                            citizenName = it.take(120)
                            formError = null
                        },
                        label = { Text("Nama Lengkap") },
                        placeholder = { Text("Masukkan nama lengkap") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_surat_nama")
                    )

                    OutlinedTextField(
                        value = citizenNik,
                        onValueChange = { input ->
                            citizenNik = input.filter { it.isDigit() }.take(16)
                            formError = null
                        },
                        label = { Text("NIK (16 Digit)") },
                        placeholder = { Text("Contoh: 3317012345670001") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_surat_nik")
                    )

                    OutlinedTextField(
                        value = citizenBirthInfo,
                        onValueChange = {
                            citizenBirthInfo = it.take(120)
                            formError = null
                        },
                        label = { Text("Tempat, Tgl Lahir") },
                        placeholder = { Text("Contoh: Rembang, 12 Mei 1995") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_surat_ttl")
                    )

                    Text(
                        text = "JENIS KELAMIN",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Slate500,
                        letterSpacing = 0.5.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Laki-laki", "Perempuan").forEach { option ->
                            FilterChip(
                                selected = citizenGender.equals(option, ignoreCase = true),
                                onClick = { citizenGender = option },
                                label = { Text(option, fontSize = 12.sp) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("chip_surat_gender_${option.lowercase()}")
                            )
                        }
                    }

                    Text(
                        text = "AGAMA",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Slate500,
                        letterSpacing = 0.5.sp
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        religions.forEach { rel ->
                            FilterChip(
                                selected = citizenReligion.equals(rel, ignoreCase = true),
                                onClick = { citizenReligion = rel },
                                label = { Text(rel, fontSize = 12.sp) },
                                modifier = Modifier.testTag("chip_surat_agama_${rel.lowercase()}")
                            )
                        }
                    }

                    OutlinedTextField(
                        value = citizenOccupation,
                        onValueChange = {
                            citizenOccupation = it.take(100)
                            formError = null
                        },
                        label = { Text("Pekerjaan") },
                        placeholder = { Text("Contoh: Wiraswasta / Petani / Pelajar") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_surat_pekerjaan")
                    )

                    OutlinedTextField(
                        value = citizenAddress,
                        onValueChange = {
                            citizenAddress = it.take(250)
                            formError = null
                        },
                        label = { Text("Alamat") },
                        placeholder = { Text("Contoh: Desa Bangunrejo RT 01 / RW 04") },
                        minLines = 2,
                        maxLines = 3,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_surat_alamat")
                    )

                    OutlinedTextField(
                        value = purposeText,
                        onValueChange = {
                            purposeText = it.take(500)
                            formError = null
                        },
                        label = { Text("Tujuan / Keperluan") },
                        placeholder = { Text("Contoh: Mengurus KTP baru") },
                        minLines = 2,
                        maxLines = 3,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_tujuan_surat")
                    )

                    formError?.let { err ->
                        Text(
                            text = err,
                            fontSize = 12.sp,
                            color = Color(0xFFDC2626),
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        when {
                            selectedType.isBlank() -> {
                                formError = "Pilih jenis surat terlebih dahulu."
                            }
                            citizenName.isBlank() -> {
                                formError = "Nama lengkap wajib diisi."
                            }
                            citizenNik.isBlank() -> {
                                formError = "NIK wajib diisi."
                            }
                            citizenBirthInfo.isBlank() -> {
                                formError = "Tempat dan tanggal lahir wajib diisi."
                            }
                            citizenOccupation.isBlank() -> {
                                formError = "Pekerjaan wajib diisi."
                            }
                            citizenAddress.isBlank() -> {
                                formError = "Alamat wajib diisi."
                            }
                            purposeText.isBlank() -> {
                                formError = "Tujuan / keperluan surat wajib diisi."
                            }
                            else -> {
                                onSubmitLetter(
                                    selectedType,
                                    purposeText.trim(),
                                    citizenName.trim(),
                                    citizenNik.trim(),
                                    citizenBirthInfo.trim(),
                                    citizenGender,
                                    citizenReligion,
                                    citizenOccupation.trim(),
                                    citizenAddress.trim()
                                )
                                Toast.makeText(
                                    context,
                                    "Pengajuan surat berhasil dikirim",
                                    Toast.LENGTH_SHORT
                                ).show()
                                showCreateDialog = false
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VillageGreen),
                    modifier = Modifier.testTag("btn_kirim_pengajuan")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Kirim Pengajuan", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showCreateDialog = false },
                    modifier = Modifier.testTag("btn_batal_pengajuan")
                ) {
                    Text("Batal")
                }
            }
        )
    }

    // Modal Admin Verifikasi Surat
    letterToProcess?.let { letter ->
        var notes by remember { mutableStateOf(letter.adminNotes) }
        val verifySubmitterName = remember(letter.ownerUid, letter.submitterName, users, currentUser) {
            users.firstOrNull { it.uid.isNotBlank() && it.uid == letter.ownerUid }?.fullName
                ?.takeIf { it.isNotBlank() }
                ?: if (letter.ownerUid.isNotBlank() && letter.ownerUid == currentUser.uid) {
                    currentUser.fullName
                } else {
                    letter.submitterName.ifBlank { letter.citizenName }
                }
        }
        AlertDialog(
            onDismissRequest = { letterToProcess = null },
            title = { Text("Verifikasi Pengajuan Surat (Admin)", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Pemohon: $verifySubmitterName",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = VillageGreenDark,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                letterToProcess = null
                                onUserClick(verifySubmitterName)
                            }
                            .padding(vertical = 2.dp)
                            .testTag("dialog_letter_verify_citizen")
                    )
                    Text("Nama di Surat: ${letter.citizenName}", fontSize = 13.sp, color = Slate700)
                    Text("Jenis: ${letter.letterType}", fontSize = 13.sp, color = Slate700)
                    if (letter.citizenNik.isNotBlank()) {
                        Text("NIK: ${letter.citizenNik}", fontSize = 13.sp, color = Slate700)
                    }
                    if (letter.citizenBirthInfo.isNotBlank()) {
                        Text("TTL: ${letter.citizenBirthInfo}", fontSize = 13.sp, color = Slate700)
                    }
                    if (letter.citizenGender.isNotBlank()) {
                        Text("Jenis Kelamin: ${letter.citizenGender}", fontSize = 13.sp, color = Slate700)
                    }
                    if (letter.citizenReligion.isNotBlank()) {
                        Text("Agama: ${letter.citizenReligion}", fontSize = 13.sp, color = Slate700)
                    }
                    if (letter.citizenOccupation.isNotBlank()) {
                        Text("Pekerjaan: ${letter.citizenOccupation}", fontSize = 13.sp, color = Slate700)
                    }
                    if (letter.citizenAddress.isNotBlank()) {
                        Text("Alamat: ${letter.citizenAddress}", fontSize = 13.sp, color = Slate700)
                    }
                    Text("Keperluan: ${letter.purpose}", fontSize = 13.sp, color = Slate700)

                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Catatan Verifikasi / Alasan") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            onUpdateLetterStatus(letter, "SELESAI", notes)
                            letterToProcess = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A))
                    ) {
                        Text("Setujui & TTD")
                    }
                    Button(
                        onClick = {
                            onUpdateLetterStatus(letter, "DITOLAK", notes)
                            letterToProcess = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                    ) {
                        Text("Tolak")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { letterToProcess = null }) {
                    Text("Batal")
                }
            }
        )
    }

    // Modal Digital Letter Document Viewer (Official Village Letter)
    selectedLetterForPreview?.let { doc ->
        AlertDialog(
            onDismissRequest = { selectedLetterForPreview = null },
            title = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text("PEMERINTAH KABUPATEN REMBANG", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Slate600)
                    Text("KECAMATAN SALE", fontSize = 11.sp, color = Slate600)
                    Text("KANTOR DESA BANGUNREJO", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Slate900)
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), thickness = 2.dp, color = Slate900)
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = doc.letterType.uppercase(),
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Nomor: ${doc.letterNumber}",
                        fontSize = 12.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        color = Slate500,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Yang bertanda tangan di bawah ini Kepala Desa Bangunrejo, Kecamatan Sale, Kabupaten Rembang, dengan ini menerangkan bahwa:",
                        fontSize = 12.sp,
                        color = Slate700
                    )
                    Text(
                        text = "• Nama: ${doc.citizenName}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = VillageGreenDark,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                selectedLetterForPreview = null
                                onUserClick(doc.citizenName)
                            }
                            .padding(vertical = 2.dp)
                            .testTag("dialog_letter_preview_citizen")
                    )
                    Text("• NIK: ${doc.citizenNik.ifBlank { "-" }}", fontSize = 12.sp)
                    Text("• Tempat / Tgl Lahir: ${doc.citizenBirthInfo.ifBlank { "-" }}", fontSize = 12.sp)
                    Text("• Jenis Kelamin: ${doc.citizenGender.ifBlank { "-" }}", fontSize = 12.sp)
                    Text("• Agama: ${doc.citizenReligion.ifBlank { "-" }}", fontSize = 12.sp)
                    Text("• Pekerjaan: ${doc.citizenOccupation.ifBlank { "-" }}", fontSize = 12.sp)
                    Text("• Alamat: ${doc.citizenAddress.ifBlank { "-" }}", fontSize = 12.sp)
                    Text("• Keperluan: ${doc.purpose}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Demikian surat keterangan ini dibuat untuk dipergunakan sebagaimana mestinya.",
                        fontSize = 12.sp,
                        color = Slate700
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .background(Slate100)
                                    .border(1.dp, Slate300),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.QrCode, contentDescription = "QR Verifikasi", tint = Slate800, modifier = Modifier.size(44.dp))
                            }
                            Text("Verifikasi Digital", fontSize = 9.sp, color = Slate500)
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Ditetapkan di Desa Bangunrejo", fontSize = 10.sp, color = Slate500)
                            Text("Kepala Desa Bangunrejo", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(24.dp))
                            Text("[Tanda Tangan Elektronik]", fontSize = 10.sp, color = VillageGreenDark)
                            Text("Pemerintah Desa Bangunrejo", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { startDownloadPdf(doc) },
                    enabled = !isDownloadingPdf,
                    colors = ButtonDefaults.buttonColors(containerColor = VillageGreen),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_download_letter_pdf_dialog")
                ) {
                    if (isDownloadingPdf) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Menyimpan...", fontWeight = FontWeight.Bold)
                    } else {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Download PDF", fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { selectedLetterForPreview = null },
                    enabled = !isDownloadingPdf,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_close_letter_preview")
                ) {
                    Text("Tutup", color = Slate600)
                }
            }
        )
    }

    // Delete Confirmation Dialog
    letterToDelete?.let { letter ->
        AlertDialog(
            onDismissRequest = { letterToDelete = null },
            containerColor = Color.White,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Hapus Pengajuan Surat?",
                    fontWeight = FontWeight.Bold,
                    color = Slate900
                )
            },
            text = {
                Text(
                    text = "Pengajuan \"${letter.letterType}\" milik ${letter.citizenName.ifBlank { "Warga" }} akan dihapus secara permanen.",
                    fontSize = 14.sp,
                    color = Slate600
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteLetter(letter.id)
                        letterToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                    modifier = Modifier.testTag("btn_confirm_delete_letter")
                ) {
                    Text("Hapus", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { letterToDelete = null },
                    modifier = Modifier.testTag("btn_cancel_delete_letter")
                ) {
                    Text("Batal")
                }
            }
        )
    }
}
