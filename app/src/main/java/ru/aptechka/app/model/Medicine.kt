package ru.aptechka.app.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

enum class ExpiryStatus {
    GOOD,
    EXPIRING_SOON,
    EXPIRED
}

@Entity(tableName = "medicines")
data class Medicine(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val activeSubstance: String = "",
    val dosageNote: String = "",
    val quantity: Int,
    val unit: String = "шт.",
    val expiryEpochDay: Long,
    val tagsCsv: String = "",
    val photoPath: String? = null,
    val barcode: String = "",
    val kitName: String = "Дом",
    val openedEpochDay: Long? = null,
    val shelfLifeAfterOpenDays: Int? = null
) {
    val tags: List<String>
        get() = tagsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    val hasPhoto: Boolean
        get() = !photoPath.isNullOrBlank() && File(photoPath).exists()

    val expiryDate: LocalDate
        get() = LocalDate.ofEpochDay(expiryEpochDay)

    val openedDaysLeft: Long?
        get() {
            val opened = openedEpochDay ?: return null
            val lifeDays = shelfLifeAfterOpenDays ?: return null
            val openExpiry = LocalDate.ofEpochDay(opened).plusDays(lifeDays.toLong())
            return ChronoUnit.DAYS.between(LocalDate.now(), openExpiry)
        }

    val expiryStatus: ExpiryStatus
        get() {
            val baseDaysLeft = ChronoUnit.DAYS.between(LocalDate.now(), expiryDate)
            val baseStatus = when {
                baseDaysLeft < 0 -> ExpiryStatus.EXPIRED
                baseDaysLeft <= 30 -> ExpiryStatus.EXPIRING_SOON
                else -> ExpiryStatus.GOOD
            }
            val openLeft = openedDaysLeft ?: return baseStatus
            val openStatus = when {
                openLeft < 0 -> ExpiryStatus.EXPIRED
                openLeft <= 5 -> ExpiryStatus.EXPIRING_SOON
                else -> ExpiryStatus.GOOD
            }
            return when {
                baseStatus == ExpiryStatus.EXPIRED || openStatus == ExpiryStatus.EXPIRED -> ExpiryStatus.EXPIRED
                baseStatus == ExpiryStatus.EXPIRING_SOON || openStatus == ExpiryStatus.EXPIRING_SOON -> ExpiryStatus.EXPIRING_SOON
                else -> ExpiryStatus.GOOD
            }
        }

    val formattedExpiry: String
        get() {
            val dateStr = expiryDate.format(DateTimeFormatter.ofPattern("MM.yyyy"))
            val openLeft = openedDaysLeft
            if (openLeft != null && openLeft <= 14) {
                return if (openLeft < 0) {
                    "Истёк после вскрытия"
                } else {
                    "После вскрытия: $openLeft дн."
                }
            }
            return when (expiryStatus) {
                ExpiryStatus.EXPIRED -> "Просрочено ($dateStr)"
                ExpiryStatus.EXPIRING_SOON -> "Истекает $dateStr"
                ExpiryStatus.GOOD -> "До $dateStr"
            }
        }
}

fun sampleMedicines(): List<Medicine> {
    val now = LocalDate.now()
    return listOf(
        Medicine(
            name = "Нурофен Экспресс 400 мг",
            activeSubstance = "Ибупрофен",
            dosageNote = "По 1 капс. после еды при боли или температуре",
            quantity = 12,
            unit = "капс.",
            expiryEpochDay = now.plusMonths(14).toEpochDay(),
            tagsCsv = "Боль, Температура",
            kitName = "Дом"
        ),
        Medicine(
            name = "Витамин D3 2000 МЕ",
            activeSubstance = "Колекальциферол",
            dosageNote = "По 1 капс. утром во время завтрака",
            quantity = 45,
            unit = "капс.",
            expiryEpochDay = now.plusDays(20).toEpochDay(),
            tagsCsv = "Простуда",
            kitName = "Дом"
        ),
        Medicine(
            name = "Смекта апельсин",
            activeSubstance = "Диосмектит",
            dosageNote = "1 пакетик растворить в половине стакана воды",
            quantity = 6,
            unit = "пак.",
            expiryEpochDay = now.minusDays(5).toEpochDay(),
            tagsCsv = "ЖКТ",
            kitName = "Дом"
        )
    )
}
