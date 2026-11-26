package ru.aptechka.app.model

import androidx.room.Entity
import androidx.room.PrimaryKey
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
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val activeSubstance: String = "",
    val dosageNote: String = "",
    val quantity: Int,
    val unit: String = "шт.",
    val expiryEpochDay: Long,
    val tagsCsv: String = "",
    val photoPath: String? = null,
    val barcode: String = ""
) {
    val expiryDate: LocalDate
        get() = LocalDate.ofEpochDay(expiryEpochDay)

    val tags: List<String>
        get() = tagsCsv.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    val hasPhoto: Boolean
        get() = !photoPath.isNullOrBlank()

    val daysLeft: Long
        get() = ChronoUnit.DAYS.between(LocalDate.now(), expiryDate)

    val expiryStatus: ExpiryStatus
        get() = when {
            daysLeft < 0 -> ExpiryStatus.EXPIRED
            daysLeft <= 30 -> ExpiryStatus.EXPIRING_SOON
            else -> ExpiryStatus.GOOD
        }

    val formattedExpiry: String
        get() = when (expiryStatus) {
            ExpiryStatus.EXPIRED -> "Просрочено"
            ExpiryStatus.EXPIRING_SOON -> if (daysLeft == 0L) "Истекает сегодня" else "Осталось $daysLeft дн."
            ExpiryStatus.GOOD -> "До " + expiryDate.format(DateTimeFormatter.ofPattern("MM.yyyy"))
        }
}

@Entity(tableName = "intake_items")
data class IntakeItem(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val medicineId: Long?,
    val medicineName: String,
    val dosageNote: String,
    val period: String,
    val timeText: String,
    val taken: Boolean = false
)

fun sampleMedicines(): List<Medicine> {
    val today = LocalDate.now()
    return listOf(
        Medicine(
            name = "Нурофен Экспресс 400 мг",
            activeSubstance = "Ибупрофен",
            dosageNote = "1 капсула после еды при боли или температуре",
            quantity = 12,
            unit = "капс.",
            expiryEpochDay = today.plusMonths(14).toEpochDay(),
            tagsCsv = "Боль, Температура"
        ),
        Medicine(
            name = "Полисорб МП",
            activeSubstance = "Кремния диоксид коллоидный",
            dosageNote = "1 ст. ложка с горкой на полстакана воды",
            quantity = 1,
            unit = "банка",
            expiryEpochDay = today.plusDays(14).toEpochDay(),
            tagsCsv = "ЖКТ, Аллергия"
        ),
        Medicine(
            name = "Стрепсилс Интенсив",
            activeSubstance = "Флурбипрофен",
            dosageNote = "Рассасывать по 1 таб. каждые 3–6 часов",
            quantity = 8,
            unit = "таб.",
            expiryEpochDay = today.plusMonths(8).toEpochDay(),
            tagsCsv = "Простуда"
        )
    )
}

fun sampleIntakeItems(): List<IntakeItem> = listOf(
    IntakeItem(
        medicineId = null,
        medicineName = "Нурофен Экспресс 400 мг",
        dosageNote = "1 капсула после завтрака",
        period = "Утро",
        timeText = "09:00",
        taken = false
    )
)
