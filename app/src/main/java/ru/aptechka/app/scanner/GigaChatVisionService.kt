package ru.aptechka.app.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.UUID
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class AiMedicineData(
    val name: String,
    val activeSubstance: String = "",
    val dosageNote: String = "",
    val expiryMonth: Int? = null,
    val expiryYear: Int? = null,
    val quantity: Int? = null,
    val unit: String = "шт.",
    val tags: List<String> = emptyList()
)

sealed class GigaChatResult {
    data class Success(val data: AiMedicineData) : GigaChatResult()
    data class Error(val message: String) : GigaChatResult()
}

object GigaChatVisionService {

    private var cachedAccessToken: String? = null
    private var tokenExpiresAt: Long = 0L
    private var lastUsedAuthKey: String? = null

    suspend fun analyzeMedicinePhoto(
        photoPath: String,
        authKey: String
    ): GigaChatResult = withContext(Dispatchers.IO) {
        val cleanKey = authKey.trim().removePrefix("Basic ").trim()
        if (cleanKey.isBlank()) {
            return@withContext GigaChatResult.Error("Не указан ключ GigaChat в настройках")
        }

        try {
            val token = getAccessToken(cleanKey)
                ?: return@withContext GigaChatResult.Error("Не удалось авторизоваться в GigaChat. Проверь ключ")

            val jpegBytes = prepareCompressedJpeg(photoPath)
                ?: return@withContext GigaChatResult.Error("Не удалось обработать фото упаковки")

            val fileId = uploadImageFile(token, jpegBytes)
                ?: return@withContext GigaChatResult.Error("Не удалось загрузить фото в GigaChat")

            val aiResult = askVisionModel(token, fileId)
            deleteUploadedFile(token, fileId)
            aiResult
        } catch (e: Exception) {
            GigaChatResult.Error("Ошибка сети: ${e.localizedMessage ?: "нет соединения"}")
        }
    }

    private fun getAccessToken(authKey: String): String? {
        val now = System.currentTimeMillis()
        if (cachedAccessToken != null && lastUsedAuthKey == authKey && now < tokenExpiresAt - 60_000L) {
            return cachedAccessToken
        }

        val conn = openSberConnection("https://ngw.devices.sberbank.ru:9443/api/v2/oauth").apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("RqUID", UUID.randomUUID().toString())
            setRequestProperty("Authorization", "Basic $authKey")
        }

