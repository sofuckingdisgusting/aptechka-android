package ru.aptechka.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import ru.aptechka.app.MainActivity
import ru.aptechka.app.model.ExpiryStatus
import ru.aptechka.app.model.Medicine
import java.time.LocalDate

object ExpiryNotificationHelper {

    private const val CHANNEL_ID = "aptechka_expiry_channel"
    private const val NOTIFICATION_ID = 1001

    fun checkAndNotifyExpiringMedicines(context: Context, medicines: List<Medicine>) {
        if (medicines.isEmpty()) return

        val prefs = context.getSharedPreferences("aptechka_prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("expiry_notifications_enabled", true)) return

        val todayEpoch = LocalDate.now().toEpochDay()
        if (prefs.getLong("last_expiry_notify_day", 0L) == todayEpoch) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val expiring = medicines.filter {
            it.expiryStatus == ExpiryStatus.EXPIRING_SOON || it.expiryStatus == ExpiryStatus.EXPIRED
        }
        if (expiring.isEmpty()) return

        createChannel(context)

        val title = if (expiring.size == 1) {
            "Проверь срок годности: ${expiring.first().name}"
        } else {
            "В аптечке ${expiring.size} препаратов требуют проверки"
        }

        val body = expiring.take(3).joinToString(", ") { "${it.name} (${it.formattedExpiry})" }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification)

        prefs.edit().putLong("last_expiry_notify_day", todayEpoch).apply()
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Сроки годности лекарств",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Ежедневный фоновый контроль сроков годности и вскрытых упаковок"
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }
}
