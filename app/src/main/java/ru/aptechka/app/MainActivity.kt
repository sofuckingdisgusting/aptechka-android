package ru.aptechka.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import ru.aptechka.app.config.AppConfig
import ru.aptechka.app.model.ExpiryStatus
import ru.aptechka.app.model.Medicine
import ru.aptechka.app.ui.components.CreateKitDialog
import ru.aptechka.app.ui.components.PharmacySearchDialog
import ru.aptechka.app.ui.components.SmoothFixedBottomBar
import ru.aptechka.app.ui.screens.IntakeScreen
import ru.aptechka.app.ui.screens.KitScreen
import ru.aptechka.app.ui.screens.ProAndSettingsScreen
import ru.aptechka.app.ui.sheets.AddMedicineSheet
import ru.aptechka.app.ui.sheets.CourseSetupSheet
import ru.aptechka.app.ui.sheets.MedicineDetailsSheet
import ru.aptechka.app.ui.sheets.PrescriptionScannerSheet
import ru.aptechka.app.ui.sheets.ShoppingListSheet
import ru.aptechka.app.ui.theme.AptechkaTheme
import ru.aptechka.app.viewmodel.AptechkaViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        WindowCompat.setDecorFitsSystemWindows(window, false)

        setContent {
            val vm: AptechkaViewModel = viewModel()
            val themeMode by vm.themeMode.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val isDark = when (themeMode) {
                "light" -> false
                "dark" -> true
                else -> systemDark
            }

            LaunchedEffect(isDark) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }

            AptechkaTheme(darkTheme = isDark) {
                AptechkaRoot(
                    vm = vm,
                    isDarkTheme = isDark
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun AptechkaRoot(
    vm: AptechkaViewModel,
    isDarkTheme: Boolean
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val medicines by vm.medicines.collectAsState()
    val intakeItems by vm.intakeItems.collectAsState()
    val recentLogs by vm.recentLogs.collectAsState()
    val manualShoppingItems by vm.manualShoppingItems.collectAsState()
    val kits by vm.kits.collectAsState()
    val activeKit by vm.activeKit.collectAsState()
    val themeMode by vm.themeMode.collectAsState()
    val subscriptionTier by vm.subscriptionTier.collectAsState()
    val aiScansUsed by vm.aiScansUsed.collectAsState()
    val expiryNotificationsEnabled by vm.expiryNotificationsEnabled.collectAsState()
    val intakeAlarmsEnabled by vm.intakeAlarmsEnabled.collectAsState()
    val familyState by vm.familyState.collectAsState()
    val compatLoading by vm.compatLoading.collectAsState()
    val compatReport by vm.compatReport.collectAsState()
    val compatError by vm.compatError.collectAsState()
    val analogsCache by vm.analogsCache.collectAsState()
    val analogsLoadingId by vm.analogsLoadingId.collectAsState()
    val analogsError by vm.analogsError.collectAsState()

    val isPro = vm.billingManager.isProUnlocked(subscriptionTier)
    val isFamilyPlus = vm.billingManager.isFamilyPlusUnlocked(subscriptionTier)
    val freeScansLeft = (AppConfig.FREE_AI_SCANS_LIMIT - aiScansUsed).coerceAtLeast(0)

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) vm.checkExpiryNow()
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        vm.snackbarEvents.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(medicines, expiryNotificationsEnabled) {
        vm.checkExpiryNow()
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 3 })

    var showCreateKitDialog by remember { mutableStateOf(false) }
    var showAddSheet by remember { mutableStateOf(false) }
    var showShoppingSheet by remember { mutableStateOf(false) }
    var showPrescriptionSheet by remember { mutableStateOf(false) }
    var selectedMedicineId by remember { mutableStateOf<Long?>(null) }
    var courseTargetMedicine by remember { mutableStateOf<Medicine?>(null) }
    var pharmacySearchTarget by remember { mutableStateOf<String?>(null) }

    val selectedMedicine = remember(medicines, selectedMedicineId) {
        medicines.find { it.id == selectedMedicineId }
    }

    val activeKitMedicines = remember(medicines, activeKit) {
        medicines.filter { it.kitName.equals(activeKit, ignoreCase = true) }
    }

    val shoppingCandidates = remember(medicines) {
        medicines.filter {
            it.quantity <= AppConfig.LOW_STOCK_THRESHOLD || it.expiryStatus != ExpiryStatus.GOOD
        }
    }

    val totalShoppingBadge = shoppingCandidates.size + manualShoppingItems.count { !it.checked }

    pharmacySearchTarget?.let { targetName ->
        PharmacySearchDialog(
            medicineName = targetName,
            isDarkTheme = isDarkTheme,
            onDismiss = { pharmacySearchTarget = null }
        )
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
                vm.createKit(newKitName)
                showCreateKitDialog = false
            }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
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
                    onSelectKit = vm::selectKit,
                    onAddKitClick = { showCreateKitDialog = true },
                    medicines = activeKitMedicines,
                    shoppingCount = totalShoppingBadge,
                    isDarkTheme = isDarkTheme,
                    onOpenShoppingList = { showShoppingSheet = true },
                    onOpenScanner = { showAddSheet = true },
                    onDecrement = { id -> vm.changeMedicineQuantity(id, -1.0) },
                    onOpenDetails = { selectedMedicineId = it.id },
                    onFindInPharmacy = { pharmacySearchTarget = it }
                )

                1 -> IntakeScreen(
                    items = intakeItems,
                    logs = recentLogs,
                    isPro = isPro,
                    isDarkTheme = isDarkTheme,
                    isCheckingCompat = compatLoading,
                    compatReport = compatReport,
                    compatError = compatError,
                    onCheckCompatibility = vm::checkCoursesCompatibility,
                    onOpenPro = { scope.launch { pagerState.animateScrollToPage(2) } },
                    onOpenPrescriptionScanner = {
                        if (isPro) {
                            showPrescriptionSheet = true
                        } else {
                            scope.launch { pagerState.animateScrollToPage(2) }
                        }
                    },
                    onExportPdfReport = { vm.exportPdfReport(context) },
                    onToggleTaken = vm::toggleIntakeTaken,
                    onDeleteIntake = vm::deleteIntake
                )

                2 -> ProAndSettingsScreen(
                    tier = subscriptionTier,
                    catalog = vm.billingManager.catalog,
                    canUseDebugOverride = vm.billingManager.canUseDebugOverride(),
                    isDarkTheme = isDarkTheme,
                    kits = kits,
                    activeKit = activeKit,
                    shoppingCount = totalShoppingBadge,
                    freeScansLeft = freeScansLeft,
                    expiryNotificationsEnabled = expiryNotificationsEnabled,
                    intakeAlarmsEnabled = intakeAlarmsEnabled,
                    themeMode = themeMode,
                    familyState = familyState,
                    onOpenShoppingList = { showShoppingSheet = true },
                    onSelectKitAndOpen = { kit ->
                        vm.selectKit(kit)
                        scope.launch { pagerState.animateScrollToPage(0) }
                    },
                    onAddKitClick = { showCreateKitDialog = true },
                    onDeleteKit = vm::deleteKit,
                    onToggleExpiryNotifications = { enabled ->
                        vm.toggleExpiryNotifications(enabled)
                        if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onToggleIntakeAlarms = { enabled ->
                        vm.toggleIntakeAlarms(enabled)
                        if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onThemeModeChange = vm::setThemeMode,
                    onDebugSwitchTier = vm::debugSwitchTier,
                    onCreateFamilyGroup = vm::createFamilyGroup,
                    onJoinFamilyGroup = vm::joinFamilyGroup,
                    onSyncFamilyNow = vm::syncFamilyNow,
                    onLeaveFamilyGroup = vm::leaveFamilyGroup
                )
            }
        }
    }

    if (showPrescriptionSheet) {
        val rxSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showPrescriptionSheet = false },
            sheetState = rxSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            PrescriptionScannerSheet(
                existingMedicines = medicines,
                isDarkTheme = isDarkTheme,
                getAccessToken = { vm.cloudSync.ensureAccessToken() },
                onDismiss = { showPrescriptionSheet = false },
                onApplyCourses = { createdItems ->
                    vm.saveCourse(createdItems, null)
                    showPrescriptionSheet = false
                }
            )
        }
    }

    if (showShoppingSheet) {
        val shoppingSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showShoppingSheet = false },
            sheetState = shoppingSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            ShoppingListSheet(
                itemsToBuy = shoppingCandidates,
                manualItems = manualShoppingItems,
                isDarkTheme = isDarkTheme,
                onRestockMedicine = vm::restockMedicine,
                onOpenDetails = { med ->
                    showShoppingSheet = false
                    selectedMedicineId = med.id
                },
                onFindInPharmacy = { pharmacySearchTarget = it },
                onAddManualItem = { title -> vm.addManualShoppingItem(title) },
                onToggleManualItem = vm::toggleManualShoppingItem,
                onDeleteManualItem = vm::deleteManualShoppingItem,
                onClearChecked = vm::clearCheckedManualShoppingItems
            )
        }
    }

    selectedMedicine?.let { current ->
        val detailsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { selectedMedicineId = null },
            sheetState = detailsSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            MedicineDetailsSheet(
                medicine = current,
                allMedicines = medicines,
                isPro = isPro,
                isDarkTheme = isDarkTheme,
                aiAnalogs = analogsCache[current.id].orEmpty(),
                isLoadingAnalogs = analogsLoadingId == current.id,
                analogsError = analogsError?.takeIf { it.first == current.id }?.second,
                onLoadAnalogs = { vm.loadAnalogsFor(current) },
                onOpenPro = {
                    selectedMedicineId = null
                    scope.launch { pagerState.animateScrollToPage(2) }
                },
                onSelectLocalAnalog = { analogMed ->
                    vm.selectKit(analogMed.kitName)
                    selectedMedicineId = analogMed.id
                },
                onFindInPharmacy = { pharmacySearchTarget = it },
                onMarkOpened = { shelfDays -> vm.markMedicineOpened(current.id, shelfDays) },
                onPhotoUpdated = { newPath -> vm.updateMedicinePhoto(current, newPath) },
                onChangeQty = { delta -> vm.changeMedicineQuantity(current.id, delta) },
                onOpenCourseSetup = {
                    selectedMedicineId = null
                    courseTargetMedicine = current
                },
                onDelete = {
                    vm.deleteMedicine(current)
                    selectedMedicineId = null
                }
            )
        }
    }

    courseTargetMedicine?.let { med ->
        val courseSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { courseTargetMedicine = null },
            sheetState = courseSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            CourseSetupSheet(
                medicine = med,
                isPro = isPro,
                isDarkTheme = isDarkTheme,
                onDismiss = { courseTargetMedicine = null },
                onSaveCourse = { generatedItems, shortageNote ->
                    vm.saveCourse(generatedItems, shortageNote)
                    courseTargetMedicine = null
                    scope.launch { pagerState.animateScrollToPage(1) }
                }
            )
        }
    }

    if (showAddSheet) {
        val addSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            sheetState = addSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            AddMedicineSheet(
                targetKitName = activeKit,
                existingMedicines = medicines,
                deviceId = vm.deviceId,
                isUnlimitedAi = isFamilyPlus,
                isDarkTheme = isDarkTheme,
                freeScansLeft = freeScansLeft,
                getAccessToken = { vm.cloudSync.ensureAccessToken() },
                onAiScanConsumed = vm::consumeAiScan,
                onOpenProTab = {
                    showAddSheet = false
                    scope.launch { pagerState.animateScrollToPage(2) }
                },
                onSave = { newMed ->
                    vm.addMedicine(newMed)
                    showAddSheet = false
                }
            )
        }
    }
}
