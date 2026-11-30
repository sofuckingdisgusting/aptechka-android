package ru.aptechka.app.notifications

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import ru.aptechka.app.data.AppDatabase
import ru.aptechka.app.data.IntakeLogEntry
import ru.aptechka.app.model.parseDoseAmount
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class IntakeActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_MARK_TAKEN) return
        val intakeId = intent.getLongExtra(IntakeAlarmScheduler.EXTRA_INTAKE_ID, -1L)
        val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        if (intakeId <= 0L) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = AppDatabase.getInstance(context)
                val intakeDao = db.intakeDao()
                val item = intakeDao.getById(intakeId) ?: return@launch
                val today = LocalDate.now().toEpochDay()

                if (!item.isTakenOn(today)) {
                    intakeDao.update(item.copy(taken = true, lastTakenEpochDay = today))
                    val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))
                    db.intakeLogDao().insert(
                        IntakeLogEntry(
                            intakeItemId = item.id,
                            epochDay = today,
                            medicineName = item.medicineName,
                            doseText = item.doseText,
                            timestampText = stamp
                        )
                    )
                    item.medicineId?.let { medId ->
                        db.medicineDao().changeQuantity(medId, -parseDoseAmount(item.doseText))
                    }
                }

                if (notifId > 0) {
                    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    manager.cancel(notifId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_MARK_TAKEN = "ru.aptechka.app.ACTION_MARK_INTAKE_TAKEN"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    }
}
