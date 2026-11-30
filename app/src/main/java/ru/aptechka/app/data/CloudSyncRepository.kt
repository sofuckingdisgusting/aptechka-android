package ru.aptechka.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import ru.aptechka.app.config.AppConfig
import ru.aptechka.app.model.Medicine
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

data class AuthSession(
    val accessToken: String,
    val userId: String,
    val expiresAtMs: Long
)

data class FamilySyncResult(
    val success: Boolean,
    val message: String,
    val inviteCode: String? = null,
    val pushedCount: Int = 0,
    val pulledCount: Int = 0
)

class CloudSyncRepository(context: Context) {

    private val prefs = context.getSharedPreferences("aptechka_cloud_prefs", Context.MODE_PRIVATE)

    val savedFamilyCode: String
        get() = prefs.getString("family_invite_code", "") ?: ""

    val savedFamilyGroupId: String
        get() = prefs.getString("family_group_id", "") ?: ""

    val isFamilyLinked: Boolean
        get() = savedFamilyGroupId.isNotBlank() && savedFamilyCode.isNotBlank()

    suspend fun ensureAccessToken(): String? = withContext(Dispatchers.IO) {
        if (!AppConfig.isSupabaseConfigured || AppConfig.supabaseAnonKey.isBlank()) {
            return@withContext null
        }

        val cachedToken = prefs.getString("sb_access_token", null)
        val cachedExpiry = prefs.getLong("sb_expires_at_ms", 0L)
        if (!cachedToken.isNullOrBlank() && System.currentTimeMillis() < cachedExpiry - 60_000L) {
            return@withContext cachedToken
        }

        val refreshToken = prefs.getString("sb_refresh_token", null)
        if (!refreshToken.isNullOrBlank()) {
            refreshSession(refreshToken)?.let { return@withContext it.accessToken }
        }

        signInAnonymously()?.accessToken
    }

