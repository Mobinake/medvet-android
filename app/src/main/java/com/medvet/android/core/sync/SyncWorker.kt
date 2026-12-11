package com.medvet.android.core.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.medvet.android.core.notifications.SyncIssueNotifier
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val engine: SyncEngine,
    private val issues: SyncIssueNotifier,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            engine.sync()
            // why: un sync exitoso puede dejar operaciones terminales (409/422) que el usuario
            // tiene que revisar; se avisa una vez por dia — #17
            isolateNotificationFailure { issues.afterSync() }
            Result.success()
        } catch (_: IOException) {
            Result.retry()
        } catch (error: HttpException) {
            if (error.code() in RETRYABLE_CODES) {
                Result.retry()
            } else {
                isolateNotificationFailure { issues.failed() }
                Result.failure()
            }
        }
    }

    private companion object {
        val RETRYABLE_CODES = setOf(408, 425, 429, 500, 502, 503, 504)
    }
}

/**
 * Ejecuta un aviso de notificaciones sin dejar que sus fallos (DataStore/Room) cambien el resultado
 * del sync: el trabajo de datos ya termino bien o mal por su cuenta. La cancelacion si se propaga.
 */
internal suspend fun isolateNotificationFailure(block: suspend () -> Unit) {
    try {
        block()
    } catch (error: Throwable) {
        if (error is CancellationException) throw error
        // why: un aviso fallido no debe convertir un sync exitoso en fallo ni un fallo definitivo
        // en uno reintentable — #17
    }
}
