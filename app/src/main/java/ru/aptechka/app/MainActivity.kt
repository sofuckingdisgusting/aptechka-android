package ru.aptechka.app

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.LifecycleOwner
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.aptechka.app.data.AppDatabase
import ru.aptechka.app.data.IntakeLogEntry
import ru.aptechka.app.model.*
import ru.aptechka.app.scanner.*
import ru.aptechka.app.ui.theme.*
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private const val FREE_AI_SCANS_LIMIT = 5
private const val LOW_STOCK_THRESHOLD = 3

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        setContent {
            val prefs = remember { getSharedPreferences("aptechka_prefs", Context.MODE_PRIVATE) }
            var themeMode by remember {
                mutableStateOf(prefs.getString("theme_mode", "dark") ?: "dark")
            }
            val systemDark = isSystemInDarkTheme()
            val isDark = when (themeMode) {
                "light" -> false
                "dark" -> true
                else -> systemDark
            }

            LaunchedEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                )
            }

            AptechkaTheme(darkTheme = isDark) {
                AptechkaApp(
                    isDarkTheme = isDark,
                    themeMode = themeMode,
                    onThemeModeChange = { newMode ->
                        themeMode = newMode
                        prefs.edit().putString("theme_mode", newMode).apply()
                    }
                )
            }
        }
    }
}

