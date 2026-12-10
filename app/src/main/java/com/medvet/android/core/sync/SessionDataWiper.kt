package com.medvet.android.core.sync

import com.medvet.android.data.local.LocalDataCleaner
import dagger.Lazy
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Borra los datos locales de la sesion (Room, cursores/pendientes del sync y adjuntos).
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
    // why: Lazy corta el ciclo Hilt SessionRepository -> wiper -> SyncScheduler -> SyncEngine -> Auth
    private val sync: Lazy<SyncTrigger>,
) : SessionDataWiper {
    override suspend fun wipe() {
        sync.get().cancelPeriodicSync()
        cleaner.clearAll()
        stateStore.clear()
        attachments.clear()
    }
}
