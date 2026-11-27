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
    val kitName: String = "Дом"
) {
    val tags: List<String>
        get() = tagsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    val hasPhoto: Boolean
        get() = !photoPath.isNullOrBlank() && File(photoPath).exists()

    val expiryDate: LocalDate
        get() = LocalDate.ofEpochDay(expiryEpochDay)

    val expiryStatus: ExpiryStatus
        get() {
            val daysLeft = ChronoUnit.DAYS.between(LocalDate.now(), expiryDate)
            return when {
                daysLeft < 0 -> ExpiryStatus.EXPIRED
                daysLeft <= 30 -> ExpiryStatus.EXPIRING_SOON
                else -> ExpiryStatus.GOOD
            }
        }

    val formattedExpiry: String
        get() {
            val dateStr = expiryDate.format(DateTimeFormatter.ofPattern("MM.yyyy"))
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
            activeSubstance = "Смектит диоктаэдрический",
            dosageNote = "1 пакетик растворить в половине стакана воды",
            quantity = 6,
            unit = "пак.",
            expiryEpochDay = now.minusDays(5).toEpochDay(),
            tagsCsv = "ЖКТ",
            kitName = "Дом"
        )
    )
}
