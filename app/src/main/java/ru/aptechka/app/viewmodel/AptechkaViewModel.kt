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
import ru.aptechka.app.model.formatQuantityValue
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

    private val _tier = MutableStateFlow(billingManager.currentTier())
    val tier: StateFlow<SubscriptionTier> = _tier.asStateFlow()

    private val _aiScansUsed = MutableStateFlow(prefs.getInt("ai_scans_used", 0))
    val aiScansUsed: StateFlow<Int> = _aiScansUsed.asStateFlow()

    private val _expiryNotificationsEnabled = MutableStateFlow(prefs.getBoolean("expiry_notifications_enabled", true))
    val expiryNotificationsEnabled: StateFlow<Boolean> = _expiryNotificationsEnabled.asStateFlow()

    private val _intakeAlarmsEnabled = MutableStateFlow(prefs.getBoolean("intake_alarms_enabled", true))
    val intakeAlarmsEnabled: StateFlow<Boolean> = _intakeAlarmsEnabled.asStateFlow()

    private val _familyCode = MutableStateFlow(cloudSync.savedFamilyCode)
    val familyCode: StateFlow<String> = _familyCode.asStateFlow()

    private val _isFamilyLinked = MutableStateFlow(cloudSync.isFamilyLinked)
    val isFamilyLinked: StateFlow<Boolean> = _isFamilyLinked.asStateFlow()

    private val _familySyncBusy = MutableStateFlow(false)
    val familySyncBusy: StateFlow<Boolean> = _familySyncBusy.asStateFlow()

    private val _familySyncMessage = MutableStateFlow<String?>(null)
    val familySyncMessage: StateFlow<String?> = _familySyncMessage.asStateFlow()

    private val _compatLoading = MutableStateFlow(false)
    val compatLoading: StateFlow<Boolean> = _compatLoading.asStateFlow()

    private val _compatReport = MutableStateFlow<CompatibilityReport?>(null)
    val compatReport: StateFlow<CompatibilityReport?> = _compatReport.asStateFlow()

    private val _compatError = MutableStateFlow<String?>(null)
    val compatError: StateFlow<String?> = _compatError.asStateFlow()

    private val _analogsByMedicine = MutableStateFlow>>(emptyMap())
    val analogsByMedicine: StateFlow>> = _analogsByMedicine.asStateFlow()

    private val _analogsLoadingId = MutableStateFlow<Long?>(null)
    val analogsLoadingId: StateFlow<Long?> = _analogsLoadingId.asStateFlow()

    private val _analogsError = MutableStateFlow<String?>(null)
    val analogsError: StateFlow<String?> = _analogsError.asStateFlow()

    private val _pdfExporting = MutableStateFlow(false)
    val pdfExporting: StateFlow<Boolean> = _pdfExporting.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    val isPro: Boolean
        get() = billingManager.isProUnlocked(_tier.value)

    init {
        initializeAppData()
    }

    private fun initializeAppData() {
        viewModelScope.launch {
            val existingKits = kitDao.getAllKitsOnce()
            if (existingKits.isEmpty()) {
                val legacyCsv = prefs.getString("user_kits_csv", "Дом") ?: "Дом"
                val parsed = legacyCsv.split("|").map { it.trim() }.filter { it.isNotEmpty() }
                val ordered = (listOf("Дом") + parsed).distinct()
                ordered.forEachIndexed { idx, kitName ->
                    kitDao.insert(MedicineKit(name = kitName, sortOrder = idx))
                }
            }

            if (!prefs.getBoolean("db_seeded_v5", false) && !prefs.getBoolean("db_seeded_v6", false)) {
                if (medicineDao.getAllMedicinesOnce().isEmpty()) {
                    medicineDao.insertAll(sampleMedicines())
                }
                if (intakeDao.getAllIntakeOnce().isEmpty()) {
                    intakeDao.insertAll(sampleIntakeItems())
                }
                prefs.edit().putBoolean("db_seeded_v6", true).apply()
            } else if (!prefs.getBoolean("db_seeded_v6", false)) {
                prefs.edit().putBoolean("db_seeded_v6", true).apply()
            }

            ExpiryCheckWorker.scheduleDaily(appContext)
            IntakeAlarmScheduler.rescheduleAll(appContext, intakeDao.getAllIntakeOnce())

            if (_expiryNotificationsEnabled.value) {
                ExpiryNotificationHelper.checkAndNotifyExpiringMedicines(
                    appContext,
                    medicineDao.getAllMedicinesOnce()
                )
            }
        }
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(text: String) {
        _snackbarMessage.value = text
    }

    fun setThemeMode(mode: String) {
        _themeMode.value = mode
        prefs.edit().putString("theme_mode", mode).apply()
    }

    fun selectKit(kitName: String) {
        _activeKit.value = kitName
        prefs.edit().putString("active_kit_name", kitName).apply()
    }

    fun createKit(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val current = kitDao.getAllKitsOnce()
            if (current.none { it.name.equals(clean, ignoreCase = true) }) {
                kitDao.insert(MedicineKit(name = clean, sortOrder = current.size))
                selectKit(clean)
            }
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
            showMessage("Аптечка «$kitName» удалена, препараты перенесены в «Дом»")
        }
    }

    fun consumeAiScan() {
        if (!isPro) {
            val next = _aiScansUsed.value + 1
            _aiScansUsed.value = next
            prefs.edit().putInt("ai_scans_used", next).apply()
        }
    }

    fun toggleExpiryNotifications(enabled: Boolean) {
        _expiryNotificationsEnabled.value = enabled
        prefs.edit().putBoolean("expiry_notifications_enabled", enabled).apply()
        if (enabled) {
            ExpiryCheckWorker.scheduleDaily(appContext)
            viewModelScope.launch {
                ExpiryNotificationHelper.checkAndNotifyExpiringMedicines(
                    appContext,
                    medicineDao.getAllMedicinesOnce()
                )
            }
        }
    }

    fun toggleIntakeAlarms(enabled: Boolean) {
        _intakeAlarmsEnabled.value = enabled
        prefs.edit().putBoolean("intake_alarms_enabled", enabled).apply()
        viewModelScope.launch {
            IntakeAlarmScheduler.rescheduleAll(appContext, intakeDao.getAllIntakeOnce())
            showMessage(if (enabled) "Будильники приёма включены" else "Будильники приёма отключены")
        }
    }

    fun addMedicine(medicine: Medicine) {
        viewModelScope.launch {
            val stamped = medicine.copy(
                remoteId = medicine.remoteId.ifBlank { UUID.randomUUID().toString() },
                updatedAtEpochMs = System.currentTimeMillis()
            )
            medicineDao.insert(stamped)
            if (_expiryNotificationsEnabled.value) {
                ExpiryNotificationHelper.checkAndNotifyExpiringMedicines(
                    appContext,
                    medicineDao.getAllMedicinesOnce()
                )
            }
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
            medicineDao.markOpened(id, LocalDate.now().toEpochDay(), shelfDays)
            showMessage("Срок после вскрытия ($shelfDays дн.) установлен")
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
            showMessage("${medicine.name}: остаток пополнен")
        }
    }

    fun saveCourse(items: List<IntakeItem>) {
        viewModelScope.launch {
            val ids = intakeDao.insertAll(items)
            if (_intakeAlarmsEnabled.value) {
                items.forEachIndexed { index, item ->
                    val insertedId = ids.getOrNull(index) ?: item.id
                    if (insertedId > 0L) {
                        IntakeAlarmScheduler.scheduleForItem(appContext, item.copy(id = insertedId))
                    }
                }
            }
            showMessage("Курс добавлен, будильники настроены")
        }
    }

    fun addMissingStockToShopping(medicine: Medicine, missingAmount: Double) {
        if (missingAmount <= 0.0) return
        viewModelScope.launch {
            val amountLabel = formatQuantityValue(missingAmount)
            shoppingDao.insert(
                ManualShoppingItem(
                    title = medicine.name,
                    note = "Докупить под курс: не хватает ~$amountLabel${medicine.unit}"
                )
            )
            showMessage("Добавлено в список покупок: ${medicine.name}")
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

    fun checkCompatibility(courses: List<Triple<String, String, Int>>) {
        viewModelScope.launch {
            _compatLoading.value = true
            _compatError.value = null
            val token = cloudSync.ensureAccessToken()
            when (val res = GigaChatVisionService.checkCompatibility(courses, accessToken = token)) {
                is CompatibilityResult.Success -> _compatReport.value = res.report
                is CompatibilityResult.Error -> _compatError.value = res.message
            }
            _compatLoading.value = false
        }
    }

    fun findAnalogs(medicine: Medicine) {
        viewModelScope.launch {
            _analogsLoadingId.value = medicine.id
            _analogsError.value = null
            val token = cloudSync.ensureAccessToken()
            when (val res = GigaChatVisionService.findAnalogs(medicine.name, medicine.activeSubstance, accessToken = token)) {
                is AnalogsResult.Success -> {
                    _analogsByMedicine.value = _analogsByMedicine.value + (medicine.id to res.data.analogs)
                }
                is AnalogsResult.Error -> {
                    _analogsError.value = res.message
                }
            }
            _analogsLoadingId.value = null
        }
    }

    fun exportPdfReport(activityContext: Context) {
        viewModelScope.launch {
            _pdfExporting.value = true
            val result = PdfReportExporter.generateAndShareReport(
                context = activityContext,
                allIntakes = intakeDao.getAllIntakeOnce(),
                logs = intakeLogDao.getRecentLogsOnce()
            )
            result.onFailure { err ->
                showMessage("Ошибка экспорта PDF: ${err.localizedMessage ?: "неизвестная ошибка"}")
            }
            _pdfExporting.value = false
        }
    }

    fun createFamilyGroup() {
        viewModelScope.launch {
            _familySyncBusy.value = true
            val res = cloudSync.createFamilyGroup()
            _familyCode.value = cloudSync.savedFamilyCode
            _isFamilyLinked.value = cloudSync.isFamilyLinked
            _familySyncMessage.value = res.message
            _familySyncBusy.value = false
        }
    }

    fun joinFamilyGroup(inviteCode: String) {
        viewModelScope.launch {
            _familySyncBusy.value = true
            val res = cloudSync.joinFamilyGroup(inviteCode)
            _familyCode.value = cloudSync.savedFamilyCode
            _isFamilyLinked.value = cloudSync.isFamilyLinked
            _familySyncMessage.value = res.message
            if (res.success) {
                val syncRes = cloudSync.syncMedicines(medicineDao)
                _familySyncMessage.value = syncRes.message
            }
            _familySyncBusy.value = false
        }
    }

    fun syncFamilyNow() {
        viewModelScope.launch {
            _familySyncBusy.value = true
            val res = cloudSync.syncMedicines(medicineDao)
            _familySyncMessage.value = res.message
            _familySyncBusy.value = false
        }
    }

    fun leaveFamilyGroup() {
        cloudSync.leaveFamilyGroup()
        _familyCode.value = ""
        _isFamilyLinked.value = false
        _familySyncMessage.value = "Вы вышли из семейной группы"
    }

    fun debugSetTier(newTier: SubscriptionTier) {
        billingManager.debugSetTier(newTier)
        _tier.value = billingManager.currentTier()
    }
}
