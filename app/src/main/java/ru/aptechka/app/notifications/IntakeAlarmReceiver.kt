package ru.aptechka.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import ru.aptechka.app.MainActivity
import ru.aptechka.app.data.AppDatabase
import java.time.LocalDate

class IntakeAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val intakeId = intent.getLongExtra(IntakeAlarmScheduler.EXTRA_INTAKE_ID, -1L)
        if (intakeId <= 0L) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = AppDatabase.getInstance(context)
                val item = db.intakeDao().getById(intakeId) ?: return@launch
                val today = LocalDate.now().toEpochDay()

                IntakeAlarmScheduler.scheduleForItem(context, item, minOffsetMinutes = 2L)

                if (!item.isActiveOn(today) || item.isTakenOn(today)) return@launch

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) return@launch
                }

                showIntakeNotification(context, item.id, item.medicineName, item.doseText, item.dosageNote, item.timeText)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun showIntakeNotification(
        context: Context,
        intakeId: Long,
        medName: String,
        doseText: String,
        note: String,
        timeText: String
    ) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Напоминания о приёме лекарств",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Уведомления о времени приёма препаратов по расписанию"
            }
            manager.createNotificationChannel(channel)
        }

        val notifId = (30000 + (intakeId % 30000L)).toInt()

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPi = PendingIntent.getActivity(
            context,
            notifId,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val markTakenIntent = Intent(context, IntakeActionReceiver::class.java).apply {
            action = IntakeActionReceiver.ACTION_MARK_TAKEN
            putExtra(IntakeAlarmScheduler.EXTRA_INTAKE_ID, intakeId)
            putExtra(IntakeActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
        }
        val markTakenPi = PendingIntent.getBroadcast(
            context,
            notifId + 1,
            markTakenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = buildString {
            append("$doseText • $timeText")
            if (note.isNotBlank()) append(" — $note")
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Пора принять: $medName")
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openAppPi)
            .addAction(0, "Выпил ✓", markTakenPi)
            .setAutoCancel(true)
            .build()

        manager.notify(notifId, notification)
    }

    companion object {
        const val CHANNEL_ID = "aptechka_intake_alarms"
    }
}
