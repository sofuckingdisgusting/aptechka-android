package ru.aptechka.app.billing

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ru.aptechka.app.BuildConfig
import ru.aptechka.app.config.AppConfig
import ru.aptechka.app.data.CloudSyncRepository
import java.net.HttpURLConnection
import java.net.URL

enum class SubscriptionTier {
    FREE,
    PRO_LIFETIME,
    FAMILY_PLUS
}

data class BillingProduct(
    val sku: String,
    val title: String,
    val priceLabel: String,
    val subtitle: String,
    val tier: SubscriptionTier
)

data class PurchaseOutcome(
    val success: Boolean,
    val message: String,
    val newTier: SubscriptionTier
)

class BillingManager(
    context: Context,
    private val cloudSync: CloudSyncRepository
) {
    private val prefs = context.getSharedPreferences("aptechka_billing_prefs", Context.MODE_PRIVATE)

    val catalog: List<BillingProduct> = listOf(
        BillingProduct(
            sku = AppConfig.SKU_PRO_LIFETIME,
            title = "PRO навсегда",
            priceLabel = "449 ₽",
            subtitle = "Безлимитные аптечки, вскрытые флаконы, авто-список, PDF-отчёт, будильники",
            tier = SubscriptionTier.PRO_LIFETIME
        ),
        BillingProduct(
            sku = AppConfig.SKU_FAMILY_MONTHLY,
            title = "Семейный Plus (месяц)",
            priceLabel = "169 ₽ / мес",
            subtitle = "Всё из PRO + облачная семейная синхронизация + расширенный ИИ и скан рецептов",
            tier = SubscriptionTier.FAMILY_PLUS
        ),
        BillingProduct(
            sku = AppConfig.SKU_FAMILY_YEARLY,
            title = "Семейный Plus (год)",
            priceLabel = "1 290 ₽ / год",
            subtitle = "Экономия 36% • Семейное облако, контроль близких и все ИИ-функции",
            tier = SubscriptionTier.FAMILY_PLUS
        )
    )

    fun currentTier(): SubscriptionTier {
        val raw = prefs.getString("active_tier", SubscriptionTier.FREE.name) ?: SubscriptionTier.FREE.name
        return runCatching { SubscriptionTier.valueOf(raw) }.getOrDefault(SubscriptionTier.FREE)
    }

    fun isProUnlocked(tier: SubscriptionTier = currentTier()): Boolean =
        tier == SubscriptionTier.PRO_LIFETIME || tier == SubscriptionTier.FAMILY_PLUS

    fun isFamilyPlusUnlocked(tier: SubscriptionTier = currentTier()): Boolean =
        tier == SubscriptionTier.FAMILY_PLUS

    fun canUseDebugOverride(): Boolean = BuildConfig.DEBUG

    fun debugSetTier(tier: SubscriptionTier) {
        if (!BuildConfig.DEBUG) return
        prefs.edit().putString("active_tier", tier.name).apply()
    }

    suspend fun verifyPurchaseOnServer(sku: String, purchaseToken: String): PurchaseOutcome = withContext(Dispatchers.IO) {
        val token = cloudSync.ensureAccessToken()
            ?: return@withContext PurchaseOutcome(false, "Нет подключения к серверу проверки платежей", currentTier())

        return@withContext runCatching {
            val payload = JSONObject().apply {
                put("mode", "verify_purchase")
                put("sku", sku)
                put("purchaseToken", purchaseToken)
            }.toString()

            val conn = (URL(AppConfig.scannerFunctionUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 12_000
                readTimeout = 20_000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Authorization", "Bearer $token")
                if (AppConfig.supabaseAnonKey.isNotBlank()) {
                    setRequestProperty("apikey", AppConfig.supabaseAnonKey)
                }
            }
            try {
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
                val json = JSONObject(text)
                val verified = json.optBoolean("verified", false)
                if (!verified) {
                    return@runCatching PurchaseOutcome(
                        false,
                        json.optString("error").ifBlank { "Платёж не подтверждён сервером" },
                        currentTier()
                    )
                }
                val tierStr = json.optString("tier", SubscriptionTier.PRO_LIFETIME.name)
                val resolved = runCatching { SubscriptionTier.valueOf(tierStr) }.getOrDefault(SubscriptionTier.PRO_LIFETIME)
                prefs.edit().putString("active_tier", resolved.name).apply()
                PurchaseOutcome(true, "Доступ успешно активирован", resolved)
            } finally {
                conn.disconnect()
            }
        }.getOrElse {
            PurchaseOutcome(false, "Ошибка сети при проверке оплаты", currentTier())
        }
    }
}
