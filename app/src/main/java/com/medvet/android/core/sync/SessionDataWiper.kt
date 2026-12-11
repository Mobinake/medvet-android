package com.medvet.android.core.sync

import com.medvet.android.core.documents.DocumentStore
import com.medvet.android.core.notifications.NotificationPreferences
import com.medvet.android.core.notifications.ReminderScheduler
import com.medvet.android.data.local.LocalDataCleaner
import dagger.Lazy
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Borra los datos locales de la sesion (Room, cursores/pendientes del sync, adjuntos, PDFs y CSV).
 * why: al cambiar de usuario o revocar la sesion los datos de la clinica anterior no pueden
 * quedar visibles para el siguiente login — #48
 */
interface SessionDataWiper {
    suspend fun wipe()
}

@Singleton
class LocalSessionWiper @Inject constructor(
    private val cleaner: LocalDataCleaner,
    private val stateStore: SyncStateStore,
    private val attachments: AttachmentStore,
    private val documents: DocumentStore,
    private val notifications: NotificationPreferences,
    private val reminders: ReminderScheduler,
    // why: Lazy corta el ciclo Hilt SessionRepository -> wiper -> SyncScheduler -> SyncEngine -> Auth
    private val sync: Lazy<SyncTrigger>,
) : SessionDataWiper {
    override suspend fun wipe() {
        sync.get().cancelPeriodicSync()
        reminders.cancel()
        cleaner.clearAll()
        stateStore.clear()
        attachments.clear()
        documents.clear()
        notifications.clear()
    }
}
