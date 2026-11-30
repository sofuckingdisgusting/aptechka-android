package ru.aptechka.app.config

import ru.aptechka.app.BuildConfig

object AppConfig {
    val supabaseUrl: String
        get() = BuildConfig.SUPABASE_URL.trimEnd('/')

    val supabaseAnonKey: String
        get() = BuildConfig.SUPABASE_ANON_KEY.trim()

    // Исправленный URL (ранее отсутствовала буква r в конце gigachat-scanner)
    val scannerFunctionUrl: String
        get() = "$supabaseUrl/functions/v1/gigachat-scanner"

    val isSupabaseConfigured: Boolean
        get() = supabaseUrl.startsWith("https://") && !supabaseUrl.contains("ВСТАВЬ_СВОЙ_ПРОЕКТ")

    const val FREE_AI_SCANS_LIMIT = 5
    const val LOW_STOCK_THRESHOLD = 3.0

    // Идентификаторы покупок для консоли RuStore Pay
    const val SKU_PRO_LIFETIME = "aptechka_pro_lifetime"
    const val SKU_FAMILY_MONTHLY = "aptechka_family_plus_monthly"
    const val SKU_FAMILY_YEARLY = "aptechka_family_plus_yearly"

    // Партнёрские и донат-ссылки
    const val AFFILIATE_UTM_SOURCE = "aptechka_android"
    const val DONATE_COFFEE_URL = "https://pay.cloudtips.ru/"
}
