package com.medvet.android.core.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException
import retrofit2.HttpException

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val engine: SyncEngine,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            engine.sync()
            Result.success()
        } catch (_: IOException) {
            Result.retry()
        } catch (error: HttpException) {
            if (error.code() in RETRYABLE_CODES) Result.retry() else Result.failure()
        }
    }

    private companion object {
        val RETRYABLE_CODES = setOf(408, 425, 429, 500, 502, 503, 504)
    }
}
