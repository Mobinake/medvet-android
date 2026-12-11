package com.medvet.android.core.notifications

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Programa el aviso diario local (citas de manana + refuerzos).
 *
 * why: WorkManager no permite elegir hora del dia; se usa un periodo de 24 h con un retraso inicial
 * hasta la proxima 8:00 local, y `KEEP` para no reprogramarlo en cada arranque — #17
 */
@Singleton
class ReminderScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    fun requestPeriodicReminders() {
        val request = PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(
                initialDelayUntil(REMINDER_HOUR, LocalDateTime.now()).toMillis(),
                TimeUnit.MILLISECONDS,
            )
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    /** Cancela el aviso diario; se llama al cerrar sesion. */
    fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    companion object {
        const val WORK_NAME = "medvet-reminders"
        const val REMINDER_HOUR = 8

        /** Tiempo hasta la proxima [hour]:00 local (hoy si aun no paso, manana si ya paso). */
        fun initialDelayUntil(hour: Int, now: LocalDateTime): Duration {
            val today = now.toLocalDate().atTime(hour, 0)
            val target = if (today.isAfter(now)) today else today.plusDays(1)
            return Duration.between(now, target)
        }
    }
}
