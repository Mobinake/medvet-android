package com.medvet.android.core.notifications

import com.medvet.android.data.local.PendingOpDao
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Avisa cuando el sync deja operaciones rechazadas (conflictos) o falla de forma definitiva.
 *
 * why: el usuario tiene que enterarse sin abrir la app; se deduplica por dia para no repetir el
 * mismo aviso en cada reintento del worker — #17
 */
@Singleton
class SyncIssueNotifier @Inject constructor(
    private val pendingOps: PendingOpDao,
    private val preferences: NotificationPreferences,
    private val notifier: LocalNotifier,
) {
    suspend fun afterSync() {
        // why: `PendingOpDao` no expone un contador de terminales; `all()` ya existe y el volumen
        // de la cola es chico — #17
        val count = pendingOps.all().count { it.terminal }
        if (count <= 0) return
        notifyOnce { notifier.notifySyncIssues(count) }
    }

    suspend fun failed() {
        notifyOnce { notifier.notifySyncFailure() }
    }

    private suspend fun notifyOnce(post: () -> Boolean) {
        if (!preferences.syncEnabled()) return
        val today = LocalDate.now()
        if (!shouldNotify(preferences.lastSyncNotice(), today)) return
        if (post()) preferences.setLastSyncNotice(today.toString())
    }
}
