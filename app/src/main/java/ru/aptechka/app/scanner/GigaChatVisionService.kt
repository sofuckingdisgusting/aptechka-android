package ru.aptechka.app.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import ru.aptechka.app.config.AppConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class GrlsSuggestion(
    val name: String,
    val activeSubstance: String,
    val dosageForm: String,
    val unit: String,
    val isRx: Boolean
)

data class GrlsSearchOutcome(
    val items: List<GrlsSuggestion> = emptyList(),
    val errorHint: String? = null
)

data class AiMedicineData(
    val name: String,
    val activeSubstance: String = "",
    val dosageNote: String = "",
    val expiryMonth: Int? = null,
    val expiryYear: Int? = null,
    val quantity: Int? = null,
    val unit: String = "шт.",
    val tags: List<String> = emptyList(),
    val fromCache: Boolean = false
)

data class AnalogSuggestion(
    val name: String,
    val type: String,
    val note: String
)

data class AnalogsResponse(
    val activeSubstance: String,
    val analogs: List<AnalogSuggestion>
)

data class CompatibilityWarning(
    val severity: String,
    val title: String,
    val detail: String
)

data class CompatibilityReport(
    val summary: String,
    val warnings: List<CompatibilityWarning>
)

data class PrescribedCourseDraft(
    val medicineName: String,
    val doseText: String,
    val timesPerDay: Int,
    val times: List<String>,
    val durationDays: Int,
    val note: String
)

sealed class GigaChatResult {
    data class Success(val data: AiMedicineData) : GigaChatResult()
    data class Error(val message: String) : GigaChatResult()
}

sealed class AnalogsResult {
    data class Success(val data: AnalogsResponse) : AnalogsResult()
    data class Error(val message: String) : AnalogsResult()
}

sealed class CompatibilityResult {
    data class Success(val report: CompatibilityReport) : CompatibilityResult()
    data class Error(val message: String) : CompatibilityResult()
}

sealed class PrescriptionScanResult {
    data class Success(val items: List<PrescribedCourseDraft>) : PrescriptionScanResult()
    data class Error(val message: String) : PrescriptionScanResult()
}

private data class HttpResponsePayload(
    val code: Int,
    val body: String
)

object GigaChatVisionService {

