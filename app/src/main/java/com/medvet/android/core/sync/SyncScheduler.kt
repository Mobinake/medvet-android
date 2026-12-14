package com.medvet.android.core.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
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

    /** Cancela el sync periodico y el puntual; se llama al cerrar sesion. */
    fun cancelPeriodicSync() = Unit

    /** Fuerza un sync inmediato (pull-to-refresh). No propaga errores a la UI. */
    suspend fun syncNow() = Unit
}

/**
 * Ejecuta un ciclo de sync completo.
 * why: el scheduler solo necesita disparar el ciclo; la interfaz permite probar el encolado y la
 * cancelacion sin armar el `SyncEngine` con todas sus dependencias — #80
 */
fun interface SyncRunner {
    suspend fun sync()
}

/** Nombres unicos de los trabajos de sync en WorkManager. */
internal object SyncWorkNames {
    const val ONE_TIME = "medvet-sync"
    const val PERIODIC = "medvet-sync-periodic"
}

/** Cola de trabajos del sync; costura sobre `WorkManager` para verificar encolado y cancelacion. */
interface SyncWorkQueue {
    fun enqueueUniqueSync(request: OneTimeWorkRequest)

    fun enqueueUniquePeriodicSync(request: PeriodicWorkRequest)

    fun cancelUniqueWork(name: String)
}

@Singleton
class WorkManagerSyncQueue @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : SyncWorkQueue {
    override fun enqueueUniqueSync(request: OneTimeWorkRequest) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            SyncWorkNames.ONE_TIME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request,
        )
    }

    override fun enqueueUniquePeriodicSync(request: PeriodicWorkRequest) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            SyncWorkNames.PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    override fun cancelUniqueWork(name: String) {
        WorkManager.getInstance(context).cancelUniqueWork(name)
    }
}

@Singleton
class SyncScheduler @Inject constructor(
    private val queue: SyncWorkQueue,
    private val engine: SyncRunner,
) : SyncTrigger {
    override fun requestSync() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        queue.enqueueUniqueSync(request)
    }

    override fun requestPeriodicSync() {
        // why: WorkManager no acepta periodos menores a 15 minutos; 1 h mantiene la agenda fresca
        // sin despertar el equipo todo el tiempo — #48
        val request = PeriodicWorkRequestBuilder<SyncWorker>(PERIODIC_HOURS, TimeUnit.HOURS)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        queue.enqueueUniquePeriodicSync(request)
    }

    override fun cancelPeriodicSync() {
        // why: el sync puntual encolado sin red sobrevive al logout y al volver la conexion corre
        // con la sesion cerrada (401 -> aviso de sync); se cancelan ambos trabajos — #80
        queue.cancelUniqueWork(SyncWorkNames.ONE_TIME)
        queue.cancelUniqueWork(SyncWorkNames.PERIODIC)
    }

    override suspend fun syncNow() {
        runCatching { engine.sync() }
    }

    private fun networkConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    private companion object {
        const val PERIODIC_HOURS = 1L
    }
}