private fun pluralizeRu(count: Int, one: String, few: String, many: String): String {
    val mod100 = count % 100
    val mod10 = count % 10
    return when {
        mod100 in 11..14 -> many
        mod10 == 1 -> one
        mod10 in 2..4 -> few
        else -> many
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AptechkaApp(
    isDarkTheme: Boolean,
    themeMode: String,
    onThemeModeChange: (String) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("aptechka_prefs", Context.MODE_PRIVATE) }
    val db = remember { AppDatabase.getInstance(context) }
    val medicineDao = remember { db.medicineDao() }
    val intakeDao = remember { db.intakeDao() }
    val intakeLogDao = remember { db.intakeLogDao() }
    val scope = rememberCoroutineScope()

    val deviceId = remember {
        prefs.getString("device_uuid", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("device_uuid", it).apply()
        }
    }

    val medicines by medicineDao.getAllMedicines().collectAsState(initial = emptyList())
    val intakeItems by intakeDao.getAllIntake().collectAsState(initial = emptyList())
    val recentLogs by intakeLogDao.getRecentLogs().collectAsState(initial = emptyList())

    var isPro by remember { mutableStateOf(prefs.getBoolean("is_pro", false)) }
    var aiScansUsed by remember { mutableIntStateOf(prefs.getInt("ai_scans_used", 0)) }
    var notificationsEnabled by remember {
        mutableStateOf(prefs.getBoolean("expiry_notifications_enabled", true))
    }

    var kits by remember {
        val saved = prefs.getString("user_kits_csv", "Дом") ?: "Дом"
        val parsed = saved.split("|").map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("Дом") }
        mutableStateOf(parsed)
    }
    var activeKit by remember {
        val savedActive = prefs.getString("active_kit_name", "Дом") ?: "Дом"
        mutableStateOf(if (savedActive in kits) savedActive else kits.first())
    }
    var showCreateKitDialog by remember { mutableStateOf(false) }

    fun saveKitsState(updatedKits: List<String>, newActive: String) {
        kits = updatedKits
        activeKit = newActive
        prefs.edit()
            .putString("user_kits_csv", updatedKits.joinToString("|"))
            .putString("active_kit_name", newActive)
            .apply()
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && medicines.isNotEmpty()) {
            ExpiryNotificationHelper.checkAndNotifyExpiringMedicines(context, medicines)
        }
    }

    LaunchedEffect(Unit) {
        if (!prefs.getBoolean("db_seeded_v5", false)) {
            if (medicines.isEmpty()) {
                medicineDao.insertAll(sampleMedicines())
            }
            if (intakeItems.isEmpty()) {
                intakeDao.insertAll(sampleIntakeItems())
            }
            prefs.edit().putBoolean("db_seeded_v5", true).apply()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(medicines, notificationsEnabled) {
        if (medicines.isNotEmpty() && notificationsEnabled) {
            ExpiryNotificationHelper.checkAndNotifyExpiringMedicines(context, medicines)
        }
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 3 })

    var showAddSheet by remember { mutableStateOf(false) }
    var showShoppingSheet by remember { mutableStateOf(false) }
    var showPrescriptionSheet by remember { mutableStateOf(false) }
    var selectedMedicineId by remember { mutableStateOf<Long?>(null) }
    var courseTargetMedicine by remember { mutableStateOf<Medicine?>(null) }

    val selectedMedicine = remember(medicines, selectedMedicineId) {
        medicines.find { it.id == selectedMedicineId }
    }

    val activeKitMedicines = remember(medicines, activeKit) {
        medicines.filter { it.kitName.equals(activeKit, ignoreCase = true) }
    }

    val shoppingCandidates = remember(medicines) {
        medicines.filter { it.quantity <= LOW_STOCK_THRESHOLD || it.expiryStatus != ExpiryStatus.GOOD }
    }

    if (showCreateKitDialog) {
        CreateKitDialog(
            isPro = isPro,
            isDarkTheme = isDarkTheme,
            existingKits = kits,
            onDismiss = { showCreateKitDialog = false },
            onOpenPro = {
                showCreateKitDialog = false
                scope.launch { pagerState.animateScrollToPage(2) }
            },
            onCreateKit = { newKitName ->
                val clean = newKitName.trim()
                if (clean.isNotEmpty() && kits.none { it.equals(clean, ignoreCase = true) }) {
                    saveKitsState(kits + clean, clean)
                }
                showCreateKitDialog = false
            }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            SmoothFixedBottomBar(
                selectedTab = pagerState.currentPage,
                onSelectTab = { index ->
                    scope.launch {
                        pagerState.animateScrollToPage(
                            page = index,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            beyondViewportPageCount = 1
        ) { page ->
            when (page) {
                0 -> KitScreen(
                    kits = kits,
                    activeKit = activeKit,
                    onSelectKit = { kit -> saveKitsState(kits, kit) },
                    onAddKitClick = { showCreateKitDialog = true },
                    medicines = activeKitMedicines,
                    shoppingCount = shoppingCandidates.size,
                    isPro = isPro,
                    isDarkTheme = isDarkTheme,
                    onOpenShoppingList = {
                        if (isPro) {
                            showShoppingSheet = true
                        } else {
                            scope.launch { pagerState.animateScrollToPage(2) }
                        }
                    },
                    onOpenScanner = { showAddSheet = true },
                    onDecrement = { id ->
                        scope.launch { medicineDao.changeQuantity(id, -1) }
                    },
                    onOpenDetails = { selectedMedicineId = it.id }
                )
                1 -> IntakeScreen(
                    items = intakeItems,
                    logs = recentLogs,
                    isPro = isPro,
                    isDarkTheme = isDarkTheme,
                    onOpenPro = { scope.launch { pagerState.animateScrollToPage(2) } },
                    onOpenPrescriptionScanner = {
                        if (isPro) {
                            showPrescriptionSheet = true
                        } else {
                            scope.launch { pagerState.animateScrollToPage(2) }
                        }
                    },
                    onExportPdfReport = {
                        shareIntakeReportPdf(context, intakeItems, recentLogs)
                    },
                    onToggleTaken = { item ->
                        val todayEpoch = LocalDate.now().toEpochDay()
                        val currentlyTaken = item.isTakenOn(todayEpoch)
                        val becomingTaken = !currentlyTaken
                        val doseStep = Regex("""\d+""").find(item.doseText)?.value?.toIntOrNull()?.coerceAtLeast(1) ?: 1

                        scope.launch {
                            intakeDao.update(
                                item.copy(
                                    taken = becomingTaken,
                                    lastTakenEpochDay = if (becomingTaken) todayEpoch else 0L
                                )
                            )
                            if (becomingTaken) {
                                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))
                                intakeLogDao.insert(
                                    IntakeLogEntry(
                                        medicineName = item.medicineName,
                                        doseText = item.doseText,
                                        timestampText = stamp
                                    )
                                )
                            }
                            if (item.medicineId != null) {
                                medicineDao.changeQuantity(
                                    id = item.medicineId,
                                    delta = if (becomingTaken) -doseStep else doseStep
                                )
                            }
                        }
                    },
                    onDeleteIntake = { item ->
                        scope.launch { intakeDao.delete(item) }
                    }
                )
                2 -> ProAndSettingsScreen(
                    isPro = isPro,
                    isDarkTheme = isDarkTheme,
                    kits = kits,
                    activeKit = activeKit,
                    shoppingCount = shoppingCandidates.size,
                    onOpenShoppingList = { showShoppingSheet = true },
                    onSelectKitAndOpen = { kit ->
                        saveKitsState(kits, kit)
                        scope.launch { pagerState.animateScrollToPage(0) }
                    },
                    onAddKitClick = { showCreateKitDialog = true },
                    onDeleteKit = { kitToDelete ->
                        if (kitToDelete != "Дом" && kits.size > 1) {
                            scope.launch {
                                medicines.filter { it.kitName == kitToDelete }.forEach { med ->
                                    medicineDao.update(med.copy(kitName = "Дом"))
                                }
                                val remaining = kits.filter { it != kitToDelete }
                                val nextActive = if (activeKit == kitToDelete) "Дом" else activeKit
                                saveKitsState(remaining, nextActive)
                            }
                        }
                    },
                    freeScansLeft = (FREE_AI_SCANS_LIMIT - aiScansUsed).coerceAtLeast(0),
                    notificationsEnabled = notificationsEnabled,
                    onToggleNotifications = { enabled ->
                        notificationsEnabled = enabled
                        prefs.edit().putBoolean("expiry_notifications_enabled", enabled).apply()
                        if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    themeMode = themeMode,
                    onThemeModeChange = onThemeModeChange,
                    onTogglePro = {
                        isPro = !isPro
                        prefs.edit().putBoolean("is_pro", isPro).apply()
                    }
                )
            }
        }
    }

    if (showPrescriptionSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPrescriptionSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            PrescriptionScannerSheet(
                existingMedicines = medicines,
                isDarkTheme = isDarkTheme,
                onDismiss = { showPrescriptionSheet = false },
                onApplyCourses = { createdItems ->
                    scope.launch {
                        intakeDao.insertAll(createdItems)
                        showPrescriptionSheet = false
                    }
                }
            )
        }
    }

    if (showShoppingSheet) {
        ModalBottomSheet(
            onDismissRequest = { showShoppingSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            ShoppingListSheet(
                itemsToBuy = shoppingCandidates,
                isDarkTheme = isDarkTheme,
                onRestockMedicine = { med ->
                    scope.launch {
                        val newExpiry = if (med.expiryStatus != ExpiryStatus.GOOD) {
                            LocalDate.now().plusMonths(12).toEpochDay()
                        } else {
                            med.expiryEpochDay
                        }
                        medicineDao.update(
                            med.copy(
                                quantity = med.quantity + 10,
                                expiryEpochDay = newExpiry
                            )
                        )
                    }
                },
                onOpenDetails = { med ->
                    showShoppingSheet = false
                    selectedMedicineId = med.id
                }
            )
        }
    }

    selectedMedicine?.let { current ->
        ModalBottomSheet(
            onDismissRequest = { selectedMedicineId = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            MedicineDetailsSheet(
                medicine = current,
                allMedicines = medicines,
                isPro = isPro,
                isDarkTheme = isDarkTheme,
                onOpenPro = {
                    selectedMedicineId = null
                    scope.launch { pagerState.animateScrollToPage(2) }
                },
                onSelectLocalAnalog = { analogMed ->
                    saveKitsState(kits, analogMed.kitName)
                    selectedMedicineId = analogMed.id
                },
                onMarkOpened = { shelfDays ->
                    scope.launch {
                        medicineDao.markOpened(
                            id = current.id,
                            openedEpochDay = LocalDate.now().toEpochDay(),
                            shelfDays = shelfDays
                        )
                    }
                },
                onPhotoUpdated = { newPath ->
                    scope.launch {
                        current.photoPath?.takeIf { it != newPath }?.let { oldPath ->
                            runCatching { File(oldPath).delete() }
                        }
                        medicineDao.updatePhoto(current.id, newPath)
                    }
                },
                onChangeQty = { delta ->
                    scope.launch { medicineDao.changeQuantity(current.id, delta) }
                },
                onOpenCourseSetup = {
                    selectedMedicineId = null
                    courseTargetMedicine = current
                },
                onDelete = {
                    scope.launch {
                        current.photoPath?.let { path ->
                            runCatching { File(path).delete() }
                        }
                        medicineDao.delete(current)
                        selectedMedicineId = null
                    }
                }
            )
        }
    }

    courseTargetMedicine?.let { med ->
        ModalBottomSheet(
            onDismissRequest = { courseTargetMedicine = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            CourseSetupSheet(
                medicine = med,
                isPro = isPro,
                isDarkTheme = isDarkTheme,
                onDismiss = { courseTargetMedicine = null },
                onSaveCourse = { generatedItems ->
                    scope.launch {
                        intakeDao.insertAll(generatedItems)
                        courseTargetMedicine = null
                        pagerState.animateScrollToPage(1)
                    }
                }
            )
        }
    }

    if (showAddSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            AddMedicineSheet(
                targetKitName = activeKit,
                existingMedicines = medicines,
                deviceId = deviceId,
                isPro = isPro,
                isDarkTheme = isDarkTheme,
                freeScansLeft = (FREE_AI_SCANS_LIMIT - aiScansUsed).coerceAtLeast(0),
                onAiScanConsumed = {
                    if (!isPro) {
                        aiScansUsed += 1
                        prefs.edit().putInt("ai_scans_used", aiScansUsed).apply()
                    }
                },
                onOpenProTab = {
                    showAddSheet = false
                    scope.launch { pagerState.animateScrollToPage(2) }
                },
                onSave = { newMed ->
                    scope.launch {
                        medicineDao.insert(newMed)
                        showAddSheet = false
                    }
                }
            )
        }
    }
}

private fun shareIntakeReportPdf(
    context: Context,
    items: List<IntakeItem>,
    logs: List<IntakeLogEntry>
) {
    val doc = PdfDocument()
    val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
    val page = doc.startPage(pageInfo)
    val canvas = page.canvas

    val titlePaint = Paint().apply {
        textSize = 18f
        isFakeBoldText = true
        color = AndroidColor.BLACK
    }
    val subPaint = Paint().apply {
        textSize = 11f
        color = AndroidColor.DKGRAY
    }
    val bodyPaint = Paint().apply {
        textSize = 12f
        color = AndroidColor.BLACK
    }

    var y = 48f
    canvas.drawText("Otchet o prieme preparatov — Aptechka", 40f, y, titlePaint)
    y += 22f
    canvas.drawText(
        "Sformirovan: ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))}",
        40f,
        y,
        subPaint
    )
    y += 28f

    canvas.drawText("Aktivnye kursy:", 40f, y, titlePaint)
    y += 20f
    if (items.isEmpty()) {
        canvas.drawText("Net aktivnykh kursov", 48f, y, bodyPaint)
        y += 18f
    } else {
        items.take(15).forEach { item ->
            val line = "${item.timeText} | ${item.medicineName} | ${item.doseText} | ${item.durationDays} dn."
            canvas.drawText(line.take(92), 48f, y, bodyPaint)
            y += 18f
        }
    }

    y += 14f
    canvas.drawText("Zhurnal poslednikh otmetok:", 40f, y, titlePaint)
    y += 20f
    if (logs.isEmpty()) {
        canvas.drawText("Otmek poka net", 48f, y, bodyPaint)
    } else {
        logs.take(20).forEach { log ->
            val line = "${log.timestampText} — ${log.medicineName} (${log.doseText})"
            canvas.drawText(line.take(92), 48f, y, bodyPaint)
            y += 18f
        }
    }

    doc.finishPage(page)

    val outFile = File(context.cacheDir, "aptechka_report.pdf")
    FileOutputStream(outFile).use { doc.writeTo(it) }
    doc.close()

    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Отправить отчёт врачу"))
}

@Composable
private fun PrescriptionScannerSheet(
    existingMedicines: List<Medicine>,
    isDarkTheme: Boolean,
    onDismiss: () -> Unit,
    onApplyCourses: (List<IntakeItem>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCamera by remember { mutableStateOf(false) }
    var isScanning by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var drafts by remember { mutableStateOf<List<PrescribedCourseDraft>>(emptyList()) }

    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) showCamera = true
    }

    if (showCamera) {
        QuickPhotoCaptureDialog(
            onDismiss = { showCamera = false },
            onCaptured = { path ->
                showCamera = false
                scope.launch {
                    isScanning = true
                    errorMsg = null
                    when (val res = GigaChatVisionService.scanPrescriptionPhoto(path)) {
                        is PrescriptionScanResult.Success -> drafts = res.items
                        is PrescriptionScanResult.Error -> errorMsg = res.message
                    }
                    runCatching { File(path).delete() }
                    isScanning = false
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Сканер листа назначений",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Сфотографируй назначение врача или рецепт — ИИ соберёт расписание приёмов и сверит наличие в аптечке.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Button(
            onClick = {
                val ok = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                if (ok) showCamera = true else cameraPermission.launch(Manifest.permission.CAMERA)
            },
            enabled = !isScanning,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = AmberPrimary,
                contentColor = ObsidianInk
            )
        ) {
            Icon(Icons.Rounded.DocumentScanner, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (drafts.isEmpty()) "Сфотографировать назначение" else "Переснять лист назначений",
                fontWeight = FontWeight.Bold
            )
        }

        if (isScanning) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = AmberPrimary)
                Spacer(modifier = Modifier.width(10.dp))
                Text("Распознаём назначения...", style = MaterialTheme.typography.bodyMedium)
            }
        }

        errorMsg?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        drafts.forEach { d ->
            val matchedKitMed = existingMedicines.firstOrNull {
                it.name.contains(d.medicineName.take(8), ignoreCase = true)
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(d.medicineName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "${d.doseText} • ${d.times.joinToString(", ")} • ${d.durationDays} дн.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isDarkTheme) AmberPrimary else AmberTextLightMode
                    )
                    Text(
                        text = if (matchedKitMed != null) {
                            "Есть в аптечке «${matchedKitMed.kitName}» (${matchedKitMed.quantity} ${matchedKitMed.unit})"
                        } else {
                            "Нет в аптечке — стоит проверить наличие"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (drafts.isNotEmpty()) {
            Button(
                onClick = {
                    val today = LocalDate.now().toEpochDay()
                    val generated = drafts.flatMap { draft ->
                        val matchedId = existingMedicines.firstOrNull {
                            it.name.contains(draft.medicineName.take(8), ignoreCase = true)
                        }?.id
                        draft.times.map { slot ->
                            val hour = slot.substringBefore(":").toIntOrNull() ?: 9
                            val period = when {
                                hour < 12 -> "Утро"
                                hour < 18 -> "День"
                                else -> "Вечер"
                            }
                            IntakeItem(
                                medicineId = matchedId,
                                medicineName = draft.medicineName,
                                dosageNote = draft.note,
                                doseText = draft.doseText,
                                period = period,
                                timeText = slot,
                                startEpochDay = today,
                                durationDays = draft.durationDays
                            )
                        }
                    }
                    onApplyCourses(generated)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberPrimary,
                    contentColor = ObsidianInk
                )
            ) {
                Text("Добавить курсы (${drafts.size})", fontWeight = FontWeight.Bold)
            }
        }

        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Закрыть", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SmoothFixedBottomBar(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit
) {
    val navItems = listOf(
        Triple(0, "Аптечка", Icons.Rounded.MedicalServices),
        Triple(1, "Приём", Icons.Rounded.Schedule),
        Triple(2, "Профиль", Icons.Rounded.Person)
    )

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp
    ) {
        Column {
            Divider(
                thickness = 0.6.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                navItems.forEach { (index, title, icon) ->
                    val isSelected = selectedTab == index

                    val pillColor by animateColorAsState(
                        targetValue = if (isSelected) AmberPrimary else Color.Transparent,
                        animationSpec = tween(durationMillis = 240),
                        label = "tabPillColor"
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) ObsidianInk else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(durationMillis = 240),
                        label = "tabContentColor"
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.06f else 1.0f,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "tabScale"
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(pillColor)
                            .clickable { onSelectTab(index) }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = title,
                                tint = contentColor,
                                modifier = Modifier
                                    .size(19.dp)
                                    .graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    }
                            )
                            Text(
                                text = title,
                                color = contentColor,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShoppingListSheet(
    itemsToBuy: List<Medicine>,
    isDarkTheme: Boolean,
    onRestockMedicine: (Medicine) -> Unit,
    onOpenDetails: (Medicine) -> Unit
) {
    var manualItems by remember { mutableStateOf(listOf("Бинт стерильный", "Пластырь бактерицидный")) }
    var newManualText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Авто-список покупок",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Формируется из заканчивающихся и просроченных лекарств",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = AmberPrimary
            ) {
                Text(
                    text = "PRO",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = ObsidianInk
                )
            }
        }

        if (itemsToBuy.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Все запасы в норме ✓", fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Когда лекарств останется ≤ $LOW_STOCK_THRESHOLD ед. или истечёт срок годности, они появятся здесь автоматически",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            itemsToBuy.forEach { med ->
                val reason = when {
                    med.expiryStatus == ExpiryStatus.EXPIRED -> "Истёк срок годности (${med.kitName})"
                    med.expiryStatus == ExpiryStatus.EXPIRING_SOON -> "Скоро истекает срок (${med.kitName})"
                    else -> "Заканчивается: ${med.quantity} ${med.unit} (${med.kitName})"
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onOpenDetails(med) },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = med.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (med.expiryStatus == ExpiryStatus.EXPIRED) {
                                    if (isDarkTheme) ErrorDark else ErrorLight
                                } else {
                                    if (isDarkTheme) AmberPrimary else AmberTextLightMode
                                }
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { onRestockMedicine(med) },
                            shape = RoundedCornerShape(11.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AmberPrimary,
                                contentColor = ObsidianInk
                            )
                        ) {
                            Icon(Icons.Rounded.AddShoppingCart, null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Куплено", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))

        Text(
            text = "Дополнительные заметки к покупке",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newManualText,
                onValueChange = { newManualText = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Добавить в список...") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.background,
                    unfocusedContainerColor = MaterialTheme.colorScheme.background,
                    focusedBorderColor = AmberPrimary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                )
            )
            Surface(
                onClick = {
                    val clean = newManualText.trim()
                    if (clean.isNotEmpty()) {
                        manualItems = manualItems + clean
                        newManualText = ""
                    }
                },
                shape = RoundedCornerShape(14.dp),
                color = AmberPrimary,
                modifier = Modifier.size(50.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Add, contentDescription = "Добавить", tint = ObsidianInk)
                }
            }
        }

        manualItems.forEach { itemText ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.ShoppingCart,
                    contentDescription = null,
                    tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(text = itemText, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                IconButton(
                    onClick = { manualItems = manualItems - itemText },
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = "Куплено", modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun CreateKitDialog(
    isPro: Boolean,
    isDarkTheme: Boolean,
    existingKits: List<String>,
    onDismiss: () -> Unit,
    onOpenPro: () -> Unit,
    onCreateKit: (String) -> Unit
) {
    var kitTitle by remember { mutableStateOf("") }
    val presets = listOf("Дача", "Машина", "Дорожная", "Детская", "Работа")
        .filter { preset -> existingKits.none { it.equals(preset, ignoreCase = true) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = if (isPro) "Новая аптечка" else "Несколько аптечек в PRO",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            if (!isPro) {
                Text(
                    "В бесплатной версии доступна одна аптечка «Дом». " +
                        "Активируй PRO, чтобы создавать отдельные аптечки для дачи, машины и путешествий."
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Выбери готовый вариант или введи своё название:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (presets.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            presets.take(3).forEach { preset ->
                                val selected = kitTitle == preset
                                Surface(
                                    onClick = { kitTitle = preset },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) {
                                        AmberPrimary
                                    } else {
                                        MaterialTheme.colorScheme.background
                                    },
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = if (selected) AmberPrimary else MaterialTheme.colorScheme.outline
                                    ),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 11.dp)
                                    ) {
                                        Text(
                                            text = preset,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (selected) ObsidianInk else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = kitTitle,
                        onValueChange = { kitTitle = it },
                        singleLine = true,
                        label = { Text("Название аптечки") },
                        placeholder = { Text("Например: Дача") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.background,
                            unfocusedContainerColor = MaterialTheme.colorScheme.background,
                            focusedBorderColor = if (isDarkTheme) AmberPrimary else ObsidianInk,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                            focusedLabelColor = if (isDarkTheme) AmberPrimary else ObsidianInk,
                            unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            }
        },
        confirmButton = {
            if (!isPro) {
                Button(
                    onClick = onOpenPro,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberPrimary,
                        contentColor = ObsidianInk
                    )
                ) {
                    Text("Перейти к PRO", fontWeight = FontWeight.Bold)
                }
            } else {
                val canCreate = kitTitle.trim().isNotEmpty()
                Button(
                    onClick = { onCreateKit(kitTitle) },
                    enabled = canCreate,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberPrimary,
                        contentColor = ObsidianInk,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                ) {
                    Text("Создать", fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = "Отмена",
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    )
}

@Composable
private fun AmberHeroProgressCard(
    eyebrow: String,
    title: String,
    subtitle: String,
    percent: Int,
    onClick: (() -> Unit)? = null
) {
    val clamped = percent.coerceIn(0, 100)
    val animatedProgress by animateFloatAsState(
        targetValue = clamped / 100f,
        animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing),
        label = "heroRingProgress"
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(22.dp),
        color = AmberPrimary
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = eyebrow.uppercase(Locale.getDefault()),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = ObsidianInk.copy(alpha = 0.7f)
                )
                Spacer(modifier = Modifier.height(3.dp))
                AnimatedContent(
                    targetState = title,
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                    label = "heroTitleAnim"
                ) { currentTitle ->
                    Text(
                        text = currentTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = ObsidianInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = ObsidianInk.copy(alpha = 0.8f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(56.dp)
            ) {
                CircularProgressIndicator(
                    progress = animatedProgress,
                    modifier = Modifier.fillMaxSize(),
                    strokeWidth = 4.dp,
                    color = ObsidianInk,
                    trackColor = ObsidianInk.copy(alpha = 0.16f)
                )
                Text(
                    text = "$clamped%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = ObsidianInk
                )
            }
        }
    }
}

@Composable
private fun UnderlineTabRow(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        tabs.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val indicatorColor by animateColorAsState(
                targetValue = if (selected) AmberPrimary else Color.Transparent,
                animationSpec = tween(220),
                label = "underlineColor"
            )
            Column(
                modifier = Modifier
                    .clickable { onSelect(index) }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onBackground
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .width(44.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(indicatorColor)
                )
            }
        }
    }
}

@Composable
fun KitScreen(
    kits: List<String>,
    activeKit: String,
    onSelectKit: (String) -> Unit,
    onAddKitClick: () -> Unit,
    medicines: List<Medicine>,
    shoppingCount: Int,
    isPro: Boolean,
    isDarkTheme: Boolean,
    onOpenShoppingList: () -> Unit,
    onOpenScanner: () -> Unit,
    onDecrement: (Long) -> Unit,
    onOpenDetails: (Medicine) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("Все") }
    val filters = listOf(
        "Все",
        "Заканчиваются",
        "Скоро истекает",
        "Просрочено",
        "Боль",
        "Температура",
        "Простуда",
        "ЖКТ",
        "Аллергия"
    )

    val goodCount = remember(medicines) { medicines.count { it.expiryStatus == ExpiryStatus.GOOD } }
    val attentionCount = remember(medicines) { medicines.count { it.expiryStatus != ExpiryStatus.GOOD } }
    val lowStockCount = remember(medicines) { medicines.count { it.quantity <= LOW_STOCK_THRESHOLD } }
    val freshPercent = if (medicines.isNotEmpty()) (goodCount * 100) / medicines.size else 100

    val filteredMedicines = remember(medicines, searchQuery, selectedFilter) {
        medicines.filter { med ->
            val matchesQuery = searchQuery.isBlank() ||
                med.name.contains(searchQuery, ignoreCase = true) ||
                med.activeSubstance.contains(searchQuery, ignoreCase = true) ||
                med.dosageNote.contains(searchQuery, ignoreCase = true) ||
                med.tags.any { it.contains(searchQuery, ignoreCase = true) }

            val matchesFilter = when (selectedFilter) {
                "Все" -> true
                "Заканчиваются" -> med.quantity <= LOW_STOCK_THRESHOLD
                "Скоро истекает" -> med.expiryStatus == ExpiryStatus.EXPIRING_SOON
                "Просрочено" -> med.expiryStatus == ExpiryStatus.EXPIRED
                else -> med.tags.any { it.equals(selectedFilter, ignoreCase = true) }
            }
            matchesQuery && matchesFilter
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Аптечка • $activeKit",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "В наличии: ${medicines.size} • Заканчивается: $lowStockCount • Срок: $attentionCount",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            onClick = onOpenShoppingList,
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                            modifier = Modifier.height(44.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ShoppingCart,
                                    contentDescription = "Список покупок",
                                    tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                                    modifier = Modifier.size(19.dp)
                                )
                                if (isPro && shoppingCount > 0) {
                                    Text(
                                        text = "$shoppingCount",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isDarkTheme) AmberPrimary else ObsidianInk
                                    )
                                }
                            }
                        }

                        Surface(
                            onClick = onOpenScanner,
                            shape = RoundedCornerShape(14.dp),
                            color = AmberPrimary,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.QrCodeScanner,
                                    contentDescription = "Сканировать",
                                    tint = ObsidianInk,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(kits) { kitName ->
                        val isCurrent = kitName.equals(activeKit, ignoreCase = true)
                        Surface(
                            onClick = { onSelectKit(kitName) },
                            shape = RoundedCornerShape(11.dp),
                            color = if (isCurrent) AmberPrimary else MaterialTheme.colorScheme.surface,
                            border = if (!isDarkTheme && !isCurrent) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            } else {
                                null
                            },
                            modifier = Modifier.height(34.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Inventory2,
                                    contentDescription = null,
                                    tint = if (isCurrent) ObsidianInk else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = kitName,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isCurrent) ObsidianInk else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                    item {
                        Surface(
                            onClick = onAddKitClick,
                            shape = RoundedCornerShape(11.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                            modifier = Modifier.height(34.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Добавить аптечку",
                                    tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Аптечка",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            val prepWord = pluralizeRu(medicines.size, "препарат", "препарата", "препаратов")
            val heroSubtitle = when {
                lowStockCount > 0 && attentionCount > 0 ->
                    "Заканчивается: $lowStockCount • Истекает срок: $attentionCount • Нажми для проверки"
                lowStockCount > 0 ->
                    "Заканчивается препаратов: $lowStockCount (≤ $LOW_STOCK_THRESHOLD ед.) • Нажми, чтобы посмотреть"
                attentionCount > 0 ->
                    "Истекает или просрочено: $attentionCount • Нажми, чтобы проверить"
                else ->
                    "Все сроки и запасы в порядке • Сканер ИИ готов"
            }
            AmberHeroProgressCard(
                eyebrow = "Аптечка «$activeKit»",
                title = "${medicines.size} $prepWord",
                subtitle = heroSubtitle,
                percent = freshPercent,
                onClick = {
                    selectedFilter = when {
                        selectedFilter != "Все" -> "Все"
                        lowStockCount > 0 -> "Заканчиваются"
                        attentionCount > 0 -> "Скоро истекает"
                        else -> "Все"
                    }
                }
            )
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        "Поиск по названию, веществу...",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                leadingIcon = {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Очистить")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    focusedBorderColor = AmberPrimary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                )
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filters) { filter ->
                    val active = selectedFilter == filter
                    val labelText = if (filter == "Заканчиваются" && lowStockCount > 0) {
                        "Заканчиваются ($lowStockCount)"
                    } else {
                        filter
                    }
                    Surface(
                        onClick = { selectedFilter = filter },
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) AmberPrimary else MaterialTheme.colorScheme.surface,
                        border = if (!isDarkTheme && !active) {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        } else {
                            null
                        }
                    ) {
                        Text(
                            text = labelText,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${filteredMedicines.size} в списке",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "+ Сканировать пачку",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                    modifier = Modifier.clickable(onClick = onOpenScanner)
                )
            }
        }

        if (filteredMedicines.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
                ) {
                    Column(
                        modifier = Modifier.padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (medicines.isEmpty()) "В аптечке «$activeKit» пока пусто" else "Ничего не нашлось",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (selectedFilter == "Заканчиваются") {
                                "Все лекарства в достаточном количестве"
                            } else {
                                "Нажми «+ Сканировать пачку», чтобы добавить лекарство"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(filteredMedicines, key = { it.id }) { med ->
                MedicineCard(
                    medicine = med,
                    isDarkTheme = isDarkTheme,
                    onDecrement = { onDecrement(med.id) },
                    onClick = { onOpenDetails(med) }
                )
            }
        }
    }
}

@Composable
fun MedicineCard(
    medicine: Medicine,
    isDarkTheme: Boolean,
    onDecrement: () -> Unit,
    onClick: () -> Unit
) {
    val isLowStock = medicine.quantity <= LOW_STOCK_THRESHOLD
    val expiryColor = when (medicine.expiryStatus) {
        ExpiryStatus.GOOD -> MaterialTheme.colorScheme.onSurfaceVariant
        ExpiryStatus.EXPIRING_SOON -> if (isDarkTheme) WarningDark else WarningLight
        ExpiryStatus.EXPIRED -> if (isDarkTheme) ErrorDark else ErrorLight
    }

    val targetStock = (medicine.quantity.coerceIn(0, 30) / 30f).coerceIn(0.08f, 1f)
    val animatedStock by animateFloatAsState(
        targetValue = targetStock,
        animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
        label = "stockBarAnim"
    )
    val barColor = when {
        medicine.expiryStatus == ExpiryStatus.EXPIRED -> if (isDarkTheme) ErrorDark else ErrorLight
        isLowStock -> if (isDarkTheme) WarningDark else WarningLight
        else -> AmberPrimary
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (medicine.hasPhoto) {
                    AsyncImage(
                        model = File(medicine.photoPath!!),
                        contentDescription = medicine.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Medication,
                        contentDescription = null,
                        tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                        modifier = Modifier.size(25.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = medicine.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${medicine.quantity} ${medicine.unit}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            isLowStock -> if (isDarkTheme) ErrorDark else ErrorLight
                            isDarkTheme -> AmberPrimary
                            else -> ObsidianInk
                        }
                    )
                }

                Spacer(modifier = Modifier.height(3.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = medicine.formattedExpiry,
                        style = MaterialTheme.typography.bodySmall,
                        color = expiryColor,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = medicine.dosageNote.ifBlank { medicine.activeSubstance },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .widthIn(max = 150.dp)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                LinearProgressIndicator(
                    progress = animatedStock,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape),
                    color = barColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Surface(
                onClick = { if (medicine.quantity > 0) onDecrement() },
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.size(34.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "−1",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (medicine.quantity > 0) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun KeyValueRow(label: String, value: String, highlight: Boolean = false, isDarkTheme: Boolean = true) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (highlight) {
                if (isDarkTheme) AmberPrimary else AmberTextLightMode
            } else {
                MaterialTheme.colorScheme.onSurface
            }
        )
    }
}

@Composable
fun MedicineDetailsSheet(
    medicine: Medicine,
    allMedicines: List<Medicine>,
    isPro: Boolean,
    isDarkTheme: Boolean,
    onOpenPro: () -> Unit,
    onSelectLocalAnalog: (Medicine) -> Unit,
    onMarkOpened: (Int) -> Unit,
    onPhotoUpdated: (String) -> Unit,
    onChangeQty: (Int) -> Unit,
    onOpenCourseSetup: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCameraDialog by remember { mutableStateOf(false) }

    var isLoadingAnalogs by remember { mutableStateOf(false) }
    var aiAnalogs by remember { mutableStateOf<List<AnalogSuggestion>>(emptyList()) }
    var analogsError by remember { mutableStateOf<String?>(null) }
    var selectedOpenDays by remember { mutableIntStateOf(medicine.shelfLifeAfterOpenDays ?: 30) }

    val localAnalogs = remember(medicine, allMedicines) {
        if (medicine.activeSubstance.isBlank()) {
            emptyList()
        } else {
            allMedicines.filter {
                it.id != medicine.id &&
                    it.activeSubstance.equals(medicine.activeSubstance, ignoreCase = true)
            }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val savedPath = copyUriToPhotosDir(context, uri)
                if (savedPath != null) {
                    onPhotoUpdated(savedPath)
                }
            }
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) showCameraDialog = true
    }

    fun openCameraForPhoto() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            showCameraDialog = true
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    if (showCameraDialog) {
        QuickPhotoCaptureDialog(
            onDismiss = { showCameraDialog = false },
            onCaptured = { path ->
                showCameraDialog = false
                onPhotoUpdated(path)
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(195.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            if (medicine.hasPhoto) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = File(medicine.photoPath!!),
                        contentDescription = medicine.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            onClick = { openCameraForPhoto() },
                            shape = RoundedCornerShape(10.dp),
                            color = ObsidianInk.copy(alpha = 0.82f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.PhotoCamera, null, tint = AmberPrimary, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Переснять", style = MaterialTheme.typography.labelMedium, color = Color.White)
                            }
                        }
                        Surface(
                            onClick = { galleryLauncher.launch("image/*") },
                            shape = RoundedCornerShape(10.dp),
                            color = ObsidianInk.copy(alpha = 0.82f)
                        ) {
                            Box(modifier = Modifier.padding(8.dp)) {
                                Icon(Icons.Rounded.PhotoLibrary, null, tint = AmberPrimary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Rounded.Medication,
                        contentDescription = null,
                        tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                        modifier = Modifier.size(34.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Фото упаковки не добавлено",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { openCameraForPhoto() },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AmberPrimary,
                                contentColor = ObsidianInk
                            )
                        ) {
                            Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Сфоткать", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { galleryLauncher.launch("image/*") },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Из галереи")
                        }
                    }
                }
            }
        }

        val exactDateText = medicine.expiryDate.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
        Text(
            text = "Годен до: $exactDateText (${medicine.formattedExpiry})",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = if (isDarkTheme) AmberPrimary else AmberTextLightMode
        )

        Text(
            text = medicine.name,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                KeyValueRow("Аптечка", medicine.kitName)
                val showSubstance = medicine.activeSubstance.isNotBlank() &&
                    !medicine.name.contains(medicine.activeSubstance, ignoreCase = true)
                if (showSubstance) {
                    KeyValueRow("Действующее вещество", medicine.activeSubstance)
                }
                KeyValueRow("Остаток", "${medicine.quantity} ${medicine.unit}", highlight = true, isDarkTheme = isDarkTheme)
                if (medicine.tags.isNotEmpty()) {
                    KeyValueRow("Категории", medicine.tags.joinToString(", "))
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "Как принимать",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (isDarkTheme) AmberPrimary else ObsidianInk
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = medicine.dosageNote.ifBlank { "Заметка по дозировке не указана" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // PRO: Учёт вскрытой упаковки (капли, сиропы, спреи)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Срок после вскрытия",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(shape = RoundedCornerShape(8.dp), color = AmberPrimary) {
                        Text(
                            text = "PRO",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = ObsidianInk
                        )
                    }
                }

                if (!isPro) {
                    Text(
                        text = "Отмечайте дату открытия капель, сиропов и спреев, чтобы следить за укороченным сроком годности.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    if (medicine.openedEpochDay != null && medicine.shelfLifeAfterOpenDays != null) {
                        val openDateStr = LocalDate.ofEpochDay(medicine.openedEpochDay).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
                        Text(
                            text = "Вскрыто $openDateStr • Срок после открытия: ${medicine.shelfLifeAfterOpenDays} дн.",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(14, 30, 90).forEach { daysOpt ->
                            val active = selectedOpenDays == daysOpt
                            Surface(
                                onClick = { selectedOpenDays = daysOpt },
                                shape = RoundedCornerShape(10.dp),
                                color = if (active) AmberPrimary else MaterialTheme.colorScheme.surface
                            ) {
                                Text(
                                    text = "$daysOpt дн.",
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { onMarkOpened(selectedOpenDays) },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text("Вскрыто сегодня", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // PRO: Поиск аналогов по составу
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.CompareArrows,
                            contentDescription = null,
                            tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Аналоги по составу",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = AmberPrimary
                    ) {
                        Text(
                            text = "PRO",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = ObsidianInk
                        )
                    }
                }

                if (!isPro) {
                    Text(
                        text = "Доступно в PRO: показывает аналоги из ваших аптечек и подбирает полные заменители по действующему веществу.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onOpenPro,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Открыть PRO")
                    }
                } else {
                    if (localAnalogs.isNotEmpty()) {
                        Text(
                            text = "Уже есть у вас дома:",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDarkTheme) AmberPrimary else AmberTextLightMode
                        )
                        localAnalogs.forEach { localItem ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .clickable { onSelectLocalAnalog(localItem) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = localItem.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Аптечка «${localItem.kitName}» • ${localItem.formattedExpiry}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "${localItem.quantity} ${localItem.unit}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    if (aiAnalogs.isNotEmpty()) {
                        Text(
                            text = "Аптечные аналоги:",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDarkTheme) AmberPrimary else AmberTextLightMode
                        )
                        aiAnalogs.forEach { analog ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = analog.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = analog.type,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                if (analog.note.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = analog.note,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    analogsError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isLoadingAnalogs = true
                                analogsError = null
                                when (val res = GigaChatVisionService.findAnalogs(medicine.name, medicine.activeSubstance)) {
                                    is AnalogsResult.Success -> aiAnalogs = res.data.analogs
                                    is AnalogsResult.Error -> analogsError = res.message
                                }
                                isLoadingAnalogs = false
                            }
                        },
                        enabled = !isLoadingAnalogs,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isLoadingAnalogs) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Подбираем аналоги...")
                        } else {
                            Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (aiAnalogs.isEmpty()) "Подобрать аптечные аналоги" else "Обновить список аналогов")
                        }
                    }
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Самолечение может быть опасным. Информация о приёме и аналогах носит справочный характер — если вы не уверены в выборе препарата, проконсультируйтесь со специалистом.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Изменить остаток", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(onClick = { onChangeQty(-1) }) {
                    Icon(Icons.Rounded.Remove, contentDescription = "Уменьшить")
                }
                Text(
                    text = "${medicine.quantity} ${medicine.unit}",
                    modifier = Modifier.padding(horizontal = 14.dp),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                FilledTonalIconButton(onClick = { onChangeQty(1) }) {
                    Icon(Icons.Rounded.Add, contentDescription = "Увеличить")
                }
            }
        }

        Button(
            onClick = onOpenCourseSetup,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = AmberPrimary,
                contentColor = ObsidianInk
            )
        ) {
            Icon(Icons.Rounded.Schedule, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Назначить курс приёма", fontWeight = FontWeight.Bold)
        }

        TextButton(
            onClick = onDelete,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) {
            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Spacer(modifier = Modifier.width(6.dp))
            Text("Удалить из аптечки", color = MaterialTheme.colorScheme.error)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CourseSetupSheet(
    medicine: Medicine,
    isPro: Boolean,
    isDarkTheme: Boolean,
    onDismiss: () -> Unit,
    onSaveCourse: (List<IntakeItem>) -> Unit
) {
    var timesPerDay by remember { mutableIntStateOf(2) }
    var timeSlots by remember { mutableStateOf(listOf("09:00", "21:00")) }
    var editingSlotIndex by remember { mutableStateOf<Int?>(null) }

    var doseText by remember { mutableStateOf("1 ${medicine.unit}") }
    var durationDays by remember { mutableIntStateOf(7) }
    var courseNote by remember {
        mutableStateOf(medicine.dosageNote.ifBlank { "После еды, запивая водой" })
    }

    // PRO: Умный расчёт потребности в препарате на весь курс
    val doseNumber = Regex("""\d+(\.\d+)?""").find(doseText)?.value?.toDoubleOrNull() ?: 1.0
    val neededForCourse = if (durationDays > 0) {
        kotlin.math.ceil(doseNumber * timesPerDay * durationDays).toInt()
    } else {
        kotlin.math.ceil(doseNumber * timesPerDay * 30).toInt()
    }
    val missingStock = (neededForCourse - medicine.quantity).coerceAtLeast(0)

    fun updateFrequency(newCount: Int) {
        timesPerDay = newCount
        timeSlots = when (newCount) {
            1 -> listOf("09:00")
            2 -> listOf("09:00", "21:00")
            3 -> listOf("09:00", "14:00", "21:00")
            else -> listOf("08:00", "12:30", "17:00", "21:30")
        }
    }

    editingSlotIndex?.let { idx ->
        val currentParts = timeSlots.getOrElse(idx) { "09:00" }.split(":")
        val initHour = currentParts.getOrNull(0)?.toIntOrNull() ?: 9
        val initMinute = currentParts.getOrNull(1)?.toIntOrNull() ?: 0
        val pickerState = rememberTimePickerState(
            initialHour = initHour,
            initialMinute = initMinute,
            is24Hour = true
        )

        AlertDialog(
            onDismissRequest = { editingSlotIndex = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Время приёма №${idx + 1}", fontWeight = FontWeight.Bold) },
            text = {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TimePicker(state = pickerState)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val formatted = String.format(Locale.US, "%02d:%02d", pickerState.hour, pickerState.minute)
                        timeSlots = timeSlots.mapIndexed { i, old -> if (i == idx) formatted else old }.sorted()
                        editingSlotIndex = null
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberPrimary,
                        contentColor = ObsidianInk
                    )
                ) {
                    Text("Готово", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingSlotIndex = null }) {
                    Text(
                        text = "Отмена",
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Настройка курса",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = medicine.name,
            style = MaterialTheme.typography.titleMedium,
            color = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
            fontWeight = FontWeight.Bold
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Сколько раз в день принимать",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 3, 4).forEach { count ->
                    val active = timesPerDay == count
                    Surface(
                        onClick = { updateFrequency(count) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = if (count == 1) "1 раз" else "$count раза",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Время приёма (нажми для выбора)",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                timeSlots.forEachIndexed { index, timeStr ->
                    Surface(
                        onClick = { editingSlotIndex = index },
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.AccessTime,
                                null,
                                tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Приём ${index + 1}: $timeStr",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Дозировка на один приём",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("0.5 ${medicine.unit}", "1 ${medicine.unit}", "2 ${medicine.unit}").forEach { preset ->
                    val active = doseText == preset
                    Surface(
                        onClick = { doseText = preset },
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = preset,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            OutlinedTextField(
                value = doseText,
                onValueChange = { doseText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Разовая доза") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Продолжительность курса",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf(5, 7, 10, 14, 30, 0)) { daysOption ->
                    val active = durationDays == daysOption
                    Surface(
                        onClick = { durationDays = daysOption },
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = if (daysOption == 0) "Постоянно" else "$daysOption дн.",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            if (durationDays > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "До ${LocalDate.now().plusDays(durationDays.toLong() - 1).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalIconButton(
                            onClick = { if (durationDays > 1) durationDays -= 1 },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = null)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        FilledTonalIconButton(
                            onClick = { durationDays += 1 },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                        }
                    }
                }
            }
        }

        if (isPro) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            ) {
                Text(
                    text = if (missingStock > 0) {
                        "PRO-расчёт: нужно $neededForCourse ${medicine.unit}, в наличии ${medicine.quantity} ${medicine.unit}. Не хватает ~$missingStock ${medicine.unit}."
                    } else {
                        "PRO-расчёт: нужно $neededForCourse ${medicine.unit} — текущего остатка (${medicine.quantity} ${medicine.unit}) хватает."
                    },
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (missingStock > 0) {
                        if (isDarkTheme) AmberPrimary else AmberTextLightMode
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = if (missingStock > 0) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }

        OutlinedTextField(
            value = courseNote,
            onValueChange = { courseNote = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Комментарий к приёму") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Отмена")
            }
            Button(
                onClick = {
                    val today = LocalDate.now().toEpochDay()
                    val cleanDose = doseText.trim().ifBlank { "1 ${medicine.unit}" }
                    val items = timeSlots.map { slot ->
                        val hour = slot.substringBefore(":").toIntOrNull() ?: 9
                        val periodLabel = when {
                            hour < 12 -> "Утро"
                            hour < 18 -> "День"
                            else -> "Вечер"
                        }
                        IntakeItem(
                            medicineId = medicine.id,
                            medicineName = medicine.name,
                            dosageNote = courseNote.trim().ifBlank { "По схеме" },
                            doseText = cleanDose,
                            period = periodLabel,
                            timeText = slot,
                            startEpochDay = today,
                            durationDays = durationDays,
                            lastTakenEpochDay = 0L,
                            taken = false
                        )
                    }
                    onSaveCourse(items)
                },
                modifier = Modifier
                    .weight(1.4f)
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberPrimary,
                    contentColor = ObsidianInk
                )
            ) {
                Text("Запустить курс", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun IntakeScreen(
    items: List<IntakeItem>,
    logs: List<IntakeLogEntry>,
    isPro: Boolean,
    isDarkTheme: Boolean,
    onOpenPro: () -> Unit,
    onOpenPrescriptionScanner: () -> Unit,
    onExportPdfReport: () -> Unit,
    onToggleTaken: (IntakeItem) -> Unit,
    onDeleteIntake: (IntakeItem) -> Unit
) {
    val scope = rememberCoroutineScope()
    var selectedTabIdx by remember { mutableIntStateOf(1) }
    val offsetDays = selectedTabIdx - 1

    var isCheckingCompat by remember { mutableStateOf(false) }
    var compatReport by remember { mutableStateOf<CompatibilityReport?>(null) }
    var compatError by remember { mutableStateOf<String?>(null) }

    val today = remember { LocalDate.now() }
    val targetDate = remember(offsetDays) { today.plusDays(offsetDays.toLong()) }
    val targetEpochDay = targetDate.toEpochDay()
    val todayEpochDay = today.toEpochDay()

    val todayActiveItems = remember(items, todayEpochDay) {
        items.filter { it.isActiveOn(todayEpochDay) }.sortedBy { it.timeText }
    }
    val dayActiveItems = remember(items, targetEpochDay) {
        items.filter { it.isActiveOn(targetEpochDay) }.sortedBy { it.timeText }
    }

    val completedToday = todayActiveItems.count { it.isTakenOn(todayEpochDay) }
    val totalToday = todayActiveItems.size
    val progressPercent = if (totalToday > 0) (completedToday * 100) / totalToday else 0

    val nextDose = remember(todayActiveItems, todayEpochDay) {
        val nowTime = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        todayActiveItems.firstOrNull { !it.isTakenOn(todayEpochDay) && it.timeText >= nowTime }
            ?: todayActiveItems.firstOrNull { !it.isTakenOn(todayEpochDay) }
    }

    val activeCourses = remember(todayActiveItems, todayEpochDay) {
        todayActiveItems
            .groupBy { "${it.medicineName}_${it.startEpochDay}_${it.durationDays}" }
            .values
            .map { group ->
                val first = group.first()
                CourseSummary(
                    title = first.medicineName,
                    doseText = first.doseText,
                    timesPerDay = group.size,
                    currentDay = first.currentCourseDay(todayEpochDay),
                    durationDays = first.durationDays
                )
            }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Приём",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = targetDate.format(DateTimeFormatter.ofPattern("d MMMM, EEEE", Locale("ru"))),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        onClick = onOpenPrescriptionScanner,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                        modifier = Modifier.height(38.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Rounded.DocumentScanner, null, tint = if (isDarkTheme) AmberPrimary else ObsidianInk, modifier = Modifier.size(16.dp))
                            Text("Рецепт", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Surface(
                        onClick = {
                            if (isPro) onExportPdfReport() else onOpenPro()
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = AmberPrimary,
                        modifier = Modifier.height(38.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Rounded.PictureAsPdf, null, tint = ObsidianInk, modifier = Modifier.size(16.dp))
                            Text("PDF", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = ObsidianInk)
                        }
                    }
                }
            }
        }

        item {
            AmberHeroProgressCard(
                eyebrow = "ДАШБОРД ПРИЁМА",
                title = if (totalToday == 0) {
                    "Нет приёмов"
                } else {
                    "$completedToday из $totalToday выполнено"
                },
                subtitle = when {
                    totalToday == 0 -> "Выбери препарат в аптечке или отсканируй лист назначений"
                    nextDose != null -> "Ближайший в ${nextDose.timeText} • ${nextDose.medicineName} (${nextDose.doseText})"
                    else -> "Все лекарства на сегодня приняты"
                },
                percent = progressPercent
            )
        }

        // PRO: Проверка совместимости и дублей курсов
        if (activeCourses.size >= 2) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Совместимость курсов",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(shape = RoundedCornerShape(8.dp), color = AmberPrimary) {
                                Text(
                                    text = "PRO",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = ObsidianInk
                                )
                            }
                        }

                        compatReport?.let { rep ->
                            Text(rep.summary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            rep.warnings.forEach { w ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                        .padding(10.dp)
                                ) {
                                    Text(w.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                    Text(w.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }

                        compatError?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }

                        OutlinedButton(
                            onClick = {
                                if (!isPro) {
                                    onOpenPro()
                                } else {
                                    scope.launch {
                                        isCheckingCompat = true
                                        compatError = null
                                        val payload = activeCourses.map { Triple(it.title, it.doseText, it.timesPerDay) }
                                        when (val res = GigaChatVisionService.checkCompatibility(payload)) {
                                            is CompatibilityResult.Success -> compatReport = res.report
                                            is CompatibilityResult.Error -> compatError = res.message
                                        }
                                        isCheckingCompat = false
                                    }
                                }
                            },
                            enabled = !isCheckingCompat,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (isCheckingCompat) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Проверяем...")
                            } else {
                                Text(if (isPro) "Проверить пересечения курсов" else "Открыть проверку в PRO")
                            }
                        }
                    }
                }
            }
        }

        if (activeCourses.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Активные курсы (${activeCourses.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(activeCourses) { course ->
                            val coursePercent = if (course.durationDays > 0) {
                                ((course.currentDay * 100) / course.durationDays).coerceIn(0, 100)
                            } else {
                                100
                            }
                            val animatedCourseRing by animateFloatAsState(
                                targetValue = coursePercent / 100f,
                                animationSpec = tween(durationMillis = 500, easing = FastOutSlowInEasing),
                                label = "courseRing"
                            )
                            Surface(
                                modifier = Modifier.width(235.dp),
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = course.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                progress = animatedCourseRing,
                                                modifier = Modifier.fillMaxSize(),
                                                strokeWidth = 2.5.dp,
                                                color = AmberPrimary,
                                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                                            )
                                            Text(
                                                text = if (course.durationDays > 0) "$coursePercent%" else "∞",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    Divider(
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                    )
                                    KeyValueRow("Разовая доза", course.doseText)
                                    KeyValueRow("Режим", "${course.timesPerDay} р/день")
                                    KeyValueRow(
                                        "Прогресс",
                                        if (course.durationDays > 0) "День ${course.currentDay} из ${course.durationDays}" else "Постоянно"
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            UnderlineTabRow(
                tabs = listOf("Вчера", "Сегодня", "Завтра"),
                selectedIndex = selectedTabIdx,
                onSelect = { selectedTabIdx = it }
            )
        }

        if (dayActiveItems.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("На этот день приёмов нет", fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Открой любое лекарство в аптечке и нажми «Назначить курс приёма»",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(dayActiveItems, key = { it.id }) { item ->
                val isToday = offsetDays == 0
                val isTaken = if (isToday) item.isTakenOn(todayEpochDay) else (offsetDays < 0)

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${item.timeText} • ${item.period} • ${item.doseText}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = item.medicineName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = item.dosageNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (isToday) {
                            Surface(
                                onClick = { onToggleTaken(item) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isTaken) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (isTaken) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (isTaken) ObsidianInk else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isTaken) "Принято" else "Выпить",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isTaken) ObsidianInk else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = if (offsetDays > 0) "По плану" else "Завершён",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        IconButton(onClick = { onDeleteIntake(item) }) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Убрать",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // PRO: Журнал отметок приёма
        if (isPro && logs.isNotEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Журнал приёма (для отчёта врачу)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        logs.take(5).forEach { log ->
                            Text(
                                text = "${log.timestampText} • ${log.medicineName} (${log.doseText})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class CourseSummary(
    val title: String,
    val doseText: String,
    val timesPerDay: Int,
    val currentDay: Int,
    val durationDays: Int
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddMedicineSheet(
    targetKitName: String,
    existingMedicines: List<Medicine>,
    deviceId: String,
    isPro: Boolean,
    isDarkTheme: Boolean,
    freeScansLeft: Int,
    onAiScanConsumed: () -> Unit,
    onOpenProTab: () -> Unit,
    onSave: (Medicine) -> Unit
) {
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf("") }
    var activeSubstance by remember { mutableStateOf("") }
    var nameManuallyEdited by remember { mutableStateOf(false) }
    var nameResolvedFromDb by remember { mutableStateOf(false) }
    var dosageNote by remember { mutableStateOf("") }
    var quantityText by remember { mutableStateOf("10") }
    var unit by remember { mutableStateOf("таб.") }
    var expiryDate by remember { mutableStateOf(LocalDate.now().plusMonths(12)) }
    var expiryDetected by remember { mutableStateOf(false) }
    var photoPath by remember { mutableStateOf<String?>(null) }
    var wasSaved by remember { mutableStateOf(false) }
    var barcode by remember { mutableStateOf("") }
    var hasScannedData by remember { mutableStateOf(false) }

    var isAiAnalyzing by remember { mutableStateOf(false) }
    var aiStatusMessage by remember { mutableStateOf<String?>(null) }

    val availableUnits = listOf("таб.", "капс.", "шт.", "мл", "пак.")
    val availableTags = listOf("Боль", "Температура", "Простуда", "ЖКТ", "Аллергия")
    var selectedTags by remember { mutableStateOf(setOf<String>()) }

    val canUseAi = isPro || freeScansLeft > 0

    DisposableEffect(Unit) {
        onDispose {
            if (!wasSaved) {
                photoPath?.let { path -> runCatching { File(path).delete() } }
            }
        }
    }

    fun runAiRecognition(path: String, skipCache: Boolean = false) {
        if (!canUseAi) {
            aiStatusMessage = "Бесплатные ИИ-сканы закончились. Введи данные вручную или открой PRO"
            return
        }
        scope.launch {
            isAiAnalyzing = true
            aiStatusMessage = "ИИ изучает упаковку..."
            when (
                val res = GigaChatVisionService.analyzeMedicinePhoto(
                    photoPath = path,
                    barcode = barcode,
                    deviceId = deviceId,
                    skipCache = skipCache
                )
            ) {
                is GigaChatResult.Success -> {
                    val data = res.data
                    if (!data.fromCache) {
                        onAiScanConsumed()
                    }
                    name = data.name
                    nameResolvedFromDb = true
                    if (data.activeSubstance.isNotBlank()) activeSubstance = data.activeSubstance
                    if (data.dosageNote.isNotBlank()) dosageNote = data.dosageNote
                    if (data.expiryYear != null && data.expiryMonth != null) {
                        runCatching {
                            YearMonth.of(data.expiryYear, data.expiryMonth).atEndOfMonth()
                        }.getOrNull()?.let {
                            expiryDate = it
                            expiryDetected = true
                        }
                    }
                    if (data.quantity != null) quantityText = data.quantity.toString()
                    if (data.unit.isNotBlank()) unit = data.unit
                    if (data.tags.isNotEmpty()) selectedTags = data.tags.toSet()

                    aiStatusMessage = if (data.fromCache) {
                        "Найдено в общей базе ✓ (попытка не списана)"
                    } else {
                        "Упаковка распознана ✓"
                    }
                }
                is GigaChatResult.Error -> {
                    aiStatusMessage = res.message
                }
            }
            isAiAnalyzing = false
        }
    }

    LaunchedEffect(barcode) {
        if (barcode.isBlank() || isAiAnalyzing || nameResolvedFromDb) return@LaunchedEffect

        val knownLocal = existingMedicines.firstOrNull { it.barcode == barcode }
        if (knownLocal != null) {
            if (!nameManuallyEdited) {
                name = knownLocal.name
                nameResolvedFromDb = true
            }
            if (activeSubstance.isBlank()) activeSubstance = knownLocal.activeSubstance
            if (dosageNote.isBlank()) dosageNote = knownLocal.dosageNote
            if (selectedTags.isEmpty()) selectedTags = knownLocal.tags.toSet()
            return@LaunchedEffect
        }

        val remote = BarcodeLookupService.lookupByBarcode(barcode)
        if (remote != null && !nameManuallyEdited && !nameResolvedFromDb && !isAiAnalyzing) {
            name = remote.title
            nameResolvedFromDb = true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Добавление в аптечку «$targetKitName»",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        CameraScannerSection(
            hasScannedData = hasScannedData || nameResolvedFromDb,
            photoSaved = photoPath != null,
            onScanResult = { result ->
                hasScannedData = true
                if (result.barcode != null && barcode.isBlank()) {
                    barcode = result.barcode
                }
                if (result.detectedExpiryDate != null && !expiryDetected) {
                    expiryDate = result.detectedExpiryDate
                    expiryDetected = true
                }
            },
            onPhotoCaptured = { savedPath ->
                photoPath?.takeIf { it != savedPath }?.let { old ->
                    runCatching { File(old).delete() }
                }
                photoPath = savedPath
                runAiRecognition(savedPath)
            }
        )

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(enabled = !canUseAi, onClick = onOpenProTab),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isAiAnalyzing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = AmberPrimary
                    )
                } else {
                    Icon(
                        Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = if (isDarkTheme) AmberPrimary else AmberTextLightMode,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = aiStatusMessage ?: if (isPro) {
                        "Сфоткай пачку — ИИ заполнит карточку (PRO безлимит)"
                    } else if (freeScansLeft > 0) {
                        "Сфоткай пачку для автозаполнения (осталось $freeScansLeft из $FREE_AI_SCANS_LIMIT)"
                    } else {
                        "Бесплатные ИИ-сканы исчерпаны • Открыть PRO →"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                if (!isAiAnalyzing && photoPath != null && canUseAi) {
                    IconButton(
                        onClick = { photoPath?.let { runAiRecognition(it, skipCache = true) } },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Перераспознать", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                nameManuallyEdited = it.isNotBlank()
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Название лекарства") },
            trailingIcon = {
                if (name.isNotBlank()) {
                    IconButton(onClick = {
                        name = ""
                        nameManuallyEdited = false
                        nameResolvedFromDb = false
                    }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Очистить")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp)
        )

        OutlinedTextField(
            value = dosageNote,
            onValueChange = { dosageNote = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Как принимать") },
            placeholder = { Text("Например: По 1 таб. 2 раза в день после еды") },
            shape = RoundedCornerShape(14.dp)
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(availableUnits) { itemUnit ->
                val active = unit == itemUnit
                Surface(
                    onClick = { unit = itemUnit },
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = itemUnit,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            OutlinedTextField(
                value = quantityText,
                onValueChange = { quantityText = it.filter { ch -> ch.isDigit() } },
                modifier = Modifier.weight(0.85f),
                label = { Text("Остаток ($unit)") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )
            Column(modifier = Modifier.weight(1.15f)) {
                OutlinedTextField(
                    value = expiryDate.format(DateTimeFormatter.ofPattern("MM.yyyy")),
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Годен до") },
                    leadingIcon = {
                        IconButton(onClick = {
                            expiryDate = expiryDate.minusMonths(1)
                            expiryDetected = true
                        }) {
                            Icon(Icons.Rounded.Remove, contentDescription = "Минус 1 месяц")
                        }
                    },
                    trailingIcon = {
                        IconButton(onClick = {
                            expiryDate = expiryDate.plusMonths(1)
                            expiryDetected = true
                        }) {
                            Icon(Icons.Rounded.Add, contentDescription = "Плюс 1 месяц")
                        }
                    },
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (expiryDetected) "✓ Срок подтверждён" else "Проверь дату на торце пачки",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (expiryDetected) {
                        if (isDarkTheme) AmberPrimary else AmberTextLightMode
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(start = 6.dp)
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            availableTags.forEach { tag ->
                val active = tag in selectedTags
                Surface(
                    onClick = {
                        selectedTags = if (active) selectedTags - tag else selectedTags + tag
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = tag,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) ObsidianInk else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Button(
            onClick = {
                if (name.isNotBlank()) {
                    wasSaved = true
                    onSave(
                        Medicine(
                            name = name.trim(),
                            activeSubstance = activeSubstance.trim(),
                            dosageNote = dosageNote.trim(),
                            quantity = quantityText.toIntOrNull() ?: 1,
                            unit = unit,
                            expiryEpochDay = expiryDate.toEpochDay(),
                            tagsCsv = selectedTags.joinToString(", "),
                            photoPath = photoPath,
                            barcode = barcode,
                            kitName = targetKitName
                        )
                    )
                }
            },
            enabled = name.isNotBlank() && !isAiAnalyzing,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = AmberPrimary,
                contentColor = ObsidianInk
            )
        ) {
            Text("Сохранить в «$targetKitName»", fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProAndSettingsScreen(
    isPro: Boolean,
    isDarkTheme: Boolean,
    kits: List<String>,
    activeKit: String,
    shoppingCount: Int,
    onOpenShoppingList: () -> Unit,
    onSelectKitAndOpen: (String) -> Unit,
    onAddKitClick: () -> Unit,
    onDeleteKit: (String) -> Unit,
    freeScansLeft: Int,
    notificationsEnabled: Boolean,
    onToggleNotifications: (Boolean) -> Unit,
    themeMode: String,
    onThemeModeChange: (String) -> Unit,
    onTogglePro: () -> Unit
) {
    var showPaywallNotice by remember { mutableStateOf(false) }

    if (showPaywallNotice) {
        AlertDialog(
            onDismissRequest = { showPaywallNotice = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Аптечка PRO", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Оплата через RuStore Pay подключается при финальной публикации. " +
                        "Для проверки всех функций PRO нажми «Активировать демо-PRO»."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onTogglePro()
                        showPaywallNotice = false
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberPrimary,
                        contentColor = ObsidianInk
                    )
                ) {
                    Text("Активировать демо-PRO", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPaywallNotice = false }) {
                    Text(
                        text = "Закрыть",
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "Профиль и PRO",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = AmberPrimary
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (isPro) "Аптечка PRO активна ✓" else "Аптечка PRO навсегда",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = ObsidianInk,
                        modifier = Modifier.combinedClickable(
                            onClick = {},
                            onLongClick = onTogglePro
                        )
                    )
                    Text(
                        text = "• Безлимитное ИИ-распознавание лекарств и рецептов\n" +
                            "• Неограниченное число аптечек (Дом, Дача, Машина)\n" +
                            "• Проверка совместимости курсов и авто-дозаказ\n" +
                            "• Аналоги по составу, учёт вскрытых форм и PDF-отчёт",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ObsidianInk.copy(alpha = 0.85f)
                    )
                    if (!isPro) {
                        Text(
                            text = "Бесплатных ИИ-сканов осталось: $freeScansLeft из $FREE_AI_SCANS_LIMIT",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = ObsidianInk
                        )
                    }
                    Button(
                        onClick = { if (!isPro) showPaywallNotice = true },
                        enabled = !isPro,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ObsidianInk,
                            contentColor = AmberPrimary,
                            disabledContainerColor = ObsidianInk.copy(alpha = 0.88f),
                            disabledContentColor = AmberPrimary
                        )
                    ) {
                        Text(
                            text = if (isPro) "Все PRO-функции открыты" else "Открыть PRO навсегда — 349 ₽",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable {
                        if (isPro) onOpenShoppingList() else showPaywallNotice = true
                    },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.ShoppingCart,
                            contentDescription = null,
                            tint = if (isDarkTheme) AmberPrimary else ObsidianInk
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Авто-список покупок", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (isPro) {
                                "Позиций к пополнению: $shoppingCount • Нажми, чтобы открыть"
                            } else {
                                "Доступно в Аптечка PRO"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Мои аптечки (${kits.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            onClick = onAddKitClick,
                            shape = RoundedCornerShape(10.dp),
                            color = AmberPrimary,
                            modifier = Modifier.height(32.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Rounded.Add, null, tint = ObsidianInk, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "Добавить",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = ObsidianInk
                                )
                            }
                        }
                    }

                    kits.forEach { kit ->
                        val isCurrent = kit.equals(activeKit, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isCurrent) {
                                        AmberPrimary.copy(alpha = if (isDarkTheme) 0.16f else 0.28f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                    }
                                )
                                .clickable { onSelectKitAndOpen(kit) }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Inventory2,
                                contentDescription = null,
                                tint = if (isDarkTheme) AmberPrimary else ObsidianInk,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = kit,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (isCurrent) {
                                Text(
                                    text = "Активна",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isDarkTheme) AmberPrimary else AmberTextLightMode
                                )
                            }
                            if (kit != "Дом") {
                                Spacer(modifier = Modifier.width(6.dp))
                                IconButton(
                                    onClick = { onDeleteKit(kit) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Удалить аптечку",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Оформление", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemeOptionPill(
                            label = "Тёмная",
                            icon = Icons.Rounded.DarkMode,
                            selected = themeMode == "dark",
                            onClick = { onThemeModeChange("dark") },
                            modifier = Modifier.weight(1f)
                        )
                        ThemeOptionPill(
                            label = "Светлая",
                            icon = Icons.Rounded.LightMode,
                            selected = themeMode == "light",
                            onClick = { onThemeModeChange("light") },
                            modifier = Modifier.weight(1f)
                        )
                        ThemeOptionPill(
                            label = "Система",
                            icon = Icons.Rounded.SettingsBrightness,
                            selected = themeMode == "system",
                            onClick = { onThemeModeChange("system") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = if (isDarkTheme) AmberPrimary else ObsidianInk
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Контроль сроков годности", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Напоминать за 30 дней до истечения срока",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = notificationsEnabled,
                        onCheckedChange = onToggleNotifications
                    )
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (!isDarkTheme) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = if (isDarkTheme) AmberPrimary else ObsidianInk
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Угостить автора кофе", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Добровольный донат на развитие приложения",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
            Text(
                text = "Приложение предназначено для домашнего учёта лекарств и напоминаний. Самолечение опасно — перед приёмом или заменой препаратов проконсультируйтесь со специалистом.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun ThemeOptionPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg by animateColorAsState(
        targetValue = if (selected) AmberPrimary else MaterialTheme.colorScheme.surfaceVariant,
        animationSpec = tween(220),
        label = "themePillBg"
    )
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = bg
    ) {
        Row(
            modifier = Modifier.padding(vertical = 11.dp, horizontal = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) ObsidianInk else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) ObsidianInk else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private tailrec fun Context.findLifecycleOwner(): LifecycleOwner? = when (this) {
    is LifecycleOwner -> this
    is ContextWrapper -> baseContext.findLifecycleOwner()
    else -> null
}

@Composable
private fun QuickPhotoCaptureDialog(
    onDismiss: () -> Unit,
    onCaptured: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = remember(context) { context.findLifecycleOwner() }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { cameraProviderRef?.unbindAll() }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Фото упаковки",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(ObsidianInk)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            val previewView = PreviewView(ctx).apply {
                                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                scaleType = PreviewView.ScaleType.FILL_CENTER
                            }
                            val future = ProcessCameraProvider.getInstance(ctx)
                            future.addListener({
                                val provider = future.get()
                                cameraProviderRef = provider
                                val preview = Preview.Builder().build().also {
                                    it.setSurfaceProvider(previewView.surfaceProvider)
                                }
                                val capture = ImageCapture.Builder()
                                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                                    .build()
                                imageCapture = capture
                                val owner = lifecycleOwner ?: ctx.findLifecycleOwner()
                                if (owner != null) {
                                    runCatching {
                                        provider.unbindAll()
                                        provider.bindToLifecycle(
                                            owner,
                                            CameraSelector.DEFAULT_BACK_CAMERA,
                                            preview,
                                            capture
                                        )
                                    }
                                }
                            }, ContextCompat.getMainExecutor(ctx))
                            previewView
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Отмена")
                    }
                    Button(
                        onClick = {
                            val capture = imageCapture ?: return@Button
                            captureMedicinePhoto(
                                context = context,
                                imageCapture = capture,
                                onSaved = onCaptured,
                                onError = { onDismiss() }
                            )
                        },
                        modifier = Modifier.weight(1.3f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AmberPrimary,
                            contentColor = ObsidianInk
                        )
                    ) {
                        Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Снять фото", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

private suspend fun copyUriToPhotosDir(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        val photosDir = File(context.filesDir, "photos").apply {
            if (!exists()) mkdirs()
        }
        val targetFile = File(photosDir, "med_${System.currentTimeMillis()}.jpg")
        context.contentResolver.openInputStream(uri)?.use { input ->
            targetFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        if (targetFile.exists() && targetFile.length() > 0L) targetFile.absolutePath else null
    }.getOrNull()
}