    suspend fun searchGrls(
        query: String,
        accessToken: String? = null
    ): GrlsSearchOutcome = withContext(Dispatchers.IO) {
        if (!AppConfig.isSupabaseConfigured) {
            return@withContext GrlsSearchOutcome(errorHint = "Не задан SUPABASE_URL в сборке")
        }
        val clean = query.trim()
        if (clean.length < 2) return@withContext GrlsSearchOutcome()

        // 1. Пробуем поиск через Edge Function
        val edgeAttempt = runCatching {
            val payload = JSONObject().apply {
                put("mode", "grls_search")
                put("query", clean)
            }.toString()
            val resp = postJson(payload, timeoutMs = 8_000, accessToken = accessToken)
            if (resp.code in 200..299 && resp.body.isNotBlank()) {
                val root = extractJsonObject(resp.body)
                val arr = root?.optJSONArray("items")
                if (arr != null) {
                    return@runCatching GrlsSearchOutcome(items = parseGrlsArray(arr))
                }
            }
            null
        }.getOrNull()

        if (edgeAttempt != null) {
            return@withContext edgeAttempt
        }

        // 2. Прямой резервный запрос к таблице grls_reference через PostgREST
        runCatching {
            val tokens = clean.replace(Regex("[,()*%\\\\]"), " ")
                .trim()
                .split(Regex("\\s+"))
                .filter { it.length >= 2 }
                .take(3)
            if (tokens.isEmpty()) return@runCatching GrlsSearchOutcome()

            val andParts = tokens.joinToString(",") { tok ->
                val enc = URLEncoder.encode(tok, "UTF-8")
                "or(name.ilike.*$enc*,active_substance.ilike.*$enc*,dosage_form.ilike.*$enc*)"
            }
            val restUrl = "${AppConfig.supabaseUrl.trimEnd('/')}/rest/v1/grls_reference" +
                "?select=name,active_substance,dosage_form,unit,is_rx" +
                "&and=($andParts)" +
                "&limit=10"

            val conn = (URL(restUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/json")
                if (AppConfig.supabaseAnonKey.isNotBlank()) {
                    setRequestProperty("apikey", AppConfig.supabaseAnonKey)
                }
                val bearer = accessToken?.takeIf { it.isNotBlank() } ?: AppConfig.supabaseAnonKey
                if (bearer.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $bearer")
                }
            }
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code in 200..299 && body.trim().startsWith("[")) {
                    val arr = JSONArray(body)
                    GrlsSearchOutcome(items = parseGrlsArray(arr))
                } else {
                    GrlsSearchOutcome(errorHint = "Справочник ГРЛС недоступен (HTTP $code)")
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { err ->
            GrlsSearchOutcome(errorHint = "Нет связи со справочником ГРЛС: ${err.localizedMessage ?: "ошибка сети"}")
        }
    }

    private fun parseGrlsArray(arr: JSONArray): List<GrlsSuggestion> = buildList {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val itemName = obj.optString("name").trim()
            if (itemName.isNotBlank()) {
                val subst = obj.optString("activeSubstance").ifBlank {
                    obj.optString("active_substance")
                }.trim()
                val form = obj.optString("dosageForm").ifBlank {
                    obj.optString("dosage_form")
                }.trim()
                val rx = if (obj.has("isRx")) obj.optBoolean("isRx", false) else obj.optBoolean("is_rx", false)
                add(
                    GrlsSuggestion(
                        name = itemName,
                        activeSubstance = subst,
                        dosageForm = form,
                        unit = obj.optString("unit", "шт.").trim().ifBlank { "шт." },
                        isRx = rx
                    )
                )
            }
        }
    }

    suspend fun lookupBarcodeInCloudCache(
        barcode: String,
        accessToken: String? = null
    ): AiMedicineData? = withContext(Dispatchers.IO) {
        if (!AppConfig.isSupabaseConfigured) return@withContext null
        val digits = barcode.filter { it.isDigit() }
        if (digits.length < 8) return@withContext null

        runCatching {
            val payload = JSONObject().apply {
                put("mode", "barcode_lookup")
                put("barcode", digits)
            }.toString()
            val resp = postJson(payload, timeoutMs = 8_000, accessToken = accessToken)
            if (resp.code !in 200..299 || resp.body.isBlank()) return@runCatching null
            when (val parsed = parseAiJson(resp.body)) {
                is GigaChatResult.Success -> parsed.data.copy(fromCache = true)
                is GigaChatResult.Error -> null
            }
        }.getOrNull()
    }

    suspend fun checkCompatibility(
        courses: List< Triple< String, String, Int > >,
        accessToken: String? = null
    ): CompatibilityResult = withContext(Dispatchers.IO) {
        if (!AppConfig.isSupabaseConfigured) {
            return@withContext CompatibilityResult.Error("Не указан URL функции Supabase")
        }
        try {
            val arr = JSONArray()
            courses.forEach { (medName, dose, count) ->
                arr.put(
                    JSONObject().apply {
                        put("name", medName)
                        put("dose", dose)
                        put("timesPerDay", count)
                    }
                )
            }
            val payload = JSONObject().apply {
                put("mode", "compatibility")
                put("courses", arr)
            }.toString()

            val resp = postJson(payload, timeoutMs = 25_000, accessToken = accessToken)
            val json = extractJsonObject(resp.body)
                ?: return@withContext CompatibilityResult.Error("Некорректный ответ сервера (HTTP ${resp.code})")
            val err = json.optString("error")
            if (err.isNotBlank()) return@withContext CompatibilityResult.Error(err)

            val warnArr = json.optJSONArray("warnings")
            val warnings = buildList {
                if (warnArr != null) {
                    for (i in 0 until warnArr.length()) {
                        val w = warnArr.optJSONObject(i) ?: continue
                        add(
                            CompatibilityWarning(
                                severity = w.optString("severity", "info"),
                                title = w.optString("title").trim(),
                                detail = w.optString("detail").trim()
                            )
                        )
                    }
                }
            }
            CompatibilityResult.Success(
                CompatibilityReport(
                    summary = json.optString("summary", "Проверка завершена").trim(),
                    warnings = warnings
                )
            )
        } catch (e: Exception) {
            CompatibilityResult.Error("Ошибка сети: ${e.localizedMessage ?: "нет соединения"}")
        }
    }

    suspend fun scanPrescriptionPhoto(
        photoPath: String,
        accessToken: String? = null
    ): PrescriptionScanResult = withContext(Dispatchers.IO) {
        if (!AppConfig.isSupabaseConfigured) {
            return@withContext PrescriptionScanResult.Error("Не указан URL функции Supabase")
        }
        try {
            val jpegBytes = prepareCompressedJpeg(photoPath)
                ?: return@withContext PrescriptionScanResult.Error("Не удалось обработать фото рецепта")
            val base64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)

            val payload = JSONObject().apply {
                put("mode", "prescription")
                put("imageBase64", base64)
            }.toString()

            val resp = postJson(payload, timeoutMs = 35_000, accessToken = accessToken)
            val json = extractJsonObject(resp.body)
                ?: return@withContext PrescriptionScanResult.Error("Не удалось разобрать ответ ИИ (HTTP ${resp.code})")
            val err = json.optString("error")
            if (err.isNotBlank()) return@withContext PrescriptionScanResult.Error(err)

            val arr = json.optJSONArray("prescriptions")
            val drafts = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val medName = obj.optString("medicineName").trim()
                        if (medName.isBlank()) continue
                        val count = obj.optInt("timesPerDay", 1).coerceIn(1, 4)
                        val timesArr = obj.optJSONArray("times")
                        val times = buildList {
                            if (timesArr != null) {
                                for (tIdx in 0 until timesArr.length()) {
                                    val tStr = timesArr.optString(tIdx).trim()
                                    if (tStr.isNotBlank()) add(tStr)
                                }
                            }
                            val defaults = listOf("09:00", "14:00", "20:00", "22:00")
                            while (size < count) {
                                add(defaults[size])
                            }
                        }.take(count)

                        add(
                            PrescribedCourseDraft(
                                medicineName = medName,
                                doseText = obj.optString("doseText", "1 таб.").trim().ifBlank { "1 таб." },
                                timesPerDay = count,
                                times = times,
                                durationDays = obj.optInt("durationDays", 7).coerceIn(1, 180),
                                note = obj.optString("note", "По назначению").trim()
                            )
                        )
                    }
                }
            }

            if (drafts.isEmpty()) {
                PrescriptionScanResult.Error("Назначения на фото не распознаны")
            } else {
                PrescriptionScanResult.Success(drafts)
            }
        } catch (e: Exception) {
            PrescriptionScanResult.Error("Ошибка сети: ${e.localizedMessage ?: "нет соединения"}")
        }
    }

    suspend fun findAnalogs(
        medicineName: String,
        activeSubstance: String,
        accessToken: String? = null
    ): AnalogsResult = withContext(Dispatchers.IO) {
        if (!AppConfig.isSupabaseConfigured) {
            return@withContext AnalogsResult.Error("Не указан URL функции Supabase")
        }

        try {
            val requestPayload = JSONObject().apply {
                put("mode", "analogs")
                put("medicineName", medicineName)
                put("activeSubstance", activeSubstance)
            }.toString()

            val resp = postJson(requestPayload, timeoutMs = 25_000, accessToken = accessToken)
            val json = extractJsonObject(resp.body)
                ?: return@withContext AnalogsResult.Error("Не удалось разобрать ответ сервера (HTTP ${resp.code})")
            val errorMsg = json.optString("error")
            if (errorMsg.isNotBlank()) {
                return@withContext AnalogsResult.Error(errorMsg)
            }

            val resolvedSubstance = json.optString("activeSubstance").ifBlank { activeSubstance }
            val arr = json.optJSONArray("analogs")
            val list = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val itemName = item.optString("name").trim()
                        if (itemName.isNotBlank()) {
                            add(
                                AnalogSuggestion(
                                    name = itemName,
                                    type = item.optString("type").ifBlank { "Полный аналог" },
                                    note = item.optString("note").trim()
                                )
                            )
                        }
                    }
                }
            }

            if (list.isEmpty()) {
                AnalogsResult.Error("Полные аналоги по действующему веществу не найдены")
            } else {
                AnalogsResult.Success(AnalogsResponse(resolvedSubstance, list))
            }
        } catch (e: Exception) {
            AnalogsResult.Error("Ошибка сети: ${e.localizedMessage ?: "нет соединения"}")
        }
    }

    suspend fun analyzeMedicinePhoto(
        photoPath: String,
        barcode: String = "",
        deviceId: String = "",
        skipCache: Boolean = false,
        accessToken: String? = null
    ): GigaChatResult = withContext(Dispatchers.IO) {
        if (!AppConfig.isSupabaseConfigured) {
            return@withContext GigaChatResult.Error("Не указан URL функции Supabase")
        }

        try {
            val jpegBytes = prepareCompressedJpeg(photoPath)
                ?: return@withContext GigaChatResult.Error("Не удалось обработать фото упаковки")

            val base64Image = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
            val requestPayload = JSONObject().apply {
                put("imageBase64", base64Image)
                if (barcode.isNotBlank()) put("barcode", barcode)
                if (deviceId.isNotBlank()) put("deviceId", deviceId)
                if (skipCache) put("skipCache", true)
            }.toString()

            val resp = postJson(requestPayload, timeoutMs = 40_000, accessToken = accessToken)
            if (resp.body.isBlank()) {
                return@withContext GigaChatResult.Error("Пустой ответ от сервера (HTTP ${resp.code})")
            }

            parseAiJson(resp.body)
        } catch (e: Exception) {
            GigaChatResult.Error("Ошибка сети: ${e.localizedMessage ?: "нет соединения"}")
        }
    }

    private fun postJson(
        payload: String,
        timeoutMs: Int,
        accessToken: String?
    ): HttpResponsePayload {
        val conn = (URL(AppConfig.scannerFunctionUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = timeoutMs
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-App-Client", "ru.aptechka.android")
            if (AppConfig.supabaseAnonKey.isNotBlank()) {
                setRequestProperty("apikey", AppConfig.supabaseAnonKey)
            }
            val bearer = accessToken?.takeIf { it.isNotBlank() } ?: AppConfig.supabaseAnonKey
            if (bearer.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $bearer")
            }
        }
        return try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            HttpResponsePayload(code = code, body = body)
        } finally {
            conn.disconnect()
        }
    }

    private fun extractJsonObject(raw: String): JSONObject? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start == -1 || end <= start) return null
        return runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
    }

    private fun parseAiJson(rawContent: String): GigaChatResult {
        val json = extractJsonObject(rawContent)
            ?: return GigaChatResult.Error("Не удалось разобрать ответ сервера")

        return runCatching {
            val errorMsg = json.optString("error")
            if (errorMsg.isNotBlank()) {
                return@runCatching GigaChatResult.Error(errorMsg)
            }
            val gatewayMsg = json.optString("message")
            if (gatewayMsg.isNotBlank() && json.optString("name").isBlank()) {
                return@runCatching GigaChatResult.Error("Ошибка шлюза Supabase: $gatewayMsg")
            }

            val name = json.optString("name").trim()
            if (name.isBlank()) {
                return@runCatching GigaChatResult.Error("Не удалось прочитать название препарата")
            }

            val month = if (json.isNull("expiryMonth")) null else json.optInt("expiryMonth", -1).takeIf { it in 1..12 }
            val year = if (json.isNull("expiryYear")) null else json.optInt("expiryYear", -1).takeIf { it in 2024..2045 }
            val qty = if (json.isNull("quantity")) null else json.optInt("quantity", -1).takeIf { it > 0 }

            val allowedTags = setOf("Боль", "Температура", "Простуда", "ЖКТ", "Аллергия")
            val tagsArray = json.optJSONArray("tags")
            val tags = buildList {
                if (tagsArray != null) {
                    for (i in 0 until tagsArray.length()) {
                        val tag = tagsArray.optString(i).trim()
                        if (tag in allowedTags) add(tag)
                    }
                }
            }

            GigaChatResult.Success(
                AiMedicineData(
                    name = name,
                    activeSubstance = json.optString("activeSubstance").trim(),
                    dosageNote = json.optString("dosageNote").trim(),
                    expiryMonth = month,
                    expiryYear = year,
                    quantity = qty,
                    unit = json.optString("unit").trim().ifBlank { "шт." },
                    tags = tags,
                    fromCache = json.optBoolean("fromCache", false)
                )
            )
        }.getOrElse {
            GigaChatResult.Error("Ошибка обработки ответа ИИ")
        }
    }

    private fun prepareCompressedJpeg(photoPath: String): ByteArray? {
        val file = File(photoPath)
        if (!file.exists()) return null

        val maxSide = 1440

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(photoPath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var inSampleSize = 1
        while (bounds.outWidth / inSampleSize > maxSide * 2 || bounds.outHeight / inSampleSize > maxSide * 2) {
            inSampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val sampled = BitmapFactory.decodeFile(photoPath, decodeOptions) ?: return null
        val rotated = rotateByExif(sampled, photoPath)
        if (rotated !== sampled) {
            sampled.recycle()
        }

        val width = rotated.width
        val height = rotated.height
        val scaled = if (width > maxSide || height > maxSide) {
            val ratio = maxSide.toFloat() / maxOf(width, height)
            val targetW = (width * ratio).toInt().coerceAtLeast(1)
            val targetH = (height * ratio).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(rotated, targetW, targetH, true).also {
                if (it !== rotated) rotated.recycle()
            }
        } else {
            rotated
        }

        return try {
            ByteArrayOutputStream().use { stream ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 88, stream)
                stream.toByteArray()
            }
        } finally {
            if (!scaled.isRecycled) {
                scaled.recycle()
            }
        }
    }

    private fun rotateByExif(bitmap: Bitmap, path: String): Bitmap {
        val orientation = runCatching {
            ExifInterface(path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val angle = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bitmap
        }

        val matrix = Matrix().apply { postRotate(angle) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}
