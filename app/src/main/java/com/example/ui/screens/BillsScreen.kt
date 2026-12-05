package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.BillEntity
import com.example.data.model.UserEntity
import com.example.data.remote.PagingUiState
import com.example.ui.components.DesaTopAppBar
import com.example.ui.components.PaginationFooter
import com.example.ui.theme.*
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BillsScreen(
    bills: List<BillEntity>,
    currentUser: UserEntity? = null,
    users: List<UserEntity> = emptyList(),
    onBack: () -> Unit,
    onPayBill: (BillEntity, String) -> Unit,
    onAddBill: (
        monthYear: String,
        amount: Long,
        targetUid: String,
        targetName: String,
        assignToAllWarga: Boolean,
        status: String,
        paymentMethod: String
    ) -> Unit = { _, _, _, _, _, _, _ -> },
    onDeleteBill: (Long) -> Unit = {},
    billsPaging: PagingUiState = PagingUiState(),
    onLoadMore: () -> Unit = {}
) {
    BackHandler(onBack = onBack)
    val isAdmin = currentUser?.role.equals("ADMIN", ignoreCase = true)
    val lunasCount = bills.count { it.status == "LUNAS" }
    val pendingCount = bills.count { it.status != "LUNAS" }
    val idLocale = remember { Locale("id", "ID") }
    val currencyFormatter = remember { NumberFormat.getNumberInstance(idLocale) }

    var selectedBillToPay by remember { mutableStateOf<BillEntity?>(null) }
    var billToDelete by remember { mutableStateOf<BillEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            DesaTopAppBar(
                title = "Iuran Bulanan",
                onBackClick = onBack,
                userAvatarUrl = currentUser?.avatarUrl,
                userName = currentUser?.fullName
            )
        },
        floatingActionButton = {
            if (isAdmin) {
                ExtendedFloatingActionButton(
                    onClick = { showAddDialog = true },
                    containerColor = VillageGreen,
                    contentColor = Color.White,
                    icon = { Icon(Icons.Default.Add, contentDescription = "Tambah iuran") },
                    text = { Text("Tambah Iuran", fontWeight = FontWeight.Bold) },
                    modifier = Modifier.testTag("fab_add_bill")
                )
            }
        },
        containerColor = Slate50
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Spacer(modifier = Modifier.height(4.dp))

            // Stats Cards: LUNAS & PENDING
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color.White,
                    shadowElevation = 1.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFE8F7F0)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = VillageGreen,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "LUNAS",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Slate500,
                            letterSpacing = 1.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = lunasCount.toString(),
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            color = VillageGreen
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color.White,
                    shadowElevation = 1.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFFFECEE)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = Color(0xFFEF4444),
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "PENDING",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Slate500,
                            letterSpacing = 1.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = pendingCount.toString(),
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFEF4444)
                        )
                    }
                }
            }

            // Section Header with inline Add Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.CalendarMonth,
                        contentDescription = null,
                        tint = Slate500,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "RIWAYAT TAGIHAN",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Slate500,
                        letterSpacing = 1.sp
                    )
                }

                if (isAdmin) {
                    FilledTonalButton(
                        onClick = { showAddDialog = true },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = VillageGreenSoft,
                            contentColor = VillageGreenDeep
                        ),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("btn_add_bill_inline")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Tambah",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (bills.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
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
                                .size(60.dp)
                                .clip(CircleShape)
                                .background(VillageGreenSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.ReceiptLong,
                                contentDescription = null,
                                tint = VillageGreenDark,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Belum Ada Tagihan Iuran",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = Slate900
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (isAdmin) {
                                "Tambahkan tagihan iuran untuk warga atau seluruh warga desa melalui tombol di bawah."
                            } else {
                                "Belum ada tagihan iuran untuk akun Anda. Tagihan iuran bulanan akan ditambahkan oleh Admin Desa."
                            },
                            fontSize = 13.sp,
                            color = Slate500
                        )
                        if (isAdmin) {
                            Spacer(modifier = Modifier.height(18.dp))
                            Button(
                                onClick = { showAddDialog = true },
                                colors = ButtonDefaults.buttonColors(containerColor = VillageGreen),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("btn_add_bill_empty")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Tambah Iuran Sekarang", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else {
                bills.forEach { bill ->
                    key(bill.id) {
                        val formattedAmount = "Rp " + currencyFormatter.format(bill.amount)
                        val ownerName = remember(bill.ownerUid, users, currentUser) {
                            if (bill.ownerUid.isBlank()) {
                                ""
                            } else {
                                users.firstOrNull { it.uid == bill.ownerUid }?.fullName
                                    ?: if (currentUser?.uid == bill.ownerUid) currentUser.fullName else ""
                            }
                        }
                        val isLunas = bill.status == "LUNAS"

                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = Color.White,
                            shadowElevation = 1.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isLunas) {
                                    selectedBillToPay = bill
                                }
                                .testTag("bill_item_${bill.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(18.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(54.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color(0xFFE0F7FA)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CreditCard,
                                        contentDescription = null,
                                        tint = Color(0xFF00838F),
                                        modifier = Modifier.size(28.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.width(16.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = bill.monthYear,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Slate900
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = formattedAmount,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = VillageGreenDark
                                    )
                                    if (isAdmin && ownerName.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = "Warga: $ownerName",
                                            fontSize = 12.sp,
                                            color = Slate600
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (isLunas) {
                                            listOfNotNull(
                                                bill.paymentDate.takeIf { it.isNotBlank() },
                                                bill.paymentMethod.takeIf { it.isNotBlank() }
                                            ).joinToString(" • ").ifBlank { "Sudah dibayar" }
                                        } else {
                                            "Ketuk untuk bayar"
                                        },
                                        fontSize = 11.sp,
                                        color = Slate400
                                    )
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Column(
                                    horizontalAlignment = Alignment.End,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(if (isLunas) VillageGreen else Color(0xFFEF4444))
                                            .padding(horizontal = 14.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = bill.status,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }

                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (isAdmin) {
                                            IconButton(
                                                onClick = { billToDelete = bill },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("btn_delete_bill_${bill.id}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = "Hapus tagihan",
                                                    tint = Slate400,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        } else if (!isLunas) {
                                            Icon(
                                                imageVector = Icons.Default.ChevronRight,
                                                contentDescription = null,
                                                tint = Slate300,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            PaginationFooter(
                paging = billsPaging,
                onLoadMore = onLoadMore,
                label = "Muat Lebih Banyak Tagihan",
                testTag = "btn_load_more_bills"
            )

            // Guidance Card
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = Slate900,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "PANDUAN",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            letterSpacing = 1.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = if (isAdmin) {
                            "Tekan tombol Tambah Iuran untuk membuat tagihan baru bagi warga. Ketuk tagihan berstatus PENDING untuk memilih metode pembayaran dan mencatat status LUNAS secara otomatis ke kas desa."
                        } else {
                            "Daftar tagihan iuran bulanan ditambahkan oleh Admin Desa. Ketuk tagihan berstatus PENDING untuk memilih metode pembayaran dan mencatat status LUNAS secara otomatis ke kas desa."
                        },
                        fontSize = 13.sp,
                        color = Slate400,
                        lineHeight = 20.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(if (isAdmin) 84.dp else 24.dp))
        }
    }

    // Add Bill Dialog
    if (showAddDialog && isAdmin) {
        val defaultMonthYear = remember {
            SimpleDateFormat("MMMM yyyy", Locale("id", "ID"))
                .format(Date())
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale("id", "ID")) else it.toString() }
        }
        val selectableUsers = remember(users, currentUser) {
            val baseList = users.filter { it.uid.isNotBlank() }
            if (baseList.isNotEmpty()) {
                baseList.sortedWith(
                    compareBy<UserEntity> { it.role.equals("ADMIN", ignoreCase = true) }
                        .thenBy { it.fullName.lowercase() }
                )
            } else {
                listOfNotNull(currentUser?.takeIf { it.uid.isNotBlank() })
            }
        }

        var monthYear by remember { mutableStateOf(defaultMonthYear) }
        var amountStr by remember { mutableStateOf("50000") }
        var assignToAllWarga by remember { mutableStateOf(false) }
        var selectedUser by remember {
            mutableStateOf(
                selectableUsers.firstOrNull { !it.role.equals("ADMIN", ignoreCase = true) }
                    ?: selectableUsers.firstOrNull()
                    ?: currentUser
            )
        }
        var userDropdownExpanded by remember { mutableStateOf(false) }
        var selectedStatus by remember { mutableStateOf("PENDING") }
        var selectedMethod by remember { mutableStateOf("Transfer Bank / QRIS") }
        var errorMessage by remember { mutableStateOf<String?>(null) }

        val parsedAmount = amountStr.toLongOrNull() ?: 0L

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            containerColor = Color.White,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Tambah Tagihan Iuran",
                    fontWeight = FontWeight.Bold,
                    color = Slate900
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (isAdmin && selectableUsers.isNotEmpty()) {
                        Text(
                            text = "Tujuan Tagihan",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Slate600
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !assignToAllWarga,
                                onClick = { assignToAllWarga = false },
                                label = { Text("Per Warga") },
                                modifier = Modifier.testTag("chip_target_single")
                            )
                            FilterChip(
                                selected = assignToAllWarga,
                                onClick = { assignToAllWarga = true },
                                label = { Text("Semua Warga") },
                                modifier = Modifier.testTag("chip_target_all")
                            )
                        }

                        if (!assignToAllWarga) {
                            ExposedDropdownMenuBox(
                                expanded = userDropdownExpanded,
                                onExpandedChange = { userDropdownExpanded = !userDropdownExpanded }
                            ) {
                                OutlinedTextField(
                                    value = selectedUser?.let { u ->
                                        if (u.role.equals("ADMIN", ignoreCase = true)) "${u.fullName} (Admin)" else u.fullName
                                    } ?: "Pilih warga",
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text("Nama Warga") },
                                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = userDropdownExpanded) },
                                    modifier = Modifier
                                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                        .fillMaxWidth()
                                        .testTag("dropdown_bill_user")
                                )
                                ExposedDropdownMenu(
                                    expanded = userDropdownExpanded,
                                    onDismissRequest = { userDropdownExpanded = false }
                                ) {
                                    selectableUsers.forEach { user ->
                                        DropdownMenuItem(
                                            text = {
                                                val roleLabel = if (user.role.equals("ADMIN", ignoreCase = true)) "Admin" else "Warga"
                                                Text("${user.fullName} ($roleLabel)")
                                            },
                                            onClick = {
                                                selectedUser = user
                                                userDropdownExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = monthYear,
                        onValueChange = {
                            monthYear = it.take(60)
                            errorMessage = null
                        },
                        label = { Text("Bulan / Nama Tagihan") },
                        placeholder = { Text("Contoh: $defaultMonthYear") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_bill_month_year")
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf(
                            "Iuran Bulanan" to defaultMonthYear,
                            "Kebersihan" to "Kebersihan - $defaultMonthYear",
                            "Keamanan" to "Keamanan - $defaultMonthYear"
                        ).forEach { (label, value) ->
                            FilterChip(
                                selected = monthYear == value,
                                onClick = {
                                    monthYear = value.take(60)
                                    errorMessage = null
                                },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = amountStr,
                        onValueChange = { input ->
                            amountStr = input.filter { it.isDigit() }.take(9)
                            errorMessage = null
                        },
                        label = { Text("Nominal Iuran (Rp)") },
                        placeholder = { Text("50000") },
                        supportingText = if (parsedAmount > 0L) {
                            { Text("Rp ${currencyFormatter.format(parsedAmount)}") }
                        } else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_bill_amount")
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("25000" to "Rp 25rb", "50000" to "Rp 50rb", "100000" to "Rp 100rb").forEach { (raw, label) ->
                            FilterChip(
                                selected = amountStr == raw,
                                onClick = {
                                    amountStr = raw
                                    errorMessage = null
                                },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }

                    if (isAdmin) {
                        Text(
                            text = "Status Awal",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Slate600
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = selectedStatus == "PENDING",
                                onClick = { selectedStatus = "PENDING" },
                                label = { Text("PENDING") },
                                modifier = Modifier.testTag("chip_status_pending")
                            )
                            FilterChip(
                                selected = selectedStatus == "LUNAS",
                                onClick = { selectedStatus = "LUNAS" },
                                label = { Text("LUNAS") },
                                modifier = Modifier.testTag("chip_status_lunas")
                            )
                        }

                        if (selectedStatus == "LUNAS") {
                            Text(
                                text = "Metode Pembayaran",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Slate600
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("Transfer Bank / QRIS", "Tunai Bendahara").forEach { method ->
                                    FilterChip(
                                        selected = selectedMethod == method,
                                        onClick = { selectedMethod = method },
                                        label = { Text(method, fontSize = 11.sp) }
                                    )
                                }
                            }
                        }
                    }

                    errorMessage?.let { err ->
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
                        val cleanTitle = monthYear.trim()
                        val amount = amountStr.toLongOrNull() ?: 0L
                        when {
                            cleanTitle.isBlank() -> {
                                errorMessage = "Bulan atau nama tagihan wajib diisi."
                            }
                            amount <= 0L || amount > 100_000_000L -> {
                                errorMessage = "Nominal harus antara Rp 1 hingga Rp 100.000.000."
                            }
                            else -> {
                                onAddBill(
                                    cleanTitle,
                                    amount,
                                    selectedUser?.uid ?: currentUser?.uid.orEmpty(),
                                    selectedUser?.fullName ?: currentUser?.fullName.orEmpty(),
                                    assignToAllWarga,
                                    selectedStatus,
                                    selectedMethod
                                )
                                showAddDialog = false
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VillageGreen),
                    modifier = Modifier.testTag("btn_save_bill")
                ) {
                    Text("Simpan", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAddDialog = false },
                    modifier = Modifier.testTag("btn_cancel_bill")
                ) {
                    Text("Batal")
                }
            }
        )
    }

    // Payment Dialog for pending bills
    selectedBillToPay?.let { bill ->
        val paymentOptions = remember {
            listOf(
                "QRIS Desa Bangunrejo (Scan & Pay)",
                "Transfer Rekening Kas RT / Desa",
                "Setor Tunai ke Bendahara RT"
            )
        }
        var selectedPayMethod by remember(bill.id) {
            mutableStateOf(
                bill.paymentMethod.takeIf { it in paymentOptions } ?: paymentOptions.first()
            )
        }

        AlertDialog(
            onDismissRequest = { selectedBillToPay = null },
            containerColor = Color.White,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Konfirmasi Pembayaran Iuran", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Tagihan: ${bill.monthYear}", fontWeight = FontWeight.SemiBold, color = Slate900)
                    Text(
                        text = "Total: Rp ${currencyFormatter.format(bill.amount)}",
                        fontWeight = FontWeight.Bold,
                        color = VillageGreenDark
                    )
                    Text("Pilih Metode Pembayaran:", fontSize = 12.sp, color = Slate500)
                    paymentOptions.forEach { method ->
                        val isSelected = selectedPayMethod == method
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) VillageGreenSoft else Slate50,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isSelected) VillageGreen else Slate200
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clickable { selectedPayMethod = method }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = null,
                                    colors = RadioButtonDefaults.colors(selectedColor = VillageGreen)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = method,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = Slate900
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onPayBill(bill, selectedPayMethod)
                        selectedBillToPay = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VillageGreen),
                    modifier = Modifier.testTag("btn_confirm_pay_bill")
                ) {
                    Text("Bayar Sekarang", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedBillToPay = null }) {
                    Text("Batal")
                }
            }
        )
    }

    // Delete Confirmation Dialog (Admin)
    billToDelete?.let { bill ->
        AlertDialog(
            onDismissRequest = { billToDelete = null },
            containerColor = Color.White,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Hapus Tagihan Iuran?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "Tagihan \"${bill.monthYear}\" sebesar Rp ${currencyFormatter.format(bill.amount)} akan dihapus secara permanen.",
                    color = Slate600,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteBill(bill.id)
                        billToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                    modifier = Modifier.testTag("btn_confirm_delete_bill")
                ) {
                    Text("Hapus", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { billToDelete = null }) {
                    Text("Batal")
                }
            }
        )
    }
}
