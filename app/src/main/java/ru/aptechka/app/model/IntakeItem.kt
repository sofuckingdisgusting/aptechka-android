package ru.aptechka.app.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.LocalDate

@Entity(tableName = "intake_items")
data class IntakeItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val medicineId: Long? = null,
    val medicineName: String,
    val dosageNote: String,
    val doseText: String = "1 таб.",
    val period: String,
    val timeText: String,
    val startEpochDay: Long = LocalDate.now().toEpochDay(),
    val durationDays: Int = 7, // 0 = постоянный приём без окончания
    val lastTakenEpochDay: Long = 0L,
    val taken: Boolean = false
) {
    fun isTakenOn(epochDay: Long): Boolean {
        return lastTakenEpochDay == epochDay || (taken && epochDay == LocalDate.now().toEpochDay() && lastTakenEpochDay == 0L)
    }

    fun isActiveOn(epochDay: Long): Boolean {
        if (epochDay < startEpochDay) return false
        if (durationDays <= 0) return true
        return epochDay < startEpochDay + durationDays
    }

    fun currentCourseDay(epochDay: Long): Int {
        return (epochDay - startEpochDay).toInt().coerceAtLeast(0) + 1
    }
}

fun sampleIntakeItems(): List<IntakeItem> {
    val today = LocalDate.now().toEpochDay()
    return listOf(
        IntakeItem(
            medicineName = "Витамин D3 2000 МЕ",
            dosageNote = "Во время завтрака",
            doseText = "1 капс.",
            period = "Утро",
            timeText = "09:00",
            startEpochDay = today,
            durationDays = 30
        ),
        IntakeItem(
            medicineName = "Магний B6 Форте",
            dosageNote = "После ужина, запивая водой",
            doseText = "1 таб.",
            period = "Вечер",
            timeText = "20:30",
            startEpochDay = today,
            durationDays = 14
        )
    )
}
