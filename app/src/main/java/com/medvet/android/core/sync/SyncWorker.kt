package com.medvet.android.core.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.medvet.android.core.notifications.SyncIssueNotifier
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException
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
            issues.afterSync()
            Result.success()
        } catch (_: IOException) {
            Result.retry()
        } catch (error: HttpException) {
            if (error.code() in RETRYABLE_CODES) {
                Result.retry()
            } else {
                issues.failed()
                Result.failure()
            }
        }
    }

    private companion object {
        val RETRYABLE_CODES = setOf(408, 425, 429, 500, 502, 503, 504)
    }
}
