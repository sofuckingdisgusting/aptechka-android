package ru.aptechka.app.monetization

import android.content.Context
import android.content.Intent
import android.net.Uri
import ru.aptechka.app.config.AppConfig

data class PharmacyPartner(
    val id: String,
    val title: String,
    val badge: String,
    val buildSearchUrl: (encodedQuery: String) -> String
)

object PharmacyAffiliateHelper {

    val partners: List<PharmacyPartner> = listOf(
        PharmacyPartner(
            id = "uteka",
            title = "Ютека",
            badge = "Сравнение цен в аптеках",
            buildSearchUrl = { q ->
                "https://uteka.ru/search/?query=$q&utm_source=${AppConfig.AFFILIATE_UTM_SOURCE}"
            }
        ),
        PharmacyPartner(
            id = "eapteka",
            title = "СБЕР ЕАПТЕКА",
            badge = "Быстрая доставка",
            buildSearchUrl = { q ->
                "https://www.eapteka.ru/search/?q=$q&utm_source=${AppConfig.AFFILIATE_UTM_SOURCE}"
            }
        ),
        PharmacyPartner(
            id = "zdravcity",
            title = "Здравсити",
            badge = "Самовывоз рядом",
            buildSearchUrl = { q ->
                "https://zdravcity.ru/search/?what=$q&utm_source=${AppConfig.AFFILIATE_UTM_SOURCE}"
            }
        ),
        PharmacyPartner(
            id = "apteka_ru",
            title = "Аптека.ру",
            badge = "Большой ассортимент",
            buildSearchUrl = { q ->
                "https://apteka.ru/search/?q=$q&utm_source=${AppConfig.AFFILIATE_UTM_SOURCE}"
            }
        )
    )

    fun openPharmacySearch(context: Context, partner: PharmacyPartner, medicineName: String) {
        val cleanQuery = medicineName.trim()
        if (cleanQuery.isEmpty()) return
        val encoded = Uri.encode(cleanQuery)
        openExternalUrl(context, partner.buildSearchUrl(encoded))
    }

    fun openDonateCoffee(context: Context) {
        openExternalUrl(context, AppConfig.DONATE_COFFEE_URL)
    }

    private fun openExternalUrl(context: Context, url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
