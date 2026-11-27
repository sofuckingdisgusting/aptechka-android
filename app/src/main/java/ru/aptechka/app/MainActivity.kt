package ru.aptechka.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.aptechka.app.data.AppDatabase
import ru.aptechka.app.model.*
import ru.aptechka.app.scanner.BarcodeLookupService
import ru.aptechka.app.scanner.CameraScannerSection
import ru.aptechka.app.scanner.GigaChatResult
import ru.aptechka.app.scanner.GigaChatVisionService
import ru.aptechka.app.scanner.captureMedicinePhoto
import ru.aptechka.app.ui.theme.*
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private const val FREE_AI_SCANS_LIMIT = 5

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val prefs = remember { getSharedPreferences("aptechka_prefs", Context.MODE_PRIVATE) }
            var themeMode by remember {
                mutableStateOf(prefs.getString("theme_mode", "system") ?: "system")
            }
            val systemDark = isSystemInDarkTheme()
            val isDark = when (themeMode) {
                "light" -> false
                "dark" -> true
                else -> systemDark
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

@OptIn(ExperimentalMaterial3Api::class)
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
    val scope = rememberCoroutineScope()

    val deviceId = remember {
        prefs.getString("device_uuid", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("device_uuid", it).apply()
        }
    }

    val medicines by medicineDao.getAllMedicines().collectAsState(initial = emptyList())
    val intakeItems by intakeDao.getAllIntake().collectAsState(initial = emptyList())

    var isPro by remember { mutableStateOf(prefs.getBoolean("is_pro", false)) }
    var aiScansUsed by remember { mutableIntStateOf(prefs.getInt("ai_scans_used", 0)) }
    var notificationsEnabled by remember {
        mutableStateOf(prefs.getBoolean("expiry_notifications_enabled", true))
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && medicines.isNotEmpty()) {
            ExpiryNotificationHelper.checkAndNotifyExpiringMedicines(context, medicines)
        }
    }

    LaunchedEffect(Unit) {
        if (!prefs.getBoolean("db_seeded_v3", false)) {
            if (medicines.isEmpty()) {
                medicineDao.insertAll(sampleMedicines())
            }
            if (intakeItems.isEmpty()) {
                intakeDao.insertAll(sampleIntakeItems())
            }
            prefs.edit().putBoolean("db_seeded_v3", true).apply()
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

    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddSheet by remember { mutableStateOf(false) }
    var selectedMedicineId by remember { mutableStateOf<Long?>(null) }
    var courseTargetMedicine by remember { mutableStateOf<Medicine?>(null) }

    val selectedMedicine = remember(medicines, selectedMedicineId) {
        medicines.find { it.id == selectedMedicineId }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.MedicalServices, contentDescription = null) },
                    label = { Text("Аптечка") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer
                    )
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.Schedule, contentDescription = null) },
                    label = { Text("Приём") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer
                    )
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.WorkspacePremium, contentDescription = null) },
                    label = { Text("Семья и PRO") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer
                    )
                )
            }
        },
        floatingActionButton = {
            if (selectedTab == 0) {
                ExtendedFloatingActionButton(
                    onClick = { showAddSheet = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = RoundedCornerShape(20.dp),
                    icon = { Icon(Icons.Rounded.QrCodeScanner, contentDescription = null) },
                    text = { Text("Сканировать", fontWeight = FontWeight.SemiBold) }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (selectedTab) {
                0 -> KitScreen(
                    medicines = medicines,
                    isDarkTheme = isDarkTheme,
                    onDecrement = { id ->
                        scope.launch { medicineDao.changeQuantity(id, -1) }
                    },
                    onOpenDetails = { selectedMedicineId = it.id }
                )
                1 -> IntakeScreen(
                    items = intakeItems,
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

    selectedMedicine?.let { current ->
        ModalBottomSheet(
            onDismissRequest = { selectedMedicineId = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            MedicineDetailsSheet(
                medicine = current,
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
                onDismiss = { courseTargetMedicine = null },
                onSaveCourse = { generatedItems ->
                    scope.launch {
                        intakeDao.insertAll(generatedItems)
                        courseTargetMedicine = null
                        selectedTab = 1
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
                existingMedicines = medicines,
                deviceId = deviceId,
                isPro = isPro,
                freeScansLeft = (FREE_AI_SCANS_LIMIT - aiScansUsed).coerceAtLeast(0),
                onAiScanConsumed = {
                    if (!isPro) {
                        aiScansUsed += 1
                        prefs.edit().putInt("ai_scans_used", aiScansUsed).apply()
                    }
                },
                onOpenProTab = {
                    showAddSheet = false
                    selectedTab = 2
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

@Composable
fun KitScreen(
    medicines: List<Medicine>,
    isDarkTheme: Boolean,
    onDecrement: (Long) -> Unit,
    onOpenDetails: (Medicine) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("Все") }
    val filters = listOf("Все", "Скоро истекает", "Просрочено", "Боль", "Температура", "Простуда", "ЖКТ", "Аллергия")

    val filteredMedicines = remember(medicines, searchQuery, selectedFilter) {
        medicines.filter { med ->
            val matchesQuery = searchQuery.isBlank() ||
                med.name.contains(searchQuery, ignoreCase = true) ||
                med.activeSubstance.contains(searchQuery, ignoreCase = true) ||
                med.dosageNote.contains(searchQuery, ignoreCase = true) ||
                med.tags.any { it.contains(searchQuery, ignoreCase = true) }

            val matchesFilter = when (selectedFilter) {
                "Все" -> true
                "Скоро истекает" -> med.expiryStatus == ExpiryStatus.EXPIRING_SOON
                "Просрочено" -> med.expiryStatus == ExpiryStatus.EXPIRED
                else -> med.tags.any { it.equals(selectedFilter, ignoreCase = true) }
            }
            matchesQuery && matchesFilter
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Домашняя аптечка",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Позиций в наличии: ${medicines.size}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = "Дом",
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Название, вещество или симптом...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Очистить")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                )
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filters) { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text(filter) },
                        shape = RoundedCornerShape(14.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            }
        }

        if (filteredMedicines.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                ) {
                    Column(
                        modifier = Modifier.padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Ничего не нашлось",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Попробуй изменить запрос или отсканируй новую упаковку",
                            style = MaterialTheme.typography.bodyMedium,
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
    val (badgeBg, badgeText) = when (medicine.expiryStatus) {
        ExpiryStatus.GOOD -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        ExpiryStatus.EXPIRING_SOON -> if (isDarkTheme) (WarningBgDark to WarningDark) else (WarningBgLight to WarningLight)
        ExpiryStatus.EXPIRED -> if (isDarkTheme) (ErrorBgDark to ErrorDark) else (ErrorBgLight to ErrorLight)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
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
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = medicine.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (medicine.dosageNote.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = medicine.dosageNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeBg
                ) {
                    Text(
                        text = medicine.formattedExpiry,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeText
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${medicine.quantity} ${medicine.unit}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))
                FilledTonalButton(
                    onClick = onDecrement,
                    enabled = medicine.quantity > 0,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Text("−1", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun MedicineDetailsSheet(
    medicine: Medicine,
    onPhotoUpdated: (String) -> Unit,
    onChangeQty: (Int) -> Unit,
    onOpenCourseSetup: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCameraDialog by remember { mutableStateOf(false) }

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
        if (granted) {
            showCameraDialog = true
        }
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
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(185.dp),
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
                        FilledTonalButton(
                            onClick = { openCameraForPhoto() },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Переснять", style = MaterialTheme.typography.labelMedium)
                        }
                        FilledTonalButton(
                            onClick = { galleryLauncher.launch("image/*") },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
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
                        tint = MaterialTheme.colorScheme.primary,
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
                        FilledTonalButton(
                            onClick = { openCameraForPhoto() },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Сфоткать")
                        }
                        OutlinedButton(
                            onClick = { galleryLauncher.launch("image/*") },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Из галереи")
                        }
                    }
                }
            }
        }

        Text(
            text = medicine.name,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        val exactDateText = medicine.expiryDate.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
        Text(
            text = "Годен до: $exactDateText (${medicine.formattedExpiry})",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        val showSubstance = medicine.activeSubstance.isNotBlank() &&
            !medicine.name.contains(medicine.activeSubstance, ignoreCase = true)

        if (showSubstance) {
            Text(
                text = "Действующее вещество: ${medicine.activeSubstance}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "Как принимать",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = medicine.dosageNote.ifBlank { "Заметка по дозировке не указана" },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Остаток в аптечке", style = MaterialTheme.typography.titleMedium)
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
                .height(50.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Icon(Icons.Rounded.Schedule, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Назначить курс приёма", fontWeight = FontWeight.SemiBold)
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
            title = { Text("Время приёма №${idx + 1}") },
            text = {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TimePicker(state = pickerState)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val formatted = String.format(Locale.US, "%02d:%02d", pickerState.hour, pickerState.minute)
                    timeSlots = timeSlots.mapIndexed { i, old -> if (i == idx) formatted else old }.sorted()
                    editingSlotIndex = null
                }) {
                    Text("Готово")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingSlotIndex = null }) {
                    Text("Отмена")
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
            text = "Настройка курса приёма",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = medicine.name,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold
        )

        // 1. Количество приёмов в день
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Сколько раз в день принимать",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 3, 4).forEach { count ->
                    FilterChip(
                        selected = timesPerDay == count,
                        onClick = { updateFrequency(count) },
                        label = { Text(if (count == 1) "1 раз" else "$count раза") },
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
        }

        // 2. Время каждого приёма в рамках дня
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Время приёма (нажми, чтобы изменить)",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                timeSlots.forEachIndexed { index, timeStr ->
                    AssistChip(
                        onClick = { editingSlotIndex = index },
                        label = { Text("Приём ${index + 1}: $timeStr", fontWeight = FontWeight.SemiBold) },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.AccessTime,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        },
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
        }

        // 3. Дозировка на один приём
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Дозировка на один приём",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("0.5 ${medicine.unit}", "1 ${medicine.unit}", "2 ${medicine.unit}").forEach { preset ->
                    FilterChip(
                        selected = doseText == preset,
                        onClick = { doseText = preset },
                        label = { Text(preset) },
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
            OutlinedTextField(
                value = doseText,
                onValueChange = { doseText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Разовая доза") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp)
            )
        }

        // 4. Продолжительность курса
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Продолжительность курса",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf(5, 7, 10, 14, 30, 0)) { daysOption ->
                    FilterChip(
                        selected = durationDays == daysOption,
                        onClick = { durationDays = daysOption },
                        label = { Text(if (daysOption == 0) "Постоянно" else "$daysOption дн.") },
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
            if (durationDays > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Точный срок: $durationDays дн. (до ${LocalDate.now().plusDays(durationDays.toLong() - 1).format(DateTimeFormatter.ofPattern("dd.MM"))})",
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

        OutlinedTextField(
            value = courseNote,
            onValueChange = { courseNote = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Комментарий к приёму") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp)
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
                shape = RoundedCornerShape(16.dp)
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
                shape = RoundedCornerShape(16.dp)
            ) {
                Text("Запустить курс", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun IntakeScreen(
    items: List<IntakeItem>,
    onToggleTaken: (IntakeItem) -> Unit,
    onDeleteIntake: (IntakeItem) -> Unit
) {
    var selectedDayOffset by remember { mutableIntStateOf(0) } // -1 = Вчера, 0 = Сегодня, 1 = Завтра
    val today = remember { LocalDate.now() }
    val targetDate = remember(selectedDayOffset) { today.plusDays(selectedDayOffset.toLong()) }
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
    val progressFraction = if (totalToday > 0) completedToday.toFloat() / totalToday.toFloat() else 0f

    val nextDose = remember(todayActiveItems, todayEpochDay) {
        val nowTime = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        todayActiveItems.firstOrNull { !it.isTakenOn(todayEpochDay) && it.timeText >= nowTime }
            ?: todayActiveItems.firstOrNull { !it.isTakenOn(todayEpochDay) }
    }

    // Группировка по активным курсам для блока прогресса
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
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Дашборд приёма",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = targetDate.format(DateTimeFormatter.ofPattern("d MMMM, EEEE", Locale("ru"))),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Карточка-дашборд прогресса на сегодня
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(68.dp)) {
                        CircularProgressIndicator(
                            progress = { progressFraction },
                            modifier = Modifier.fillMaxSize(),
                            strokeWidth = 7.dp,
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.15f)
                        )
                        Text(
                            text = "${(progressFraction * 100).toInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }

                    Spacer(modifier = Modifier.width(16.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (totalToday == 0) {
                                "На сегодня приёмов нет"
                            } else if (completedToday == totalToday) {
                                "Все приёмы на сегодня выполнены!"
                            } else {
                                "Выполнено $completedToday из $totalToday приёмов"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = when {
                                totalToday == 0 -> "Открой любое лекарство в аптечке и назначь курс"
                                nextDose != null -> "Ближайший: ${nextDose.timeText} • ${nextDose.medicineName} (${nextDose.doseText})"
                                else -> "Отличная дисциплина, дневной план закрыт"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }

        // Лента активных курсов с прогресс-барами
        if (activeCourses.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Активные курсы (${activeCourses.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(activeCourses) { course ->
                            Surface(
                                modifier = Modifier.width(210.dp),
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surface,
                                tonalElevation = 1.dp
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = course.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${course.doseText} • ${course.timesPerDay} р/день",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (course.durationDays > 0) {
                                        val courseRatio = (course.currentDay.toFloat() / course.durationDays.toFloat()).coerceIn(0f, 1f)
                                        LinearProgressIndicator(
                                            progress = { courseRatio },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(CircleShape)
                                        )
                                        Text(
                                            text = "День ${course.currentDay} из ${course.durationDays}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    } else {
                                        Text(
                                            text = "Постоянный приём",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Переключатель дней
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(-1 to "Вчера", 0 to "Сегодня", 1 to "Завтра").forEach { (offset, label) ->
                    FilterChip(
                        selected = selectedDayOffset == offset,
                        onClick = { selectedDayOffset = offset },
                        label = { Text(label) },
                        shape = RoundedCornerShape(14.dp)
                    )
                }
            }
        }

        if (dayActiveItems.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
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
                val isToday = selectedDayOffset == 0
                val isTaken = if (isToday) item.isTakenOn(todayEpochDay) else (selectedDayOffset < 0)

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = if (isTaken) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${item.period} • ${item.timeText} • ${item.doseText}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = item.medicineName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = item.dosageNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (isToday) {
                            FilledTonalButton(
                                onClick = { onToggleTaken(item) },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = if (isTaken) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    contentColor = if (isTaken) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            ) {
                                Icon(
                                    imageVector = if (isTaken) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (isTaken) "Принято" else "Выпить")
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = if (selectedDayOffset > 0) "По плану" else "Завершён",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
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
    existingMedicines: List<Medicine>,
    deviceId: String,
    isPro: Boolean,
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
                    if (data.activeSubstance.isNotBlank()) {
                        activeSubstance = data.activeSubstance
                    }
                    if (data.dosageNote.isNotBlank()) {
                        dosageNote = data.dosageNote
                    }
                    if (data.expiryYear != null && data.expiryMonth != null) {
                        runCatching {
                            YearMonth.of(data.expiryYear, data.expiryMonth).atEndOfMonth()
                        }.getOrNull()?.let {
                            expiryDate = it
                            expiryDetected = true
                        }
                    }
                    if (data.quantity != null) {
                        quantityText = data.quantity.toString()
                    }
                    if (data.unit.isNotBlank()) {
                        unit = data.unit
                    }
                    if (data.tags.isNotEmpty()) {
                        selectedTags = data.tags.toSet()
                    }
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
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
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
            shape = RoundedCornerShape(16.dp)
        )

        OutlinedTextField(
            value = dosageNote,
            onValueChange = { dosageNote = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Как принимать") },
            placeholder = { Text("Например: По 1 таб. 2 раза в день после еды") },
            shape = RoundedCornerShape(16.dp)
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(availableUnits) { itemUnit ->
                FilterChip(
                    selected = unit == itemUnit,
                    onClick = { unit = itemUnit },
                    label = { Text(itemUnit) },
                    shape = RoundedCornerShape(10.dp)
                )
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
                shape = RoundedCornerShape(16.dp)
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
                    shape = RoundedCornerShape(16.dp)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (expiryDetected) "✓ Срок подтверждён" else "Проверь дату на торце пачки",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (expiryDetected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(start = 6.dp)
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            availableTags.forEach { tag ->
                val active = tag in selectedTags
                FilterChip(
                    selected = active,
                    onClick = {
                        selectedTags = if (active) selectedTags - tag else selectedTags + tag
                    },
                    label = { Text(tag) },
                    shape = RoundedCornerShape(12.dp)
                )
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
                            barcode = barcode
                        )
                    )
                }
            },
            enabled = name.isNotBlank() && !isAiAnalyzing,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text("Сохранить в аптечку", fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProAndSettingsScreen(
    isPro: Boolean,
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
            title = { Text("Аптечка PRO") },
            text = {
                Text(
                    "Оплата через RuStore Pay подключается на финальном этапе публикации. " +
                        "Для проверки безлимитного режима нажми «Активировать демо-PRO»."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onTogglePro()
                    showPaywallNotice = false
                }) {
                    Text("Активировать демо-PRO")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPaywallNotice = false }) {
                    Text("Закрыть")
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "Семья и PRO",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (isPro) "Аптечка PRO активна ✓" else "Аптечка PRO навсегда",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.combinedClickable(
                            onClick = {},
                            onLongClick = onTogglePro
                        )
                    )
                    Text(
                        text = "• Безлимитное ИИ-распознавание лекарств по фото\n" +
                            "• Семейный доступ с синхронизацией в реальном времени\n" +
                            "• Неограниченное число аптечек (Дом, Дача, Машина)\n" +
                            "• Авто-список покупок и поиск аналогов по составу",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    if (!isPro) {
                        Text(
                            text = "Бесплатных ИИ-сканов осталось: $freeScansLeft из $FREE_AI_SCANS_LIMIT",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Button(
                        onClick = { if (!isPro) showPaywallNotice = true },
                        enabled = !isPro,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(16.dp)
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
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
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
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Group, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Семейная аптечка", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (isPro) "Готова к синхронизации в облаке" else "Доступно в Аптечка PRO",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Оформление", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = themeMode == "system",
                            onClick = { onThemeModeChange("system") },
                            label = { Text("Система") }
                        )
                        FilterChip(
                            selected = themeMode == "light",
                            onClick = { onThemeModeChange("light") },
                            label = { Text("Светлая") },
                            leadingIcon = { Icon(Icons.Rounded.LightMode, null, Modifier.size(16.dp)) }
                        )
                        FilterChip(
                            selected = themeMode == "dark",
                            onClick = { onThemeModeChange("dark") },
                            label = { Text("Тёмная") },
                            leadingIcon = { Icon(Icons.Rounded.DarkMode, null, Modifier.size(16.dp)) }
                        )
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Favorite, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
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
    }
}

@Composable
private fun QuickPhotoCaptureDialog(
    onDismiss: () -> Unit,
    onCaptured: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = context as? LifecycleOwner
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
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
                        .clip(RoundedCornerShape(18.dp))
                ) {
                    AndroidView(
                        factory = { ctx ->
                            val previewView = PreviewView(ctx)
                            val future = ProcessCameraProvider.getInstance(ctx)
                            future.addListener({
                                val provider = future.get()
                                val preview = Preview.Builder().build().also {
                                    it.setSurfaceProvider(previewView.surfaceProvider)
                                }
                                val capture = ImageCapture.Builder().build()
                                imageCapture = capture
                                runCatching {
                                    provider.unbindAll()
                                    if (lifecycleOwner != null) {
                                        provider.bindToLifecycle(
                                            lifecycleOwner,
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
                        shape = RoundedCornerShape(14.dp)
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
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Снять фото")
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
