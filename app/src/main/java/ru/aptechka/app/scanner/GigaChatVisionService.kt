package ru.aptechka.app.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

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

    // ВСТАВЬ СЮДА СВОЮ ПУБЛИЧНУЮ ССЫЛКУ ИЗ YANDEX CLOUD:
    private const val YANDEX_FUNCTION_URL = "https://zwaidooiqtjlccegcukd.supabase.co/functions/v1/gigachat-scanne"

    suspend fun analyzeMedicinePhoto(photoPath: String): GigaChatResult = withContext(Dispatchers.IO) {
        if (YANDEX_FUNCTION_URL.contains("ВСТАВЬ_СВОЙ_ID")) {
            return@withContext GigaChatResult.Error("Не указана ссылка на сервер в GigaChatVisionService.kt")
        }

        try {
            val jpegBytes = prepareCompressedJpeg(photoPath)
                ?: return@withContext GigaChatResult.Error("Не удалось обработать фото упаковки")

            val base64Image = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
            val requestPayload = JSONObject().apply {
                put("imageBase64", base64Image)
            }.toString()

            val conn = (URL(YANDEX_FUNCTION_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 25_000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
            }

            try {
                conn.outputStream.use { it.write(requestPayload.toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val responseBody = stream?.bufferedReader()?.use { it.readText() } ?: ""

                if (responseBody.isBlank()) {
                    return@withContext GigaChatResult.Error("Пустой ответ от сервера (код $code)")
                }

                parseAiJson(responseBody)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            GigaChatResult.Error("Ошибка сети: ${e.localizedMessage ?: "нет соединения"}")
        }
    }

    private fun parseAiJson(rawContent: String): GigaChatResult {
        val start = rawContent.indexOf('{')
        val end = rawContent.lastIndexOf('}')
        if (start == -1 || end <= start) {
            return GigaChatResult.Error("Не удалось разобрать ответ сервера")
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
}
