package com.medvet.android.data.repository

import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.core.sync.SyncTrigger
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
    val zipcode: String = "",
    val street: String = "",
    val streetComplement: String = "",
    val number: Int? = null,
    val district: String = "",
    val city: String = "",
    val state: String = "",
    val country: String = "PY",
    val note: String = "",
    val contacts: List<ContactDraft> = emptyList(),
)

@Singleton
class ClientRepository @Inject constructor(
    private val clientDao: ClientDao,
    private val pendingOpDao: PendingOpDao,
    private val scheduler: SyncTrigger,
) {
    fun observe(query: String): Flow<List<ClientWithContacts>> = clientDao.observe(query)

    fun observeOne(localId: String): Flow<ClientWithContacts?> = clientDao.observeOne(localId)

    fun observeAll(): Flow<List<ClientEntity>> = clientDao.observeAllClients()

    fun observePendingCount(): Flow<Int> = pendingOpDao.observePendingCount()

    fun observeFailedOps(): Flow<List<PendingSyncOpEntity>> =
        pendingOpDao.observeFailedOps(SyncEngine.ENTITY_CLIENT)

    // Espejo local de clientDeleteCheck: cuenta los animales aunque no haya conexión.
    suspend fun clientDeleteCheck(localId: String): Int = clientDao.animalCount(localId)

    suspend fun hasDuplicateName(name: String, localId: String): Boolean =
        clientDao.countSameName(name.trim(), localId) > 0

    suspend fun animalCount(localId: String): Int = clientDao.animalCount(localId)

    suspend fun get(localId: String): ClientWithContacts? = clientDao.get(localId)

    /** Pull-to-refresh: fuerza un sync completo (push + pull). */
    suspend fun refresh() {
        scheduler.syncNow()
    }

    suspend fun save(draft: ClientDraft): String {
        val existing = draft.localId?.let { clientDao.get(it) }
        val localId = existing?.client?.localId ?: UUID.randomUUID().toString()
        val serverId = existing?.client?.serverId
        val status = if (serverId == null) SyncStatus.PENDING_CREATE else SyncStatus.PENDING_UPDATE
        val previousKey = pendingOpDao.forEntity(localId).firstOrNull()?.idempotencyKey
        val entity = ClientEntity(
            localId = localId,
            serverId = serverId,
            name = draft.name.trim(),
            cedula = draft.cedula.trim(),
            email = draft.email?.trim()?.ifBlank { null },
            phone = draft.phone.trim(),
            cellphone = draft.cellphone.trim(),
            zipcode = draft.zipcode.trim(),
            street = draft.street.trim(),
            streetComplement = draft.streetComplement.trim(),
            number = draft.number,
            district = draft.district.trim(),
            city = draft.city.trim(),
            state = draft.state.trim(),
            country = draft.country.trim().ifBlank { "PY" },
            note = draft.note,
            syncStatus = status,
            updatedAt = System.currentTimeMillis(),
        )
        val contacts = draft.contacts.map {
            ClientContactEntity(
                clientLocalId = localId,
                name = it.name.trim(),
                phone = it.phone.trim(),
                cellphone = it.cellphone.trim(),
            )
        }
        val keepKey = previousKey != null && existing != null &&
            existing.client.mismoCuerpo(entity) && existing.contacts.mismosContactos(contacts)
        clientDao.upsert(entity)
        clientDao.clearContacts(localId)
        clientDao.upsertContacts(contacts)
        enqueueSingleOp(
            localId,
            if (status == SyncStatus.PENDING_CREATE) SyncEngine.OP_CREATE else SyncEngine.OP_UPDATE,
            if (keepKey) previousKey else null,
        )
        scheduler.requestSync()
        return localId
    }

    suspend fun delete(localId: String) {
        val current = clientDao.get(localId) ?: return
        if (current.client.serverId == null) {
            // why: un cliente creado offline no existe en el servidor; se borra de verdad para no
            // dejar una fila fantasma en PENDING_UPDATE — #48
            pendingOpDao.deleteForEntity(localId)
            clientDao.clearContacts(localId)
            clientDao.delete(localId)
            return
        }
        enqueueSingleOp(localId, SyncEngine.OP_DELETE)
        clientDao.markStatus(localId, SyncStatus.PENDING_UPDATE)
        scheduler.requestSync()
    }

    suspend fun retry(localId: String) {
        val current = clientDao.get(localId) ?: return
        val previous = pendingOpDao.forEntity(localId).firstOrNull()
        if (previous?.operation == SyncEngine.OP_DELETE) {
            // why: reintentar un borrado fallido no puede resucitar la fila como update — #48
            clientDao.markStatus(localId, SyncStatus.PENDING_UPDATE)
            enqueueSingleOp(localId, SyncEngine.OP_DELETE, previous.idempotencyKey)
            scheduler.requestSync()
            return
        }
        val status = if (current.client.serverId == null) {
            SyncStatus.PENDING_CREATE
        } else {
            SyncStatus.PENDING_UPDATE
        }
        clientDao.markStatus(localId, status)
        enqueueSingleOp(
            localId,
            if (status == SyncStatus.PENDING_CREATE) SyncEngine.OP_CREATE else SyncEngine.OP_UPDATE,
            previous?.idempotencyKey,
        )
        scheduler.requestSync()
    }

    private suspend fun enqueueSingleOp(
        localId: String,
        operation: String,
        idempotencyKey: String? = null,
    ) {
        pendingOpDao.deleteForEntity(localId)
        pendingOpDao.insert(
            PendingSyncOpEntity(
                id = UUID.randomUUID().toString(),
                entityType = SyncEngine.ENTITY_CLIENT,
                entityLocalId = localId,
                operation = operation,
                idempotencyKey = idempotencyKey ?: UUID.randomUUID().toString(),
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    private fun ClientEntity.mismoCuerpo(other: ClientEntity): Boolean =
        name == other.name && cedula == other.cedula && email == other.email &&
            phone == other.phone && cellphone == other.cellphone && zipcode == other.zipcode &&
            street == other.street && streetComplement == other.streetComplement && number == other.number &&
            district == other.district && city == other.city && state == other.state &&
            country == other.country && note == other.note

    private fun List<ClientContactEntity>.mismosContactos(other: List<ClientContactEntity>): Boolean =
        size == other.size && zip(other).all { (uno, dos) ->
            uno.name == dos.name && uno.phone == dos.phone && uno.cellphone == dos.cellphone
        }
}