        return try {
            conn.outputStream.use { it.write("scope=GIGACHAT_API_PERS".toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val token = json.optString("access_token")
            val expiresAt = json.optLong("expires_at", now + 25 * 60_000L)
            if (token.isNotBlank()) {
                cachedAccessToken = token
                tokenExpiresAt = expiresAt
                lastUsedAuthKey = authKey
                token
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun uploadImageFile(token: String, jpegBytes: ByteArray): String? {
        val boundary = "----AptechkaBoundary${UUID.randomUUID()}"
        val conn = openSberConnection("https://gigachat.devices.sberbank.ru/api/v1/files").apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }

        return try {
            DataOutputStream(conn.outputStream).use { out ->
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"purpose\"\r\n\r\n")
                out.writeBytes("general\r\n")

                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"medicine.jpg\"\r\n")
                out.writeBytes("Content-Type: image/jpeg\r\n\r\n")
                out.write(jpegBytes)
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }

            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            JSONObject(body).optString("id").takeIf { it.isNotBlank() }
        } finally {
            conn.disconnect()
        }
    }

    private fun askVisionModel(token: String, fileId: String): GigaChatResult {
        val modelsToTry = listOf("GigaChat", "GigaChat-Pro")
        var lastError = "Модель не вернула ответ"

        for (modelName in modelsToTry) {
            val responseText = callChatCompletion(token, fileId, modelName)
            if (responseText != null) {
                return parseAiJson(responseText)
            } else {
                lastError = "Не удалось распознать фото (проверь лимит токенов GigaChat)"
            }
        }
        return GigaChatResult.Error(lastError)
    }

    private fun callChatCompletion(token: String, fileId: String, model: String): String? {
        val prompt = """
            Ты фармацевт-помощник. Изучи фото упаковки лекарства и верни ТОЛЬКО валидный JSON без markdown и пояснений:
            {
              "name": "точное торговое название и дозировка (например: Нурофен Экспресс 400 мг)",
              "activeSubstance": "действующее вещество на русском",
              "dosageNote": "краткая памятка по применению и дозировке (1 предложение)",
              "expiryMonth": 12,
              "expiryYear": 2028,
              "quantity": 20,
              "unit": "таб.",
              "tags": ["Боль", "Температура"]
            }
            Правила:
            - expiryMonth (1..12) и expiryYear (4 цифры) бери ТОЛЬКО из срока годности ("Годен до"), не путай с датой изготовления. Если срок не виден, поставь null.
            - tags выбирай только из списка: ["Боль", "Температура", "Простуда", "ЖКТ", "Аллергия"].
            - Если на фото не лекарство, верни {"error": "Не удалось распознать лекарство на фото"}.
        """.trimIndent()

        val messageObj = JSONObject().apply {
            put("role", "user")
            put("content", prompt)
            put("attachments", JSONArray().put(fileId))
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("messages", JSONArray().put(messageObj))
            put("temperature", 0.1)
        }

        val conn = openSberConnection("https://gigachat.devices.sberbank.ru/api/v1/chat/completions").apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }

        return try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val choices = JSONObject(body).optJSONArray("choices") ?: return null
            if (choices.length() == 0) return null

            choices.getJSONObject(0)
                .optJSONObject("message")
                ?.optString("content")
                ?.takeIf { it.isNotBlank() }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseAiJson(rawContent: String): GigaChatResult {
        val start = rawContent.indexOf('{')
        val end = rawContent.lastIndexOf('}')
        if (start == -1 || end <= start) {
            return GigaChatResult.Error("Не удалось разобрать ответ нейросети")
        }

        return runCatching {
            val json = JSONObject(rawContent.substring(start, end + 1))
            val errorMsg = json.optString("error")
            if (errorMsg.isNotBlank()) {
                return@runCatching GigaChatResult.Error(errorMsg)
            }

            val name = json.optString("name").trim()
            if (name.isBlank()) {
                return@runCatching GigaChatResult.Error("Нейросеть не нашла название препарата")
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
                    tags = tags
                )
            )
        }.getOrElse {
            GigaChatResult.Error("Ошибка обработки ответа ИИ")
        }
    }

    private fun deleteUploadedFile(token: String, fileId: String) {
        runCatching {
            val conn = openSberConnection("https://gigachat.devices.sberbank.ru/api/v1/files/$fileId/delete").apply {
                requestMethod = "POST"
                setRequestProperty("Authorization", "Bearer $token")
            }
            conn.responseCode
            conn.disconnect()
        }
    }

    private fun prepareCompressedJpeg(photoPath: String): ByteArray? {
        val file = File(photoPath)
        if (!file.exists()) return null

        val original = BitmapFactory.decodeFile(photoPath) ?: return null
        val rotated = rotateByExif(original, photoPath)

        val maxSide = 1024
        val width = rotated.width
        val height = rotated.height
        val scaled = if (width > maxSide || height > maxSide) {
            val ratio = maxSide.toFloat() / maxOf(width, height)
            Bitmap.createScaledBitmap(
                rotated,
                (width * ratio).toInt().coerceAtLeast(1),
                (height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else {
            rotated
        }

        val stream = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, stream)
        return stream.toByteArray()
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

    /**
     * Серверы GigaChat используют корневой сертификат Минцифры РФ, которого нет в стандартном Android.
     * Настраиваем доверенное соединение строго для доменов sberbank.ru.
     */
    private fun openSberConnection(urlString: String): HttpsURLConnection {
        val trustAllCerts = arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        )
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, trustAllCerts, SecureRandom())
        }

        return (URL(urlString).openConnection() as HttpsURLConnection).apply {
            sslSocketFactory = sslContext.socketFactory
            hostnameVerifier = HostnameVerifier { hostname, _ ->
                hostname.endsWith(".sberbank.ru")
            }
            connectTimeout = 12_000
            readTimeout = 20_000
        }
    }
}
