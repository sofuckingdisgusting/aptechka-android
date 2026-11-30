package ru.aptechka.app.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import ru.aptechka.app.model.IntakeItem
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

object IntakeAlarmScheduler {

    const val EXTRA_INTAKE_ID = "extra_intake_id"
    const val EXTRA_MEDICINE_NAME = "extra_medicine_name"
    const val EXTRA_DOSE_TEXT = "extra_dose_text"
    const val EXTRA_DOSAGE_NOTE = "extra_dosage_note"
    const val EXTRA_TIME_TEXT = "extra_time_text"

    fun rescheduleAll(context: Context, items: List<IntakeItem>) {
        val prefs = context.getSharedPreferences("aptechka_prefs", Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean("intake_alarms_enabled", true)
        items.forEach { item ->
            if (enabled) {
                scheduleForItem(context, item)
            } else {
                cancelForItem(context, item.id)
            }
        }
    }

    fun scheduleForItem(
        context: Context,
        item: IntakeItem,
        minOffsetMinutes: Long = 0L
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerMillis = computeNextTriggerMillis(
            item = item,
            now = LocalDateTime.now().plusMinutes(minOffsetMinutes)
        ) ?: run {
            cancelForItem(context, item.id)
            return
        }

        val intent = Intent(context, IntakeAlarmReceiver::class.java).apply {
            putExtra(EXTRA_INTAKE_ID, item.id)
            putExtra(EXTRA_MEDICINE_NAME, item.medicineName)
            putExtra(EXTRA_DOSE_TEXT, item.doseText)
            putExtra(EXTRA_DOSAGE_NOTE, item.dosageNote)
            putExtra(EXTRA_TIME_TEXT, item.timeText)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCodeFor(item.id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }

        runCatching {
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pi)
            }
        }
    }

    fun cancelForItem(context: Context, intakeId: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, IntakeAlarmReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            context,
            requestCodeFor(intakeId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            alarmManager.cancel(pi)
            pi.cancel()
        }
    }

    fun computeNextTriggerMillis(item: IntakeItem, now: LocalDateTime = LocalDateTime.now()): Long? {
        val parts = item.timeText.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: return null
        val minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        val targetTime = LocalTime.of(hour, minute)

        var candidateDate = now.toLocalDate()
        val startDate = LocalDate.ofEpochDay(item.startEpochDay)
        if (candidateDate.isBefore(startDate)) {
            candidateDate = startDate
        }

        var candidate = LocalDateTime.of(candidateDate, targetTime)
        if (!candidate.isAfter(now)) {
            candidate = candidate.plusDays(1)
        }

        if (!item.isActiveOn(candidate.toLocalDate().toEpochDay())) {
            return null
        }

        return candidate.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    private fun requestCodeFor(intakeId: Long): Int = (20000 + (intakeId % 50000L)).toInt()
}
