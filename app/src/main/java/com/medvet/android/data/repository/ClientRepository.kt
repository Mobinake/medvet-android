package com.medvet.android.data.repository

import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.core.sync.SyncScheduler
import com.medvet.android.data.local.ClientContactEntity
import com.medvet.android.data.local.ClientDao
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.ClientWithContacts
import com.medvet.android.data.local.PendingOpDao
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

data class ContactDraft(
    val name: String = "",
    val phone: String = "",
    val cellphone: String = "",
)

data class ClientDraft(
    val localId: String? = null,
    val name: String,
    val cedula: String = "",
    val email: String? = null,
    val phone: String = "",
    val cellphone: String = "",
    val city: String = "",
    val note: String = "",
    val contacts: List<ContactDraft> = emptyList(),
)

@Singleton
class ClientRepository @Inject constructor(
    private val clientDao: ClientDao,
    private val pendingOpDao: PendingOpDao,
    private val scheduler: SyncScheduler,
) {
    fun observe(query: String): Flow<List<ClientWithContacts>> = clientDao.observe(query)

    fun observeOne(localId: String): Flow<ClientWithContacts?> = clientDao.observeOne(localId)

    fun observeAll(): Flow<List<ClientEntity>> = clientDao.observeAllClients()

    fun observePendingCount(): Flow<Int> = pendingOpDao.observePendingCount()

    suspend fun hasDuplicateName(name: String, localId: String): Boolean =
        clientDao.countSameName(name.trim(), localId) > 0

    suspend fun animalCount(localId: String): Int = clientDao.animalCount(localId)

    suspend fun save(draft: ClientDraft): String {
        val existing = draft.localId?.let { clientDao.get(it) }
        val localId = existing?.client?.localId ?: UUID.randomUUID().toString()
        val isNew = existing == null
        val status = when {
            isNew -> SyncStatus.PENDING_CREATE
            existing?.client?.syncStatus == SyncStatus.PENDING_CREATE -> SyncStatus.PENDING_CREATE
            else -> SyncStatus.PENDING_UPDATE
        }
        clientDao.upsert(
            ClientEntity(
                localId = localId,
                serverId = existing?.client?.serverId,
                name = draft.name.trim(),
                cedula = draft.cedula.trim(),
                email = draft.email?.trim()?.ifBlank { null },
                phone = draft.phone.trim(),
                cellphone = draft.cellphone.trim(),
                city = draft.city.trim(),
                note = draft.note,
                syncStatus = status,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        clientDao.clearContacts(localId)
        clientDao.upsertContacts(
            draft.contacts.map {
                ClientContactEntity(
                    clientLocalId = localId,
                    name = it.name.trim(),
                    phone = it.phone.trim(),
                    cellphone = it.cellphone.trim(),
                )
            },
        )
        pendingOpDao.insert(
            PendingSyncOpEntity(
                id = UUID.randomUUID().toString(),
                entityType = SyncEngine.ENTITY_CLIENT,
                entityLocalId = localId,
                operation = if (status == SyncStatus.PENDING_CREATE) {
                    SyncEngine.OP_CREATE
                } else {
                    SyncEngine.OP_UPDATE
                },
                idempotencyKey = UUID.randomUUID().toString(),
                createdAt = System.currentTimeMillis(),
            ),
        )
        scheduler.requestSync()
        return localId
    }

    suspend fun delete(localId: String) {
        pendingOpDao.insert(
            PendingSyncOpEntity(
                id = UUID.randomUUID().toString(),
                entityType = SyncEngine.ENTITY_CLIENT,
                entityLocalId = localId,
                operation = SyncEngine.OP_DELETE,
                idempotencyKey = UUID.randomUUID().toString(),
                createdAt = System.currentTimeMillis(),
            ),
        )
        clientDao.markStatus(localId, SyncStatus.PENDING_UPDATE)
        scheduler.requestSync()
    }

    suspend fun retry(localId: String) {
        clientDao.markStatus(localId, SyncStatus.PENDING_UPDATE)
        scheduler.requestSync()
    }
}
