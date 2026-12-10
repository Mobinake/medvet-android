package com.medvet.android.core.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

interface SyncTrigger {
    fun requestSync()

    /** Registra el sync periodico (idempotente). */
    fun requestPeriodicSync() = Unit

    /** Cancela el sync periodico; se llama al cerrar sesion. */
    fun cancelPeriodicSync() = Unit

    /** Fuerza un sync inmediato (pull-to-refresh). No propaga errores a la UI. */
    suspend fun syncNow() = Unit
}

@Singleton
class SyncScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val engine: SyncEngine,
) : SyncTrigger {
    override fun requestSync() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request,
        )
    }

    override fun requestPeriodicSync() {
        // why: WorkManager no acepta periodos menores a 15 minutos; 1 h mantiene la agenda fresca
        // sin despertar el equipo todo el tiempo — #48
        val request = PeriodicWorkRequestBuilder<SyncWorker>(PERIODIC_HOURS, TimeUnit.HOURS)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    override fun cancelPeriodicSync() {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
    }

    override suspend fun syncNow() {
        runCatching { engine.sync() }
    }

    private fun networkConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    private companion object {
        const val WORK_NAME = "medvet-sync"
        const val PERIODIC_WORK_NAME = "medvet-sync-periodic"
        const val PERIODIC_HOURS = 1L
    }
}