    private fun signInAnonymously(): AuthSession? {
        return runCatching {
            val conn = (URL("${AppConfig.supabaseUrl}/auth/v1/signup").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("apikey", AppConfig.supabaseAnonKey)
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) return null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                parseAndSaveSession(body)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun refreshSession(refreshToken: String): AuthSession? {
        return runCatching {
            val payload = JSONObject().put("refresh_token", refreshToken).toString()
            val conn = (URL("${AppConfig.supabaseUrl}/auth/v1/token?grant_type=refresh_token").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("apikey", AppConfig.supabaseAnonKey)
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) return null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                parseAndSaveSession(body)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun parseAndSaveSession(jsonText: String): AuthSession? {
        val json = JSONObject(jsonText)
        val token = json.optString("access_token")
        val refresh = json.optString("refresh_token")
        val expiresInSec = json.optLong("expires_in", 3600L)
        val userId = json.optJSONObject("user")?.optString("id").orEmpty()
        if (token.isBlank()) return null

        val expiresAtMs = System.currentTimeMillis() + expiresInSec * 1000L
        prefs.edit()
            .putString("sb_access_token", token)
            .putString("sb_refresh_token", refresh)
            .putString("sb_user_id", userId)
            .putLong("sb_expires_at_ms", expiresAtMs)
            .apply()

        return AuthSession(token, userId, expiresAtMs)
    }

    suspend fun createFamilyGroup(): FamilySyncResult = withContext(Dispatchers.IO) {
        val token = ensureAccessToken()
            ?: return@withContext FamilySyncResult(false, "Не задан SUPABASE_ANON_KEY в сборке")

        val code = UUID.randomUUID().toString().replace("-", "").take(6).uppercase()
        val payload = JSONObject().apply {
            put("mode", "family_create")
            put("inviteCode", code)
        }.toString()

        val resp = callEdgeFunction(token, payload)
            ?: return@withContext FamilySyncResult(false, "Сервер синхронизации недоступен")
        val err = resp.optString("error")
        if (err.isNotBlank()) return@withContext FamilySyncResult(false, err)

        val groupId = resp.optString("groupId")
        val finalCode = resp.optString("inviteCode").ifBlank { code }
        if (groupId.isBlank()) return@withContext FamilySyncResult(false, "Не удалось создать семейную группу")

        prefs.edit()
            .putString("family_group_id", groupId)
            .putString("family_invite_code", finalCode)
            .apply()

        FamilySyncResult(true, "Семейная аптечка создана", inviteCode = finalCode)
    }

    suspend fun joinFamilyGroup(inviteCode: String): FamilySyncResult = withContext(Dispatchers.IO) {
        val cleanCode = inviteCode.trim().uppercase()
        if (cleanCode.length < 4) {
            return@withContext FamilySyncResult(false, "Введите корректный код приглашения")
        }
        val token = ensureAccessToken()
            ?: return@withContext FamilySyncResult(false, "Не задан SUPABASE_ANON_KEY в сборке")

        val payload = JSONObject().apply {
            put("mode", "family_join")
            put("inviteCode", cleanCode)
        }.toString()

        val resp = callEdgeFunction(token, payload)
            ?: return@withContext FamilySyncResult(false, "Сервер синхронизации недоступен")
        val err = resp.optString("error")
        if (err.isNotBlank()) return@withContext FamilySyncResult(false, err)

        val groupId = resp.optString("groupId")
        if (groupId.isBlank()) return@withContext FamilySyncResult(false, "Группа с таким кодом не найдена")

        prefs.edit()
            .putString("family_group_id", groupId)
            .putString("family_invite_code", cleanCode)
            .apply()

        FamilySyncResult(true, "Вы подключились к семейной аптечке", inviteCode = cleanCode)
    }

    fun leaveFamilyGroup() {
        prefs.edit()
            .remove("family_group_id")
            .remove("family_invite_code")
            .apply()
    }

    suspend fun syncMedicines(medicineDao: MedicineDao): FamilySyncResult = withContext(Dispatchers.IO) {
        val groupId = savedFamilyGroupId
        if (groupId.isBlank()) {
            return@withContext FamilySyncResult(false, "Сначала создай или вступи в семейную группу")
        }
        val token = ensureAccessToken()
            ?: return@withContext FamilySyncResult(false, "Не удалось авторизоваться в облаке")

        val localList = medicineDao.getAllMedicinesOnce()
        val arr = JSONArray()
        localList.forEach { med ->
            val rId = med.remoteId.ifBlank { UUID.randomUUID().toString() }
            val updatedMs = if (med.updatedAtEpochMs > 0L) med.updatedAtEpochMs else System.currentTimeMillis()
            if (med.remoteId.isBlank() || med.updatedAtEpochMs == 0L) {
                medicineDao.update(med.copy(remoteId = rId, updatedAtEpochMs = updatedMs))
            }
            arr.put(
                JSONObject().apply {
                    put("remoteId", rId)
                    put("name", med.name)
                    put("activeSubstance", med.activeSubstance)
                    put("dosageNote", med.dosageNote)
                    put("quantity", med.quantity)
                    put("unit", med.unit)
                    put("expiryEpochDay", med.expiryEpochDay)
                    put("tagsCsv", med.tagsCsv)
                    put("barcode", med.barcode)
                    put("kitName", med.kitName)
                    if (med.openedEpochDay != null) put("openedEpochDay", med.openedEpochDay)
                    if (med.shelfLifeAfterOpenDays != null) put("shelfLifeAfterOpenDays", med.shelfLifeAfterOpenDays)
                    put("updatedAtEpochMs", updatedMs)
                }
            )
        }

        val payload = JSONObject().apply {
            put("mode", "family_sync")
            put("groupId", groupId)
            put("medicines", arr)
        }.toString()

        val resp = callEdgeFunction(token, payload)
            ?: return@withContext FamilySyncResult(false, "Ошибка связи с сервером")
        val err = resp.optString("error")
        if (err.isNotBlank()) return@withContext FamilySyncResult(false, err)

        val remoteArr = resp.optJSONArray("medicines")
        val localByRemote = medicineDao.getAllMedicinesOnce().associateBy { it.remoteId }
        var pulled = 0

        if (remoteArr != null) {
            for (i in 0 until remoteArr.length()) {
                val obj = remoteArr.optJSONObject(i) ?: continue
                val remoteId = obj.optString("remote_id").ifBlank { obj.optString("remoteId") }
                if (remoteId.isBlank()) continue
                val remoteUpdated = obj.optLong("updated_at_ms", obj.optLong("updatedAtEpochMs", 0L))
                val existing = localByRemote[remoteId]

                if (existing == null || remoteUpdated > existing.updatedAtEpochMs) {
                    val merged = Medicine(
                        id = existing?.id ?: 0L,
                        name = obj.optString("name").trim(),
                        activeSubstance = obj.optString("active_substance", obj.optString("activeSubstance")),
                        dosageNote = obj.optString("dosage_note", obj.optString("dosageNote")),
                        quantity = obj.optDouble("quantity", 1.0),
                        unit = obj.optString("unit", "шт."),
                        expiryEpochDay = obj.optLong("expiry_epoch_day", obj.optLong("expiryEpochDay", 0L)),
                        tagsCsv = obj.optString("tags_csv", obj.optString("tagsCsv")),
                        photoPath = existing?.photoPath,
                        barcode = obj.optString("barcode"),
                        kitName = obj.optString("kit_name", obj.optString("kitName", "Дом")).ifBlank { "Дом" },
                        openedEpochDay = if (obj.isNull("opened_epoch_day")) null else obj.optLong("opened_epoch_day"),
                        shelfLifeAfterOpenDays = if (obj.isNull("shelf_life_after_open_days")) null else obj.optInt("shelf_life_after_open_days"),
                        remoteId = remoteId,
                        updatedAtEpochMs = remoteUpdated
                    )
                    if (merged.name.isNotBlank()) {
                        medicineDao.insert(merged)
                        pulled++
                    }
                }
            }
        }

        FamilySyncResult(
            success = true,
            message = "Синхронизация завершена (отправлено: ${localList.size}, обновлено: $pulled)",
            inviteCode = savedFamilyCode,
            pushedCount = localList.size,
            pulledCount = pulled
        )
    }

    private fun callEdgeFunction(accessToken: String, payload: String): JSONObject? {
        return runCatching {
            val conn = (URL(AppConfig.scannerFunctionUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 25_000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Bearer $accessToken")
                if (AppConfig.supabaseAnonKey.isNotBlank()) {
                    setRequestProperty("apikey", AppConfig.supabaseAnonKey)
                }
            }
            try {
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() } ?: return null
                val start = text.indexOf('{')
                val end = text.lastIndexOf('}')
                if (start == -1 || end <= start) return null
                JSONObject(text.substring(start, end + 1))
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
