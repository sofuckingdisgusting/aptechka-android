package ru.aptechka.app.model

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

enum class ExpiryStatus {
    GOOD,
    EXPIRING_SOON,
    EXPIRED
}

data class Medicine(
    val id: Long,
    val name: String,
    val activeSubstance: String,
    val dosageNote: String,
    val quantity: Int,
    val unit: String = "шт.",
    val expiryDate: LocalDate,
    val tags: List<String> = emptyList(),
    val hasPhoto: Boolean = false
) {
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
            ExpiryStatus.EXPIRING_SOON -> "Осталось $daysLeft дн."
            ExpiryStatus.GOOD -> "До " + expiryDate.format(DateTimeFormatter.ofPattern("MM.yyyy"))
        }
}

data class IntakeItem(
    val id: Long,
    val medicineId: Long?,
    val medicineName: String,
    val dosageNote: String,
    val period: String, // "Утро", "День", "Вечер"
    val timeText: String,
    val taken: Boolean = false
)

fun sampleMedicines(): List<Medicine> {
    val today = LocalDate.now()
    return listOf(
        Medicine(
            id = 1L,
            name = "Нурофен Экспресс 400 мг",
            activeSubstance = "Ибупрофен",
            dosageNote = "1 капсула после еды при боли или температуре",
            quantity = 12,
            unit = "капс.",
            expiryDate = today.plusMonths(14),
            tags = listOf("Боль", "Температура"),
            hasPhoto = true
        ),
        Medicine(
            id = 2L,
            name = "Полисорб МП",
            activeSubstance = "Кремния диоксид коллоидный",
            dosageNote = "1 ст. ложка с горкой на полстакана воды",
            quantity = 1,
            unit = "банка",
            expiryDate = today.plusDays(14),
            tags = listOf("ЖКТ", "Аллергия"),
            hasPhoto = true
        ),
        Medicine(
            id = 3L,
            name = "Стрепсилс Интенсив",
            activeSubstance = "Флурбипрофен",
            dosageNote = "Рассасывать по 1 таб. каждые 3–6 часов",
            quantity = 8,
            unit = "таб.",
            expiryDate = today.plusMonths(8),
            tags = listOf("Простуда", "Горло"),
            hasPhoto = false
        ),
        Medicine(
            id = 4L,
            name = "Мирамистин 0,01%",
            activeSubstance = "Бензилдиметил...",
            dosageNote = "3–4 пшика в горло 3 раза в день",
            quantity = 1,
            unit = "фл.",
            expiryDate = today.minusDays(5),
            tags = listOf("Простуда"),
            hasPhoto = true
        )
    )
}

fun sampleIntakeItems(): List<IntakeItem> = listOf(
    IntakeItem(
        id = 101L,
        medicineId = 1L,
        medicineName = "Нурофен Экспресс 400 мг",
        dosageNote = "1 капсула после завтрака",
        period = "Утро",
        timeText = "09:00",
        taken = true
    ),
    IntakeItem(
        id = 102L,
        medicineId = 3L,
        medicineName = "Стрепсилс Интенсив",
        dosageNote = "1 таблетка после обеда",
        period = "День",
        timeText = "14:30",
        taken = false
    ),
    IntakeItem(
        id = 103L,
        medicineId = 2L,
        medicineName = "Полисорб МП",
        dosageNote = "1 ст. ложка перед сном",
        period = "Вечер",
        timeText = "21:30",
        taken = false
    )
)
