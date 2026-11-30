package ru.aptechka.app.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import ru.aptechka.app.BuildConfig
import ru.aptechka.app.billing.BillingManager
import ru.aptechka.app.billing.SubscriptionTier
import ru.aptechka.app.config.AppConfig
import ru.aptechka.app.data.AppDatabase
import ru.aptechka.app.data.CloudSyncRepository
import ru.aptechka.app.data.FamilySyncResult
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
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

data class AptechkaUiState(
    val medicines: List<Medicine> = emptyList(),
    val intakeItems: List<IntakeItem> = emptyList(),
    val recentLogs: List<IntakeLogEntry> = emptyList(),
    val manualShoppingItems: List<ManualShoppingItem> = emptyList(),
    val kits: List<MedicineKit> = listOf(MedicineKit(name = "Дом", sortOrder = 0)),
    val activeKit: String = "Дом",
    val themeMode: String = "dark",
    val subscriptionTier: SubscriptionTier = SubscriptionTier.FREE,
    val aiScansUsed: Int = 0,
    val expiryNotificationsEnabled: Boolean = true,
    val intakeAlarmsEnabled: Boolean = true,
    val deviceId: String = "",
    val familyCode: String = "",
    val isFamilyLinked: Boolean = false,
    val isSyncingFamily: Boolean = false,
    val familyStatusMessage: String? = null,
    val statusBannerMessage: String? = null
) {
    val isPro: Boolean
        get() = subscriptionTier == SubscriptionTier.PRO_LIFETIME || subscriptionTier == SubscriptionTier.FAMILY_PLUS

    val isFamilyPlus: Boolean
        get() = subscriptionTier == SubscriptionTier.FAMILY_PLUS

    val freeScansLeft: Int
        get() = (AppConfig.FREE_AI_SCANS_LIMIT - aiScansUsed).coerceAtLeast(0)

    val activeKitMedicines: List<Medicine>
        get() = medicines.filter { it.kitName.equals(activeKit, ignoreCase = true) }

    val shoppingCandidates: List<Medicine>
        get() = medicines.filter {
            it.quantity <= AppConfig.LOW_STOCK_THRESHOLD || it.expiryStatus != ExpiryStatus.GOOD
        }
}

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
    val billing = BillingManager(appContext, cloudSync)

    private val _uiState = MutableStateFlow(loadInitialState())
    val uiState: StateFlow<AptechkaUiState> = _uiState.asStateFlow()

    private var latestMedicines: List<Medicine> = emptyList()
    private var latestIntakes: List<IntakeItem> = emptyList()
    private var latestLogs: List<IntakeLogEntry> = emptyList()

    private fun loadInitialState(): AptechkaUiState {
        val devId = prefs.getString("device_uuid", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("device_uuid", it).apply()
        }
        val savedActiveKit = prefs.getString("active_kit_name", "Дом")?.trim().orEmpty().ifBlank { "Дом" }
        val savedTheme = prefs.getString("theme_mode", "dark") ?: "dark"
        val tier = migrateLegacyProIfNeeded()

        return AptechkaUiState(
            activeKit = savedActiveKit,
            themeMode = savedTheme,
            subscriptionTier = tier,
            aiScansUsed = prefs.getInt("ai_scans_used", 0),
            expiryNotificationsEnabled = prefs.getBoolean("expiry_notifications_enabled", true),
            intakeAlarmsEnabled = prefs.getBoolean("intake_alarms_enabled", true),
            deviceId = devId,
            familyCode = cloudSync.savedFamilyCode,
            isFamilyLinked = cloudSync.isFamilyLinked
        )
    }

    private fun migrateLegacyProIfNeeded(): SubscriptionTier {
        val billingPrefs = appContext.getSharedPreferences("aptechka_billing_prefs", Context.MODE_PRIVATE)
        if (!billingPrefs.contains("active_tier") && prefs.getBoolean("is_pro", false)) {
            billingPrefs.edit().putString("active_tier", SubscriptionTier.PRO_LIFETIME.name).apply()
        }
        return billing.currentTier()
    }

    init {
        viewModelScope.launch {
            seedDatabaseIfFirstLaunch()
            ExpiryCheckWorker.scheduleDaily(appContext)
            runCatching { cloudSync.ensureAccessToken() }
        }

        viewModelScope.launch {
            medicineDao.getAllMedicines().collectLatest { list ->
                latestMedicines = list
                _uiState.value = _uiState.value.copy(medicines = list)
                if (list.isNotEmpty() && _uiState.value.expiryNotificationsEnabled) {
                    ExpiryNotificationHelper.checkAndNotifyExpiringMedicines(appContext, list)
                }
            }
        }

        viewModelScope.launch {
            intakeDao.getAllIntake().collectLatest { list ->
                latestIntakes = list
                _uiState.value = _uiState.value.copy(intakeItems = list)
                IntakeAlarmScheduler.rescheduleAll(appContext, list)
            }
        }

        viewModelScope.launch {
            intakeLogDao.getRecentLogs().collectLatest { logs ->
                latestLogs = logs
                _uiState.value = _uiState.value.copy(recentLogs = logs)
            }
        }

        viewModelScope.launch {
            shoppingDao.getAllManualItems().collectLatest { items ->
                _uiState.value = _uiState.value.copy(manualShoppingItems = items)
            }
        }

        viewModelScope.launch {
            kitDao.getAllKits().collectLatest { kitList ->
                val resolvedKits = if (kitList.isEmpty()) {
                    listOf(MedicineKit(name = "Дом", sortOrder = 0))
                } else {
                    kitList
                }
                val currentActive = _uiState.value.activeKit
                val nextActive = if (resolvedKits.any { it.name.equals(currentActive, ignoreCase = true) }) {
                    currentActive
                } else {
                    resolvedKits.first().name
                }
                _uiState.value = _uiState.value.copy(kits = resolvedKits, activeKit = nextActive)
            }
        }
    }

    private suspend fun seedDatabaseIfFirstLaunch() {
        if (!prefs.getBoolean("db_seeded_v6", false)) {
            if (kitDao.getAllKitsOnce().isEmpty()) {
                kitDao.insert(MedicineKit(name = "Дом", sortOrder = 0))
            }
            if (medicineDao.getAllMedicinesOnce().isEmpty()) {
                medicineDao.insertAll(sampleMedicines())
            }
            if (intakeDao.getAllIntakeOnce().isEmpty()) {
                intakeDao.insertAll(sampleIntakeItems())
            }
            if (!prefs.getBoolean("shopping_seeded_v6", false)) {
                shoppingDao.insert(ManualShoppingItem(title = "Бинт стерильный"))
                shoppingDao.insert(ManualShoppingItem(title = "Пластырь бактерицидный"))
                prefs.edit().putBoolean("shopping_seeded_v6", true).apply()
            }
            prefs.edit().putBoolean("db_seeded_v6", true).apply()
        }
    }

    fun clearStatusBanner() {
        _uiState.value = _uiState.value.copy(statusBannerMessage = null)
    }

    fun setThemeMode(mode: String) {
        prefs.edit().putString("theme_mode", mode).apply()
        _uiState.value = _uiState.value.copy(themeMode = mode)
    }

    fun selectKit(kitName: String) {
        val clean = kitName.trim().ifBlank { "Дом" }
        prefs.edit().putString("active_kit_name", clean).apply()
        _uiState.value = _uiState.value.copy(activeKit = clean)
    }

    fun createKit(rawName: String) {
        val clean = rawName.trim()
        if (clean.isEmpty()) return
        if (!_uiState.value.isPro) {
            _uiState.value = _uiState.value.copy(statusBannerMessage = "Несколько аптечек доступны в PRO")
            return
        }
        viewModelScope.launch {
            val exists = kitDao.getAllKitsOnce().any { it.name.equals(clean, ignoreCase = true) }
            if (!exists) {
                val nextOrder = (kitDao.getAllKitsOnce().maxOfOrNull { it.sortOrder } ?: 0) + 1
                kitDao.insert(MedicineKit(name = clean, sortOrder = nextOrder))
            }
            selectKit(clean)
        }
    }

    fun deleteKit(kitName: String) {
        if (kitName == "Дом" || !_uiState.value.isPro) return
        viewModelScope.launch {
            medicineDao.moveKitMedicines(oldKitName = kitName, newKitName = "Дом")
            kitDao.deleteByName(kitName)
            if (_uiState.value.activeKit.equals(kitName, ignoreCase = true)) {
                selectKit("Дом")
            }
        }
    }

    fun addMedicine(medicine: Medicine) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val prepared = medicine.copy(
                remoteId = medicine.remoteId.ifBlank { UUID.randomUUID().toString() },
                updatedAtEpochMs = now
            )
            medicineDao.insert(prepared)
            if (_uiState.value.isFamilyPlus && _uiState.value.isFamilyLinked) {
                syncFamilyInternal(silent = true)
            }
        }
    }

    fun changeMedicineQuantity(id: Long, delta: Double) {
        viewModelScope.launch {
            medicineDao.changeQuantity(id = id, delta = delta)
        }
    }

    fun updateMedicinePhoto(medicine: Medicine, newPath: String) {
        viewModelScope.launch {
            medicine.photoPath?.takeIf { it != newPath }?.let { old ->
                runCatching { File(old).delete() }
            }
            medicineDao.updatePhoto(medicine.id, newPath)
        }
    }

    fun markMedicineOpened(medicineId: Long, shelfDays: Int) {
        viewModelScope.launch {
            medicineDao.markOpened(
                id = medicineId,
                openedEpochDay = LocalDate.now().toEpochDay(),
                shelfDays = shelfDays
            )
            _uiState.value = _uiState.value.copy(
                statusBannerMessage = "Отмечено вскрытие сегодня (срок: $shelfDays дн.)"
            )
        }
    }

    fun deleteMedicine(medicine: Medicine) {
        viewModelScope.launch {
            medicine.photoPath?.let { path ->
                runCatching { File(path).delete() }
            }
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
                    updatedAtEpochMs = System.currentTimeMillis()
                )
            )
        }
    }

    fun addManualShoppingItem(title: String, note: String = "") {
        val clean = title.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            shoppingDao.insert(ManualShoppingItem(title = clean, note = note.trim(), checked = false))
        }
    }

    fun toggleShoppingItemChecked(item: ManualShoppingItem) {
        viewModelScope.launch {
            shoppingDao.update(item.copy(checked = !item.checked))
        }
    }

    fun deleteShoppingItem(item: ManualShoppingItem) {
        viewModelScope.launch {
            shoppingDao.delete(item)
        }
    }

    fun clearCheckedShoppingItems() {
        viewModelScope.launch {
            shoppingDao.deleteChecked()
        }
    }

    fun saveCourse(generatedItems: List<IntakeItem>, missingStock: Double, unit: String, medicineName: String) {
        viewModelScope.launch {
            intakeDao.insertAll(generatedItems)
            if (_uiState.value.isPro && missingStock > 0.0) {
                val qtyLabel = formatQuantityValue(missingStock)
                shoppingDao.insert(
                    ManualShoppingItem(
                        title = "$medicineName (+$qtyLabel$unit к курсу)",
                        note = "Авто-добавлено из расчёта курса",
                        checked = false
                    )
                )
                _uiState.value = _uiState.value.copy(
                    statusBannerMessage = "Курс запущен, нехватка (+$qtyLabel$unit) добавлена в список покупок"
                )
            } else {
                _uiState.value = _uiState.value.copy(statusBannerMessage = "Курс приёма запущен")
            }
        }
    }

    fun addPrescribedCourses(createdItems: List<IntakeItem>) {
        viewModelScope.launch {
            intakeDao.insertAll(createdItems)
            _uiState.value = _uiState.value.copy(statusBannerMessage = "Назначения добавлены в расписание")
        }
    }

    fun toggleIntakeTaken(item: IntakeItem) {
        val todayEpoch = LocalDate.now().toEpochDay()
        val currentlyTaken = item.isTakenOn(todayEpoch)
        val becomingTaken = !currentlyTaken
        val doseAmount = parseDoseAmount(item.doseText)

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
            } else if (item.id > 0L) {
                intakeLogDao.deleteForItemOnDay(item.id, todayEpoch)
            }
            item.medicineId?.let { medId ->
                medicineDao.changeQuantity(
                    id = medId,
                    delta = if (becomingTaken) -doseAmount else doseAmount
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

    fun consumeAiScan() {
        if (_uiState.value.isPro) return
        val nextUsed = _uiState.value.aiScansUsed + 1
        prefs.edit().putInt("ai_scans_used", nextUsed).apply()
        _uiState.value = _uiState.value.copy(aiScansUsed = nextUsed)
    }

    fun setExpiryNotificationsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("expiry_notifications_enabled", enabled).apply()
        _uiState.value = _uiState.value.copy(expiryNotificationsEnabled = enabled)
        if (enabled && latestMedicines.isNotEmpty()) {
            ExpiryNotificationHelper.checkAndNotifyExpiringMedicines(appContext, latestMedicines)
        }
    }

    fun setIntakeAlarmsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("intake_alarms_enabled", enabled).apply()
        _uiState.value = _uiState.value.copy(intakeAlarmsEnabled = enabled)
        IntakeAlarmScheduler.rescheduleAll(appContext, latestIntakes)
    }

    fun exportPdfReport() {
        viewModelScope.launch {
            val res = PdfReportExporter.generateAndShareReport(appContext, latestIntakes, latestLogs)
            res.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    statusBannerMessage = err.localizedMessage ?: "Не удалось сформировать PDF-отчёт"
                )
            }
        }
    }

    fun debugSetTier(tier: SubscriptionTier) {
        if (!BuildConfig.DEBUG) return
        billing.debugSetTier(tier)
        _uiState.value = _uiState.value.copy(subscriptionTier = tier)
    }

    fun createFamilyGroup() {
        if (!_uiState.value.isFamilyPlus) {
            _uiState.value = _uiState.value.copy(
                familyStatusMessage = "Семейное облако доступно в тарифе Семейный Plus"
            )
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSyncingFamily = true, familyStatusMessage = null)
            val res = cloudSync.createFamilyGroup()
            _uiState.value = _uiState.value.copy(
                isSyncingFamily = false,
                familyCode = res.inviteCode ?: cloudSync.savedFamilyCode,
                isFamilyLinked = cloudSync.isFamilyLinked,
                familyStatusMessage = res.message
            )
            if (res.success) {
                syncFamilyInternal(silent = true)
            }
        }
    }

    fun joinFamilyGroup(inviteCode: String) {
        if (!_uiState.value.isFamilyPlus) {
            _uiState.value = _uiState.value.copy(
                familyStatusMessage = "Семейное облако доступно в тарифе Семейный Plus"
            )
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSyncingFamily = true, familyStatusMessage = null)
            val res = cloudSync.joinFamilyGroup(inviteCode)
            _uiState.value = _uiState.value.copy(
                isSyncingFamily = false,
                familyCode = res.inviteCode ?: cloudSync.savedFamilyCode,
                isFamilyLinked = cloudSync.isFamilyLinked,
                familyStatusMessage = res.message
            )
            if (res.success) {
                syncFamilyInternal(silent = true)
            }
        }
    }

    fun leaveFamilyGroup() {
        cloudSync.leaveFamilyGroup()
        _uiState.value = _uiState.value.copy(
            familyCode = "",
            isFamilyLinked = false,
            familyStatusMessage = "Вы вышли из семейной группы"
        )
    }

    fun syncFamilyNow() {
        viewModelScope.launch {
            syncFamilyInternal(silent = false)
        }
    }

    private suspend fun syncFamilyInternal(silent: Boolean) {
        if (!_uiState.value.isFamilyPlus || !_uiState.value.isFamilyLinked) return
        if (!silent) {
            _uiState.value = _uiState.value.copy(isSyncingFamily = true)
        }
        val res: FamilySyncResult = cloudSync.syncMedicines(medicineDao)
        _uiState.value = _uiState.value.copy(
            isSyncingFamily = false,
            familyStatusMessage = if (silent && !res.success) _uiState.value.familyStatusMessage else res.message
        )
    }
}
