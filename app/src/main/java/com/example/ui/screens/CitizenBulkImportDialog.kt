package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.*
import com.example.util.CitizenExcelParser
import com.example.util.CitizenSheetParseResult
import com.example.util.ParsedCitizenRow
import kotlinx.coroutines.launch

@Composable
fun CitizenBulkImportDialog(
    onDismiss: () -> Unit,
    onConfirmImport: (rows: List<ParsedCitizenRow>, onComplete: (Result<Int>) -> Unit) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isParsing by remember { mutableStateOf(false) }
    var isUploading by remember { mutableStateOf(false) }
    var parseResult by remember { mutableStateOf<CitizenSheetParseResult?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val openSheetLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        isParsing = true
        errorMessage = null
        scope.launch {
            val res = CitizenExcelParser.parseUri(context.contentResolver, uri)
            isParsing = false
            res.onSuccess { parsed ->
                parseResult = parsed
                if (parsed.rows.isEmpty()) {
                    errorMessage = parsed.skippedMessages.firstOrNull()
                        ?: "Tidak ditemukan data warga yang valid di dalam sheet."
                }
            }.onFailure { err ->
                parseResult = null
                errorMessage = err.message ?: "Gagal membaca file Excel/CSV."
            }
        }
    }

    val createTemplateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        )
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    CitizenExcelParser.writeTemplateXlsx(out).getOrThrow()
                } ?: throw IllegalStateException("Tidak dapat menulis file template.")
            }
            result.onSuccess {
                Toast.makeText(
                    context,
                    "Template Excel berhasil disimpan.",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    err.message ?: "Gagal menyimpan template Excel.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val parsedRows = parseResult?.rows.orEmpty()
    val skippedMessages = parseResult?.skippedMessages.orEmpty()

    AlertDialog(
        onDismissRequest = {
            if (!isParsing && !isUploading) onDismiss()
        },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = VillageGreenLight,
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.UploadFile,
                            contentDescription = null,
                            tint = VillageGreenDeep,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "Unggah Data Warga Massal",
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = Slate900
                    )
                    Text(
                        text = "Format Excel (.xlsx) atau CSV (.csv)",
                        fontSize = 12.sp,
                        color = Slate500
                    )
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Slate50,
                    border = BorderStroke(1.dp, Slate200),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Text(
                            text = "Kolom Sheet yang Didukung",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Slate800
                        )
                        Text(
                            text = "Nama Lengkap*, NIK, No KK, Alamat/Dusun, RT, RW, Jumlah Keluarga, Jenis Kelamin, Tempat Tgl Lahir, Pekerjaan, Agama, Status Bansos",
                            fontSize = 11.sp,
                            color = Slate600,
                            lineHeight = 16.sp
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = { createTemplateLauncher.launch("template_data_warga.xlsx") },
                        enabled = !isParsing && !isUploading,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_download_excel_template")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Template",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }

                    Button(
                        onClick = {
                            openSheetLauncher.launch(
                                arrayOf(
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                    "application/vnd.ms-excel",
                                    "text/csv",
                                    "text/comma-separated-values",
                                    "text/tab-separated-values",
                                    "application/csv",
                                    "text/plain",
                                    "*/*"
                                )
                            )
                        },
                        enabled = !isParsing && !isUploading,
                        colors = ButtonDefaults.buttonColors(containerColor = VillageGreen),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1.25f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_pick_excel_file")
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (parseResult == null) "Pilih Sheet" else "Ganti File",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }

                if (isParsing || isUploading) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFEFF6FF),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color(0xFF2563EB)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = if (isParsing) {
                                        "Membaca isi sheet Excel..."
                                    } else {
                                        "Mengunggah ${parsedRows.size} data warga ke Cloud..."
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFF1D4ED8)
                                )
                            }
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = Color(0xFF2563EB)
                            )
                        }
                    }
                }

                errorMessage?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFFFF1F2),
                        border = BorderStroke(1.dp, Color(0xFFFECDD3)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bulk_import_error_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = Color(0xFFE11D48),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = msg,
                                fontSize = 12.sp,
                                color = Color(0xFFBE123C),
                                lineHeight = 16.sp
                            )
                        }
                    }
                }

                parseResult?.let { result ->
                    if (parsedRows.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFFECFDF5),
                            border = BorderStroke(1.dp, Color(0xFFA7F3D0)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Text(
                                    text = result.fileName,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF065F46),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${parsedRows.size} data warga siap diunggah" +
                                        if (skippedMessages.isNotEmpty()) " • ${skippedMessages.size} baris dilewati" else "",
                                    fontSize = 12.sp,
                                    color = Color(0xFF047857),
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        if (skippedMessages.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFFFFFBEB),
                                border = BorderStroke(1.dp, Color(0xFFFDE68A)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    skippedMessages.take(3).forEach { warn ->
                                        Text(
                                            text = "• $warn",
                                            fontSize = 11.sp,
                                            color = Color(0xFF92400E)
                                        )
                                    }
                                    if (skippedMessages.size > 3) {
                                        Text(
                                            text = "...dan ${skippedMessages.size - 3} baris lainnya dilewati.",
                                            fontSize = 11.sp,
                                            color = Color(0xFF92400E)
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = "Pratinjau Data (${minOf(parsedRows.size, 15)} dari ${parsedRows.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Slate700
                        )

                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Slate50, RoundedCornerShape(12.dp))
                                .padding(8.dp)
                        ) {
                            parsedRows.take(15).forEach { row ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color.White,
                                    border = BorderStroke(1.dp, Slate200),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                    ) {
                                        Text(
                                            text = row.name,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Slate900,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                if (row.nik.isNotBlank()) append("NIK ${row.nik} • ")
                                                append("${row.address} (RT ${row.rt}/RW ${row.rw})")
                                            },
                                            fontSize = 11.sp,
                                            color = Slate500,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${row.gender} • ${row.bansosStatus}",
                                            fontSize = 11.sp,
                                            color = VillageGreenDark
                                        )
                                    }
                                }
                            }
                            if (parsedRows.size > 15) {
                                Text(
                                    text = "...dan ${parsedRows.size - 15} warga lainnya siap diunggah.",
                                    fontSize = 11.sp,
                                    color = Slate500,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (parsedRows.isEmpty() || isUploading || isParsing) return@Button
                    isUploading = true
                    errorMessage = null
                    onConfirmImport(parsedRows) { result ->
                        isUploading = false
                        result.onSuccess { count ->
                            Toast.makeText(
                                context,
                                "Berhasil mengunggah $count data warga.",
                                Toast.LENGTH_LONG
                            ).show()
                            onDismiss()
                        }.onFailure { err ->
                            errorMessage = err.message ?: "Gagal mengunggah data warga."
                        }
                    }
                },
                enabled = parsedRows.isNotEmpty() && !isParsing && !isUploading,
                colors = ButtonDefaults.buttonColors(containerColor = VillageGreen),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_confirm_bulk_upload")
            ) {
                Text(
                    text = if (parsedRows.isNotEmpty()) "Unggah ${parsedRows.size} Warga" else "Unggah",
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isParsing && !isUploading,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_cancel_bulk_upload")
            ) {
                Text("Batal", color = Slate600)
            }
        }
    )
}
