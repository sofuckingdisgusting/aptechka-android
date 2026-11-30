package ru.aptechka.app.scanner

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class BarcodeProductInfo(
    val title: String,
    val brand: String = "",
    val activeSubstance: String = "",
    val dosageNote: String = "",
    val quantity: Int? = null,
    val unit: String = "",
    val tags: List<String> = emptyList(),
    val fromCloudCache: Boolean = false
)

object BarcodeLookupService {

    suspend fun lookupByBarcode(
        rawBarcode: String,
        accessToken: String? = null
    ): BarcodeProductInfo? = withContext(Dispatchers.IO) {
        val digits = rawBarcode.filter { it.isDigit() }
        if (digits.length < 8) return@withContext null

        val candidates = buildList {
            if (digits.length == 14 && digits.startsWith("0")) {
                add(digits.substring(1))
            }
            add(digits)
        }.distinct()

        // 1. Приоритет: собственный кэш Supabase (ГРЛС + ранее распознанные пачки)
        for (code in candidates) {
            GigaChatVisionService.lookupBarcodeInCloudCache(code, accessToken)?.let { cached ->
                return@withContext BarcodeProductInfo(
                    title = cached.name,
                    activeSubstance = cached.activeSubstance,
                    dosageNote = cached.dosageNote,
                    quantity = cached.quantity,
                    unit = cached.unit,
                    tags = cached.tags,
                    fromCloudCache = true
                )
            }
        }

        // 2. Fallback: открытые каталоги штрихкодов
        for (code in candidates) {
            queryOpenProductsFacts("https://world.openproductsfacts.org/api/v2/product/$code.json")?.let {
                return@withContext it
            }
            queryOpenProductsFacts("https://world.openfoodfacts.org/api/v2/product/$code.json")?.let {
                return@withContext it
            }
            queryUpcItemDb(code)?.let {
                return@withContext it
            }
        }
        null
    }

    private fun queryOpenProductsFacts(urlString: String): BarcodeProductInfo? {
        return runCatching {
            val jsonText = fetchUrl(urlString) ?: return null
            val root = JSONObject(jsonText)
            if (root.optInt("status", 0) != 1) return null

            val product = root.optJSONObject("product") ?: return null
            val nameRu = product.optString("product_name_ru").trim()
            val nameDefault = product.optString("product_name").trim()
            val genericName = product.optString("generic_name_ru").trim()
                .ifBlank { product.optString("generic_name").trim() }
            val brand = product.optString("brands").trim()

            val title = nameRu.ifBlank { nameDefault }.ifBlank { genericName }
            if (title.length >= 2) {
                BarcodeProductInfo(title = title, brand = brand)
            } else {
                null
            }
        }.getOrNull()
    }

    private fun queryUpcItemDb(code: String): BarcodeProductInfo? {
        return runCatching {
            val jsonText = fetchUrl("https://api.upcitemdb.com/prod/trial/lookup?upc=$code") ?: return null
            val root = JSONObject(jsonText)
            val items = root.optJSONArray("items") ?: return null
            if (items.length() == 0) return null

            val first = items.getJSONObject(0)
            val title = first.optString("title").trim()
            val brand = first.optString("brand").trim()
            if (title.length >= 2) {
                BarcodeProductInfo(title = title, brand = brand)
            } else {
                null
            }
        }.getOrNull()
    }

    private fun fetchUrl(urlString: String): String? {
        val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 3500
            readTimeout = 3500
            setRequestProperty("User-Agent", "AptechkaAndroidApp/1.0")
        }
        return try {
            if (connection.responseCode in 200..299) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } finally {
            connection.disconnect()
        }
    }
}
