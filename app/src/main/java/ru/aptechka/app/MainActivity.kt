package ru.aptechka.app

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import ru.aptechka.app.data.AppDatabase
import ru.aptechka.app.model.*
import ru.aptechka.app.scanner.BarcodeLookupService
import ru.aptechka.app.scanner.CameraScannerSection
import ru.aptechka.app.scanner.GigaChatResult
import ru.aptechka.app.scanner.GigaChatVisionService
import ru.aptechka.app.ui.theme.*
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID

private const val FREE_AI_SCANS_LIMIT = 5

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            var themeOverride by remember { mutableStateOf<Boolean?>(null) }
            val systemDark = isSystemInDarkTheme()
            val isDark = themeOverride ?: systemDark

            AptechkaTheme(darkTheme = isDark) {
                AptechkaApp(
                    isDarkTheme = isDark,
                    themeOverride = themeOverride,
                    onThemeChange = { themeOverride = it }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AptechkaApp(
    isDarkTheme: Boolean,
    themeOverride: Boolean?,
    onThemeChange: (Boolean?) -> Unit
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

    // Первичное наполнение демо-аптечки и запрос разрешения на уведомления
    LaunchedEffect(Unit) {
        if (!prefs.getBoolean("db_seeded", false)) {
            medicineDao.insertAll(sampleMedicines())
            intakeDao.insertAll(sampleIntakeItems())
            prefs.edit().putBoolean("db_seeded", true).apply()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Ежедневный автосброс статуса «Принято» при наступлении нового календарного дня
    LaunchedEffect(intakeItems) {
        if (intakeItems.isEmpty()) return@LaunchedEffect
        val todayEpoch = LocalDate.now().toEpochDay()
        val lastResetDay = prefs.getLong("last_intake_reset_day", 0L)
        if (lastResetDay != todayEpoch) {
            intakeItems.filter { it.taken }.forEach { item ->
                intakeDao.update(item.copy(taken = false))
            }
            prefs.edit().putLong("last_intake_reset_day", todayEpoch).apply()
        }
    }

    // Проверка истекающих сроков годности
    LaunchedEffect(medicines, notificationsEnabled) {
        if (medicines.isNotEmpty() && notificationsEnabled) {
            ExpiryNotificationHelper.checkAndNotifyExpiringMedicines(context, medicines)
        }
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddSheet by remember { mutableStateOf(false) }
    var selectedMedicineId by remember { mutableStateOf<Long?>(null) }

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
                        val becomingTaken = !item.taken
                        scope.launch {
                            intakeDao.update(item.copy(taken = becomingTaken))
                            if (becomingTaken && item.medicineId != null) {
                                medicineDao.changeQuantity(item.medicineId, -1)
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
                    themeOverride = themeOverride,
                    onThemeChange = onThemeChange,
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
                onChangeQty = { delta ->
                    scope.launch { medicineDao.changeQuantity(current.id, delta) }
                },
                onAddToSchedule = {
                    scope.launch {
                        intakeDao.insert(
                            IntakeItem(
                                medicineId = current.id,
                                medicineName = current.name,
                                dosageNote = current.dosageNote.ifBlank { "По инструкции" },
                                period = "День",
                                timeText = "13:00",
                                taken = false
                            )
                        )
                        selectedMedicineId = null
                        selectedTab = 1
                    }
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
    onChangeQty: (Int) -> Unit,
    onAddToSchedule: () -> Unit,
    onDelete: () -> Unit
) {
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
                .height(170.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            if (medicine.hasPhoto) {
                AsyncImage(
                    model = File(medicine.photoPath!!),
                    contentDescription = medicine.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Rounded.Medication,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Фото упаковки не добавлено",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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

        // Скрываем дубль, если торговое название уже совпадает с действующим веществом (напр. «Ибупрофен Велфарм»)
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
            onClick = onAddToSchedule,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Icon(Icons.Rounded.Schedule, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Назначить курс приёма")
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

    // Удаляем временный файл фото, если карточку закрыли без сохранения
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
                // Удаляем предыдущий дубль при пересъёмке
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

        // Выбор единицы измерения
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

@Composable
fun IntakeScreen(
    items: List<IntakeItem>,
    onToggleTaken: (IntakeItem) -> Unit,
    onDeleteIntake: (IntakeItem) -> Unit
) {
    var selectedDay by remember { mutableStateOf("Сегодня") }
    val days = listOf("Вчера", "Сегодня", "Завтра")

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "Расписание приёма",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                days.forEach { day ->
                    FilterChip(
                        selected = selectedDay == day,
                        onClick = { selectedDay = day },
                        label = { Text(day) },
                        shape = RoundedCornerShape(14.dp)
                    )
                }
            }
        }

        if (selectedDay != "Сегодня") {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                ) {
                    Text(
                        text = if (selectedDay == "Завтра") {
                            "План приёма на завтра (отметка станет доступна завтра)"
                        } else {
                            "Ежедневный график приёма за вчерашний день"
                        },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (items.isEmpty()) {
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
                        Text("Курсов приёма пока нет", fontWeight = FontWeight.SemiBold)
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
            items(items, key = { it.id }) { item ->
                val isToday = selectedDay == "Сегодня"
                val displayTaken = if (isToday) item.taken else (selectedDay == "Вчера")

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = if (displayTaken) {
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
                                text = "${item.period} • ${item.timeText}",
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
                                    containerColor = if (item.taken) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    contentColor = if (item.taken) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            ) {
                                Icon(
                                    imageVector = if (item.taken) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (item.taken) "Принято" else "Выпить")
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = if (selectedDay == "Завтра") "По плану" else "Завершён",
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProAndSettingsScreen(
    isPro: Boolean,
    freeScansLeft: Int,
    notificationsEnabled: Boolean,
    onToggleNotifications: (Boolean) -> Unit,
    themeOverride: Boolean?,
    onThemeChange: (Boolean?) -> Unit,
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
                            "Общий доступ для близких по ссылке",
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
                            selected = themeOverride == null,
                            onClick = { onThemeChange(null) },
                            label = { Text("Система") }
                        )
                        FilterChip(
                            selected = themeOverride == false,
                            onClick = { onThemeChange(false) },
                            label = { Text("Светлая") },
                            leadingIcon = { Icon(Icons.Rounded.LightMode, null, Modifier.size(16.dp)) }
                        )
                        FilterChip(
                            selected = themeOverride == true,
                            onClick = { onThemeChange(true) },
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
