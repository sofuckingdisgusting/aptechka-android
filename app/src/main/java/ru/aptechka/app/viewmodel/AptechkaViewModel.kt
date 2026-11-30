package ru.aptechka.app.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.aptechka.app.billing.BillingManager
import ru.aptechka.app.billing.BillingProduct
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
import ru.aptechka.app.scanner.AnalogsResult
import ru.aptechka.app.scanner.BarcodeLookupService
import ru.aptechka.app.scanner.BarcodeProductInfo
import ru.aptechka.app.scanner.CompatibilityReport
import ru.aptechka.app.scanner.CompatibilityResult
import ru.aptechka.app.scanner.GigaChatResult
import ru.aptechka.app.scanner.GigaChatVisionService
import ru.aptechka.app.scanner.PrescriptionScanResult
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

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
        .map { list -> list.map { it.name }.ifEmpty { listOf("Дом") } }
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

    private val _familyCode = MutableStateFlow(cloudSync.savedFamilyCode)
    val familyCode: StateFlow<String> = _familyCode.asStateFlow()

    private val _familySyncStatus = MutableStateFlow<String?>(null)
    val familySyncStatus: StateFlow<String?> = _familySyncStatus.asStateFlow()

    private val _isSyncingFamily = MutableStateFlow(false)
    val isSyncingFamily: StateFlow<Boolean> = _isSyncingFamily.asStateFlow()

    private val _compatReport = MutableStateFlow<CompatibilityReport?>(null)
    val compatReport: StateFlow<CompatibilityReport?> = _compatReport.asStateFlow()

    private val _compatError = MutableStateFlow<String?>(null)
    val compatError: StateFlow<String?> = _compatError.asStateFlow()

    private val _isCheckingCompat = MutableStateFlow(false)
    val isCheckingCompat: StateFlow<Boolean> = _isCheckingCompat.asStateFlow()

    private val _userMessage = MutableStateFlow<String?>(null)
    val userMessage: StateFlow<String?> = _userMessage.asStateFlow()

    val billingCatalog: List<BillingProduct>
        get() = billingManager.catalog

    val canUseDebugTierSwitch: Boolean
        get() = billingManager.canUseDebugOverride()

    init {
        ExpiryCheckWorker.scheduleDaily(appContext)
        seedAndMigrateLegacyPrefs()
    }

    private fun seedAndMigrateLegacyPrefs() {
        viewModelScope.launch {
            val existingKits = kitDao.getAllKitsOnce()
            if (existingKits.isEmpty()) {
                kitDao.insert(MedicineKit(name = "Дом", sortOrder = 0))
                val legacyCsv = prefs.getString("user_kits_csv", null)
                if (!legacyCsv.isNullOrBlank()) {
                    legacyCsv.split("|")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && it != "Дом" }
                        .distinct()
                        .forEachIndexed { idx, name ->
                            kitDao.insert(MedicineKit(name = name, sortOrder = idx + 1))
                        }
                }
            }

            if (!prefs.getBoolean("db_seeded_v6", false)) {
                if (medicineDao.getAllMedicinesOnce().isEmpty()) {
                    medicineDao.insertAll(sampleMedicines())
                }
                if (intakeDao.getAllIntakeOnce().isEmpty()) {
                    intakeDao.insertAll(sampleIntakeItems())
                }
                prefs.edit().putBoolean("db_seeded_v6", true).apply()
            }

            if (billingManager.canUseDebugOverride() &&
                _subscriptionTier.value == SubscriptionTier.FREE &&
                prefs.getBoolean("is_pro", false)
            ) {
                billingManager.debugSetTier(SubscriptionTier.FAMILY_PLUS)
                _subscriptionTier.value = billingManager.currentTier()
            }

            IntakeAlarmScheduler.rescheduleAll(appContext, intakeDao.getAllIntakeOnce())
        }
    }

    fun isProUnlocked(): Boolean = billingManager.isProUnlocked(_subscriptionTier.value)

    fun consumeUserMessage() {
        _userMessage.value = null
    }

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
            val current = kitDao.getAllKitsOnce()
            if (current.none { it.name.equals(clean, ignoreCase = true) }) {
                kitDao.insert(MedicineKit(name = clean, sortOrder = current.size))
            }
            selectKit(clean)
        }
    }

    fun deleteKit(kitName: String) {
        if (kitName == "Дом") return
        viewModelScope.launch {
            medicineDao.moveKitMedicines(oldKitName = kitName, newKitName = "Дом")
            kitDao.deleteByName(kitName)
            if (_activeKit.value == kitName) {
                selectKit("Дом")
            }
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
        }
    }

    fun deleteMedicine(medicine: Medicine) {
        viewModelScope.launch {
            medicine.photoPath?.let { path -> runCatching { File(path).delete() } }
            medicineDao.delete(medicine)
        }
    }

    fun restockMedicine(medicine: Medicine) {
        viewModelScope.launch {
            val newExpiry = if (medicine.expiryStatus != ExpiryStatus.GOOD) {
                LocalDate.now().plusMonths(12).toEpochDay()
            } else {
                medicine.expiryEpochDay
            }
            medicineDao.update(
                medicine.copy(
                    quantity = medicine.quantity + 10.0,
                    expiryEpochDay = newExpiry,
                    openedEpochDay = null,
                    shelfLifeAfterOpenDays = null,
                    updatedAtEpochMs = System.currentTimeMillis()
                )
            )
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

    fun saveCourse(items: List<IntakeItem>, missingStockNote: Pair<String, String>? = null) {
        viewModelScope.launch {
            val ids = intakeDao.insertAll(items)
            val savedItems = items.mapIndexed { index, item ->
                item.copy(id = ids.getOrElse(index) { item.id })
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

    fun deleteIntakeItem(item: IntakeItem) {
        viewModelScope.launch {
            IntakeAlarmScheduler.cancelForItem(appContext, item.id)
            intakeDao.delete(item)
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
            IntakeAlarmScheduler.rescheduleAll(appContext, intakeDao.getAllIntakeOnce())
        }
    }

    fun notifyExpiringIfNeeded(list: List<Medicine>) {
        if (list.isNotEmpty() && _expiryNotificationsEnabled.value) {
            ExpiryNotificationHelper.checkAndNotifyExpiringMedicines(appContext, list)
        }
    }

    fun onAiScanConsumed() {
        if (!isProUnlocked()) {
            val next = _aiScansUsed.value + 1
            _aiScansUsed.value = next
            prefs.edit().putInt("ai_scans_used", next).apply()
        }
    }

    suspend fun lookupBarcode(barcode: String): BarcodeProductInfo? {
        val token = cloudSync.ensureAccessToken()
        return BarcodeLookupService.lookupByBarcode(barcode, token)
    }

    suspend fun analyzeMedicinePhoto(
        photoPath: String,
        barcode: String,
        skipCache: Boolean
    ): GigaChatResult {
        val token = cloudSync.ensureAccessToken()
        return GigaChatVisionService.analyzeMedicinePhoto(
            photoPath = photoPath,
            barcode = barcode,
            deviceId = deviceId,
            skipCache = skipCache,
            accessToken = token
        )
    }

    suspend fun findAnalogs(medicineName: String, activeSubstance: String): AnalogsResult {
        val token = cloudSync.ensureAccessToken()
        return GigaChatVisionService.findAnalogs(medicineName, activeSubstance, token)
    }

    suspend fun scanPrescription(photoPath: String): PrescriptionScanResult {
        val token = cloudSync.ensureAccessToken()
        return GigaChatVisionService.scanPrescriptionPhoto(photoPath, token)
    }

    fun checkCoursesCompatibility(courses: List<Triple<String, String, Int>>) {
        viewModelScope.launch {
            _isCheckingCompat.value = true
            _compatError.value = null
            val token = cloudSync.ensureAccessToken()
            when (val res = GigaChatVisionService.checkCompatibility(courses, token)) {
                is CompatibilityResult.Success -> _compatReport.value = res.report
                is CompatibilityResult.Error -> _compatError.value = res.message
            }
            _isCheckingCompat.value = false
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
                _userMessage.value = "Не удалось создать PDF: ${err.localizedMessage ?: "ошибка"}"
            }
        }
    }

    fun debugSetTier(tier: SubscriptionTier) {
        if (!billingManager.canUseDebugOverride()) return
        billingManager.debugSetTier(tier)
        _subscriptionTier.value = billingManager.currentTier()
    }

    fun createFamilyGroup() {
        viewModelScope.launch {
            _isSyncingFamily.value = true
            _familySyncStatus.value = "Создаём семейную группу..."
            val res = cloudSync.createFamilyGroup()
            _familyCode.value = cloudSync.savedFamilyCode
            _familySyncStatus.value = res.message
            _isSyncingFamily.value = false
        }
    }

    fun joinFamilyGroup(code: String) {
        viewModelScope.launch {
            _isSyncingFamily.value = true
            _familySyncStatus.value = "Подключаемся к группе..."
            val res = cloudSync.joinFamilyGroup(code)
            _familyCode.value = cloudSync.savedFamilyCode
            _familySyncStatus.value = res.message
            if (res.success) {
                val syncRes = cloudSync.syncMedicines(medicineDao)
                _familySyncStatus.value = syncRes.message
            }
            _isSyncingFamily.value = false
        }
    }

    fun syncFamilyNow() {
        viewModelScope.launch {
            _isSyncingFamily.value = true
            _familySyncStatus.value = "Синхронизация с облаком..."
            val res = cloudSync.syncMedicines(medicineDao)
            _familySyncStatus.value = res.message
            _isSyncingFamily.value = false
        }
    }

    fun leaveFamilyGroup() {
        cloudSync.leaveFamilyGroup()
        _familyCode.value = ""
        _familySyncStatus.value = "Вы вышли из семейной группы"
    }
}
