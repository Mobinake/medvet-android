package com.medvet.android.data.repository

import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.core.sync.SyncScheduler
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
    private val scheduler: SyncScheduler,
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

    suspend fun save(draft: AnimalDraft): String {
        val existing = draft.localId?.let { animalDao.get(it) }
        val localId = existing?.localId ?: UUID.randomUUID().toString()
        val status = when {
            existing == null -> SyncStatus.PENDING_CREATE
            existing.syncStatus == SyncStatus.PENDING_CREATE -> SyncStatus.PENDING_CREATE
            else -> SyncStatus.PENDING_UPDATE
        }
        animalDao.upsert(
            AnimalEntity(
                localId = localId,
                serverId = existing?.serverId,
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
            ),
        )
        enqueueSingleOp(
            localId,
            if (status == SyncStatus.PENDING_CREATE) SyncEngine.OP_CREATE else SyncEngine.OP_UPDATE,
        )
        scheduler.requestSync()
        return localId
    }

    suspend fun delete(localId: String) {
        enqueueSingleOp(localId, SyncEngine.OP_DELETE)
        animalDao.markStatus(localId, SyncStatus.PENDING_UPDATE)
        scheduler.requestSync()
    }

    suspend fun retry(localId: String) {
        animalDao.markStatus(localId, SyncStatus.PENDING_UPDATE)
        enqueueSingleOp(localId, SyncEngine.OP_UPDATE)
        scheduler.requestSync()
    }

    suspend fun dependencies(localId: String): Int? {
        val animal = animalDao.get(localId) ?: return null
        val serverId = animal.serverId ?: return 0
        return runCatching { api.animalDeleteCheck(serverId).total }.getOrNull()
    }

    private suspend fun enqueueSingleOp(localId: String, operation: String) {
        pendingOpDao.deleteForEntity(localId)
        pendingOpDao.insert(
            PendingSyncOpEntity(
                id = UUID.randomUUID().toString(),
                entityType = SyncEngine.ENTITY_ANIMAL,
                entityLocalId = localId,
                operation = operation,
                idempotencyKey = UUID.randomUUID().toString(),
                createdAt = System.currentTimeMillis(),
            ),
        )
    }
}
