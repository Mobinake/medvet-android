package com.medvet.android.core.sync

import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Encolado y cancelacion de los trabajos de sync.
 *
 * why: al cerrar sesion no alcanza con cancelar el periodico; un sync puntual encolado sin red
 * correria al volver la conexion con la sesion cerrada (401 -> aviso de sync) — #80
 */
class SyncSchedulerTest {
    private val queue = RecordingSyncWorkQueue()

    @Test
    fun `el cierre de sesion cancela el sync puntual y el periodico`() {
        SyncScheduler(queue, SyncRunner { }).cancelPeriodicSync()

        assertEquals(2, queue.cancelled.size)
        assertEquals(setOf("medvet-sync", "medvet-sync-periodic"), queue.cancelled.toSet())
    }

    @Test
    fun `el sync manual no falla aunque el engine falle`() = runTest {
        val scheduler = SyncScheduler(
            queue,
            SyncRunner { throw IllegalStateException("sin red") },
        )

        scheduler.syncNow()
    }

    private class RecordingSyncWorkQueue : SyncWorkQueue {
        val oneTimeRequests = mutableListOf<OneTimeWorkRequest>()
        val periodicRequests = mutableListOf<PeriodicWorkRequest>()
        val cancelled = mutableListOf<String>()

        override fun enqueueUniqueSync(request: OneTimeWorkRequest) {
            oneTimeRequests += request
        }

        override fun enqueueUniquePeriodicSync(request: PeriodicWorkRequest) {
            periodicRequests += request
        }

        override fun cancelUniqueWork(name: String) {
            cancelled += name
        }
    }
}
