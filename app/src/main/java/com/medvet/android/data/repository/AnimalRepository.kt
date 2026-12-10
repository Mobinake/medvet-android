package com.medvet.android.data.repository

import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.core.sync.SyncTrigger
import com.medvet.android.data.local.AnimalDao
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.PendingOpDao
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

data class AnimalDraft(
    val localId: String? = null,
    val ownerLocalId: String,
    val specieId: Int,
    val breedId: Int,
    val colorId: Int? = null,
    val name: String,
    val sex: String? = null,
    val fur: String? = null,
    val birthdate: String? = null,
    val spayNeuter: Boolean = false,
    val spayNeuterDate: String? = null,
    val microchip: String = "",
    val isDeceased: Boolean = false,
    val note: String = "",
)

@Singleton
class AnimalRepository @Inject constructor(
    private val animalDao: AnimalDao,
    private val pendingOpDao: PendingOpDao,
    private val scheduler: SyncTrigger,
    private val api: com.medvet.android.data.remote.MedVetApi,
) {
    fun observe(query: String): Flow<List<AnimalEntity>> = animalDao.observe(query)

    fun observeByOwner(ownerLocalId: String): Flow<List<AnimalEntity>> =
        animalDao.observeByOwner(ownerLocalId)

    fun observeOne(localId: String): Flow<AnimalEntity?> = animalDao.observeOne(localId)

    fun observePendingCount(): Flow<Int> = pendingOpDao.observePendingCount()

    fun observeFailedOps(): Flow<List<PendingSyncOpEntity>> =
        pendingOpDao.observeFailedOps(SyncEngine.ENTITY_ANIMAL)

    suspend fun get(localId: String): AnimalEntity? = animalDao.get(localId)

    /** Pull-to-refresh: fuerza un sync completo (push + pull). */
    suspend fun refresh() {
        scheduler.syncNow()
    }

    suspend fun save(draft: AnimalDraft): String {
        val existing = draft.localId?.let { animalDao.get(it) }
        val localId = existing?.localId ?: UUID.randomUUID().toString()
        val serverId = existing?.serverId
        val status = if (serverId == null) SyncStatus.PENDING_CREATE else SyncStatus.PENDING_UPDATE
        val previousKey = pendingOpDao.forEntity(localId).firstOrNull()?.idempotencyKey
        val entity = AnimalEntity(
            localId = localId,
            serverId = serverId,
            ownerLocalId = draft.ownerLocalId,
            specieId = draft.specieId,
            breedId = draft.breedId,
            colorId = draft.colorId,
            name = draft.name.trim(),
            sex = draft.sex,
            fur = draft.fur,
            birthdate = draft.birthdate,
            spayNeuter = draft.spayNeuter,
            spayNeuterDate = draft.spayNeuterDate,
            microchip = draft.microchip.trim(),
            isDeceased = draft.isDeceased,
            note = draft.note,
            syncStatus = status,
            updatedAt = System.currentTimeMillis(),
        )
        val keepKey = previousKey != null && existing != null && existing.mismoCuerpo(entity)
        animalDao.upsert(entity)
        enqueueSingleOp(
            localId,
            if (status == SyncStatus.PENDING_CREATE) SyncEngine.OP_CREATE else SyncEngine.OP_UPDATE,
            if (keepKey) previousKey else null,
        )
        scheduler.requestSync()
        return localId
    }

    suspend fun delete(localId: String) {
        val current = animalDao.get(localId) ?: return
        if (current.serverId == null) {
            // why: un animal creado offline no existe en el servidor; se borra de verdad para no
            // dejar una fila fantasma en PENDING_UPDATE — #48
            pendingOpDao.deleteForEntity(localId)
            animalDao.delete(localId)
            return
        }
        enqueueSingleOp(localId, SyncEngine.OP_DELETE)
        animalDao.markStatus(localId, SyncStatus.PENDING_UPDATE)
        scheduler.requestSync()
    }

    suspend fun retry(localId: String) {
        val current = animalDao.get(localId) ?: return
        val previous = pendingOpDao.forEntity(localId).firstOrNull()
        if (previous?.operation == SyncEngine.OP_DELETE) {
            // why: reintentar un borrado fallido no puede resucitar el animal como update — #48
            animalDao.markStatus(localId, SyncStatus.PENDING_UPDATE)
            enqueueSingleOp(localId, SyncEngine.OP_DELETE, previous.idempotencyKey)
            scheduler.requestSync()
            return
        }
        val status = if (current.serverId == null) {
            SyncStatus.PENDING_CREATE
        } else {
            SyncStatus.PENDING_UPDATE
        }
        animalDao.markStatus(localId, status)
        enqueueSingleOp(
            localId,
            if (status == SyncStatus.PENDING_CREATE) SyncEngine.OP_CREATE else SyncEngine.OP_UPDATE,
            previous?.idempotencyKey,
        )
        scheduler.requestSync()
    }

    suspend fun dependencies(localId: String): Int? {
        val animal = animalDao.get(localId) ?: return null
        val serverId = animal.serverId ?: return 0
        return runCatching { api.animalDeleteCheck(serverId).total }.getOrNull()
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
                entityType = SyncEngine.ENTITY_ANIMAL,
                entityLocalId = localId,
                operation = operation,
                idempotencyKey = idempotencyKey ?: UUID.randomUUID().toString(),
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    private fun AnimalEntity.mismoCuerpo(other: AnimalEntity): Boolean =
        ownerLocalId == other.ownerLocalId && specieId == other.specieId && breedId == other.breedId &&
            colorId == other.colorId && name == other.name && sex == other.sex && fur == other.fur &&
            birthdate == other.birthdate && spayNeuter == other.spayNeuter &&
            spayNeuterDate == other.spayNeuterDate && microchip == other.microchip &&
            isDeceased == other.isDeceased && note == other.note
}
