package ru.aptechka.app.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.aptechka.app.billing.BillingManager
import ru.aptechka.app.billing.SubscriptionTier
import ru.aptechka.app.config.AppConfig
import ru.aptechka.app.data.AppDatabase
import ru.aptechka.app.data.CloudSyncRepository
import ru.aptechka.app.data.IntakeLogEntry
import ru.aptechka.app.data.ManualShoppingItem
import ru.aptechka.app.data.MedicineKit
import ru.aptechka.app.model.ExpiryStatus
import ru.aptechka.app.model.IntakeItem
import ru.aptechka.app.model.Medicine
import ru.aptechka.app.model.parseDoseAmount
import ru.aptechka.app.model.sampleIntakeItems
import ru.aptechka.app.model.sampleMedicines
import ru.aptechka.app.notifications.ExpiryCheckWorker
import ru.aptechka.app.notifications.ExpiryNotificationHelper
import ru.aptechka.app.notifications.IntakeAlarmScheduler
import ru.aptechka.app.pdf.PdfReportExporter
import ru.aptechka.app.scanner.AnalogSuggestion
import ru.aptechka.app.scanner.AnalogsResult
import ru.aptechka.app.scanner.CompatibilityReport
import ru.aptechka.app.scanner.CompatibilityResult
import ru.aptechka.app.scanner.GigaChatVisionService
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

data class FamilyUiState(
    val isLinked: Boolean = false,
    val inviteCode: String = "",
    val isBusy: Boolean = false,
    val statusMessage: String? = null
)

class AptechkaViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext
    private val prefs = appContext.getSharedPreferences("aptechka_prefs", Context.MODE_PRIVATE)
    private val db = AppDatabase.getInstance(appContext)
    private val medicineDao = db.medicineDao()
    private val intakeDao = db.intakeDao()
    private val intakeLogDao = db.intakeLogDao()
    private val shoppingDao = db.shoppingDao()
    private val kitDao = db.kitDao()

    val cloudSync = CloudSyncRepository(appContext)
    val billingManager = BillingManager(appContext, cloudSync)

    val deviceId: String = prefs.getString("device_uuid", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("device_uuid", it).apply()
    }

    val medicines: StateFlow<List<Medicine>> = medicineDao.getAllMedicines()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val intakeItems: StateFlow<List<IntakeItem>> = intakeDao.getAllIntake()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentLogs: StateFlow<List<IntakeLogEntry>> = intakeLogDao.getRecentLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val manualShoppingItems: StateFlow<List<ManualShoppingItem>> = shoppingDao.getAllManualItems()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val kits: StateFlow<List<String>> = kitDao.getAllKits()
        .map { list ->
            val names = list.map { it.name.trim() }.filter { it.isNotEmpty() }.distinct()
            if (names.isEmpty()) listOf("Дом") else names
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), listOf("Дом"))

    private val _activeKit = MutableStateFlow(prefs.getString("active_kit_name", "Дом") ?: "Дом")
    val activeKit: StateFlow<String> = _activeKit.asStateFlow()

    private val _themeMode = MutableStateFlow(prefs.getString("theme_mode", "dark") ?: "dark")
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _subscriptionTier = MutableStateFlow(billingManager.currentTier())
    val subscriptionTier: StateFlow<SubscriptionTier> = _subscriptionTier.asStateFlow()

    private val _aiScansUsed = MutableStateFlow(prefs.getInt("ai_scans_used", 0))
    val aiScansUsed: StateFlow<Int> = _aiScansUsed.asStateFlow()

    private val _expiryNotificationsEnabled = MutableStateFlow(
        prefs.getBoolean("expiry_notifications_enabled", true)
    )
    val expiryNotificationsEnabled: StateFlow<Boolean> = _expiryNotificationsEnabled.asStateFlow()

    private val _intakeAlarmsEnabled = MutableStateFlow(
        prefs.getBoolean("intake_alarms_enabled", true)
    )
    val intakeAlarmsEnabled: StateFlow<Boolean> = _intakeAlarmsEnabled.asStateFlow()

    private val _familyState = MutableStateFlow(
        FamilyUiState(
            isLinked = cloudSync.isFamilyLinked,
            inviteCode = cloudSync.savedFamilyCode
        )
    )
    val familyState: StateFlow<FamilyUiState> = _familyState.asStateFlow()

    private val _compatLoading = MutableStateFlow(false)
    val compatLoading: StateFlow<Boolean> = _compatLoading.asStateFlow()

    private val _compatReport = MutableStateFlow<CompatibilityReport?>(null)
    val compatReport: StateFlow<CompatibilityReport?> = _compatReport.asStateFlow()

    private val _compatError = MutableStateFlow<String?>(null)
    val compatError: StateFlow<String?> = _compatError.asStateFlow()

    private val _analogsCache = MutableStateFlow< Map< Long, List< AnalogSuggestion > > >(emptyMap())
    val analogsCache: StateFlow< Map< Long, List< AnalogSuggestion > > > = _analogsCache.asStateFlow()

    private val _analogsLoadingId = MutableStateFlow<Long?>(null)
    val analogsLoadingId: StateFlow<Long?> = _analogsLoadingId.asStateFlow()

    private val _analogsError = MutableStateFlow<Pair<Long, String>?>(null)
    val analogsError: StateFlow<Pair<Long, String>?> = _analogsError.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvents = _snackbarEvents.asSharedFlow()

    init {
        viewModelScope.launch {
            bootstrapInitialData()
        }
        ExpiryCheckWorker.scheduleDaily(appContext)
    }

    private suspend fun bootstrapInitialData() {
        val existingKits = kitDao.getAllKitsOnce()
        if (existingKits.isEmpty()) {
            kitDao.insert(MedicineKit(name = "Дом", sortOrder = 0))
            val legacyCsv = prefs.getString("user_kits_csv", null)
            if (!legacyCsv.isNullOrBlank()) {
                legacyCsv.split("|")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.equals("Дом", ignoreCase = true) }
                    .distinct()
                    .forEachIndexed { idx, kitName ->
                        kitDao.insert(MedicineKit(name = kitName, sortOrder = idx + 1))
                    }
            }
        }

        if (!prefs.getBoolean("db_seeded_v6", false)) {
            val currentMeds = medicineDao.getAllMedicinesOnce()
            if (currentMeds.isEmpty() && !prefs.getBoolean("db_seeded_v5", false)) {
                medicineDao.insertAll(sampleMedicines())
            }
            val currentIntakes = intakeDao.getAllIntakeOnce()
            if (currentIntakes.isEmpty() && !prefs.getBoolean("db_seeded_v5", false)) {
                intakeDao.insertAll(sampleIntakeItems())
            }
            prefs.edit().putBoolean("db_seeded_v6", true).apply()
        }

        val allIntakes = intakeDao.getAllIntakeOnce()
        IntakeAlarmScheduler.rescheduleAll(appContext, allIntakes)
    }

    fun isProUnlocked(): Boolean = billingManager.isProUnlocked(_subscriptionTier.value)

    fun isFamilyPlusUnlocked(): Boolean = billingManager.isFamilyPlusUnlocked(_subscriptionTier.value)

    fun freeScansLeft(): Int = (AppConfig.FREE_AI_SCANS_LIMIT - _aiScansUsed.value).coerceAtLeast(0)

    fun setThemeMode(mode: String) {
        _themeMode.value = mode
        prefs.edit().putString("theme_mode", mode).apply()
    }

    fun selectKit(kitName: String) {
        _activeKit.value = kitName
        prefs.edit().putString("active_kit_name", kitName).apply()
    }

    fun createKit(rawName: String) {
        val clean = rawName.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val existing = kitDao.getAllKitsOnce()
            if (existing.none { it.name.equals(clean, ignoreCase = true) }) {
                kitDao.insert(MedicineKit(name = clean, sortOrder = existing.size))
            }
            selectKit(clean)
        }
    }

    fun deleteKit(kitName: String) {
        if (kitName == "Дом") return
        viewModelScope.launch {
            medicineDao.moveKitMedicines(oldKitName = kitName, newKitName = "Дом")
            kitDao.deleteByName(kitName)
            if (_activeKit.value.equals(kitName, ignoreCase = true)) {
                selectKit("Дом")
            }
            _snackbarEvents.tryEmit("Аптечка «$kitName» удалена, лекарства перенесены в «Дом»")
        }
    }

    fun toggleExpiryNotifications(enabled: Boolean) {
        _expiryNotificationsEnabled.value = enabled
        prefs.edit().putBoolean("expiry_notifications_enabled", enabled).apply()
        if (enabled) {
            ExpiryCheckWorker.scheduleDaily(appContext)
            ExpiryNotificationHelper.checkAndNotifyExpiringMedicines(appContext, medicines.value)
        }
    }

    fun toggleIntakeAlarms(enabled: Boolean) {
        _intakeAlarmsEnabled.value = enabled
        prefs.edit().putBoolean("intake_alarms_enabled", enabled).apply()
        viewModelScope.launch {
            val all = intakeDao.getAllIntakeOnce()
            IntakeAlarmScheduler.rescheduleAll(appContext, all)
            _snackbarEvents.tryEmit(
                if (enabled) "Будильники приёма включены" else "Будильники приёма отключены"
            )
        }
    }

    fun checkExpiryNow() {
        if (_expiryNotificationsEnabled.value && medicines.value.isNotEmpty()) {
            ExpiryNotificationHelper.checkAndNotifyExpiringMedicines(appContext, medicines.value)
        }
    }

    fun consumeAiScan() {
        if (!isFamilyPlusUnlocked()) {
            val next = _aiScansUsed.value + 1
            _aiScansUsed.value = next
            prefs.edit().putInt("ai_scans_used", next).apply()
        }
    }

    fun addMedicine(medicine: Medicine) {
        viewModelScope.launch {
            val prepared = medicine.copy(
                remoteId = medicine.remoteId.ifBlank { UUID.randomUUID().toString() },
                updatedAtEpochMs = System.currentTimeMillis()
            )
            medicineDao.insert(prepared)
        }
    }

    fun changeMedicineQuantity(id: Long, delta: Double) {
        viewModelScope.launch {
            medicineDao.changeQuantity(id, delta)
        }
    }

    fun updateMedicinePhoto(medicine: Medicine, newPath: String) {
        viewModelScope.launch {
            medicine.photoPath?.takeIf { it != newPath }?.let { oldPath ->
                runCatching { File(oldPath).delete() }
            }
            medicineDao.updatePhoto(medicine.id, newPath)
        }
    }

    fun markMedicineOpened(id: Long, shelfDays: Int) {
        viewModelScope.launch {
            medicineDao.markOpened(
                id = id,
                openedEpochDay = LocalDate.now().toEpochDay(),
                shelfDays = shelfDays
            )
            _snackbarEvents.tryEmit("Отмечено вскрытие: срок $shelfDays дн.")
        }
    }

    fun deleteMedicine(medicine: Medicine) {
        viewModelScope.launch {
            medicine.photoPath?.let { path -> runCatching { File(path).delete() } }
            medicineDao.delete(medicine)
        }
    }

    fun restockMedicine(med: Medicine) {
        viewModelScope.launch {
            val newExpiry = if (med.expiryStatus != ExpiryStatus.GOOD) {
                LocalDate.now().plusMonths(12).toEpochDay()
            } else {
                med.expiryEpochDay
            }
            medicineDao.update(
                med.copy(
                    quantity = med.quantity + 10.0,
                    expiryEpochDay = newExpiry,
                    openedEpochDay = if (med.expiryStatus != ExpiryStatus.GOOD) null else med.openedEpochDay,
                    shelfLifeAfterOpenDays = if (med.expiryStatus != ExpiryStatus.GOOD) null else med.shelfLifeAfterOpenDays,
                    updatedAtEpochMs = System.currentTimeMillis()
                )
            )
            _snackbarEvents.tryEmit("Запас «${med.name}» пополнен")
        }
    }

    fun saveCourse(items: List<IntakeItem>, missingStockNote: Pair<String, String>? = null) {
        viewModelScope.launch {
            val insertedIds = intakeDao.insertAll(items)
            val savedItems = items.mapIndexed { idx, item ->
                val newId = insertedIds.getOrElse(idx) { item.id }
                item.copy(id = newId)
            }
            if (_intakeAlarmsEnabled.value) {
                savedItems.forEach { IntakeAlarmScheduler.scheduleForItem(appContext, it) }
            }
            if (missingStockNote != null) {
                shoppingDao.insert(
                    ManualShoppingItem(
                        title = missingStockNote.first,
                        note = missingStockNote.second
                    )
                )
                _snackbarEvents.tryEmit("Курс запущен, нехватка добавлена в список покупок")
            } else {
                _snackbarEvents.tryEmit("Курс и напоминания запущены")
            }
        }
    }

    fun toggleIntakeTaken(item: IntakeItem) {
        val todayEpoch = LocalDate.now().toEpochDay()
        val currentlyTaken = item.isTakenOn(todayEpoch)
        val becomingTaken = !currentlyTaken
        val doseStep = parseDoseAmount(item.doseText)

        viewModelScope.launch {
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
                        intakeItemId = item.id,
                        epochDay = todayEpoch,
                        medicineName = item.medicineName,
                        doseText = item.doseText,
                        timestampText = stamp
                    )
                )
            } else {
                intakeLogDao.deleteForItemOnDay(item.id, todayEpoch)
            }
            if (item.medicineId != null) {
                medicineDao.changeQuantity(
                    id = item.medicineId,
                    delta = if (becomingTaken) -doseStep else doseStep
                )
            }
        }
    }

    fun deleteIntake(item: IntakeItem) {
        viewModelScope.launch {
            IntakeAlarmScheduler.cancelForItem(appContext, item.id)
            intakeDao.delete(item)
        }
    }

    fun addManualShoppingItem(title: String, note: String = "") {
        val clean = title.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            shoppingDao.insert(ManualShoppingItem(title = clean, note = note.trim()))
        }
    }

    fun toggleManualShoppingItem(item: ManualShoppingItem) {
        viewModelScope.launch {
            shoppingDao.update(item.copy(checked = !item.checked))
        }
    }

    fun deleteManualShoppingItem(item: ManualShoppingItem) {
        viewModelScope.launch {
            shoppingDao.delete(item)
        }
    }

    fun clearCheckedManualShoppingItems() {
        viewModelScope.launch {
            shoppingDao.deleteChecked()
        }
    }

    fun loadAnalogsFor(medicine: Medicine) {
        viewModelScope.launch {
            _analogsLoadingId.value = medicine.id
            _analogsError.value = null
            val token = cloudSync.ensureAccessToken()
            when (val res = GigaChatVisionService.findAnalogs(medicine.name, medicine.activeSubstance, token)) {
                is AnalogsResult.Success -> {
                    _analogsCache.value = _analogsCache.value + (medicine.id to res.data.analogs)
                }
                is AnalogsResult.Error -> {
                    _analogsError.value = medicine.id to res.message
                }
            }
            _analogsLoadingId.value = null
        }
    }

    fun checkCoursesCompatibility(courses: List<Triple<String, String, Int>>) {
        viewModelScope.launch {
            _compatLoading.value = true
            _compatError.value = null
            val token = cloudSync.ensureAccessToken()
            when (val res = GigaChatVisionService.checkCompatibility(courses, token)) {
                is CompatibilityResult.Success -> _compatReport.value = res.report
                is CompatibilityResult.Error -> _compatError.value = res.message
            }
            _compatLoading.value = false
        }
    }

    fun exportPdfReport(activityContext: Context) {
        viewModelScope.launch {
            val res = PdfReportExporter.generateAndShareReport(
                context = activityContext,
                allIntakes = intakeItems.value,
                logs = recentLogs.value
            )
            res.onFailure { err ->
                _snackbarEvents.tryEmit("Не удалось сформировать PDF: ${err.localizedMessage ?: "ошибка"}")
            }
        }
    }

    fun createFamilyGroup() {
        viewModelScope.launch {
            _familyState.value = _familyState.value.copy(isBusy = true, statusMessage = null)
            val res = cloudSync.createFamilyGroup()
            _familyState.value = FamilyUiState(
                isLinked = cloudSync.isFamilyLinked,
                inviteCode = cloudSync.savedFamilyCode,
                isBusy = false,
                statusMessage = res.message
            )
            if (res.success) {
                syncFamilyNow()
            }
        }
    }

    fun joinFamilyGroup(code: String) {
        viewModelScope.launch {
            _familyState.value = _familyState.value.copy(isBusy = true, statusMessage = null)
            val res = cloudSync.joinFamilyGroup(code)
            _familyState.value = FamilyUiState(
                isLinked = cloudSync.isFamilyLinked,
                inviteCode = cloudSync.savedFamilyCode,
                isBusy = false,
                statusMessage = res.message
            )
            if (res.success) {
                syncFamilyNow()
            }
        }
    }

    fun syncFamilyNow() {
        viewModelScope.launch {
            _familyState.value = _familyState.value.copy(isBusy = true)
            val res = cloudSync.syncMedicines(medicineDao)
            _familyState.value = FamilyUiState(
                isLinked = cloudSync.isFamilyLinked,
                inviteCode = cloudSync.savedFamilyCode,
                isBusy = false,
                statusMessage = res.message
            )
        }
    }

    fun leaveFamilyGroup() {
        cloudSync.leaveFamilyGroup()
        _familyState.value = FamilyUiState(
            isLinked = false,
            inviteCode = "",
            isBusy = false,
            statusMessage = "Вы вышли из семейной аптечки"
        )
    }

    fun debugSwitchTier(tier: SubscriptionTier) {
        if (!billingManager.canUseDebugOverride()) return
        billingManager.debugSetTier(tier)
        _subscriptionTier.value = tier
        val label = when (tier) {
            SubscriptionTier.FREE -> "Бесплатный тариф"
            SubscriptionTier.PRO_LIFETIME -> "Демо: PRO навсегда"
            SubscriptionTier.FAMILY_PLUS -> "Демо: Семейный Plus"
        }
        _snackbarEvents.tryEmit("Активирован режим: $label")
    }
}
