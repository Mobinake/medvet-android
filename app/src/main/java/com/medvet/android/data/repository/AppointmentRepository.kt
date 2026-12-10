package com.medvet.android.data.repository

import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.core.sync.SyncTrigger
import com.medvet.android.data.local.AppointmentDao
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.PendingOpDao
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.AppointmentTransitionDto
import com.medvet.android.domain.model.AppointmentStatus
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import retrofit2.HttpException

data class AppointmentDraft(
    val localId: String? = null,
    val animalLocalId: String,
    val animalServerId: Int? = null,
    val professionalId: Int? = null,
    val consultationTypeName: String = "Consulta general",
    val startAt: Long,
    val endAt: Long,
    val notes: String = "",
    val status: String = AppointmentStatus.PENDING,
)

@Singleton
class AppointmentRepository @Inject constructor(
    private val dao: AppointmentDao,
    private val pendingOpDao: PendingOpDao,
    private val scheduler: SyncTrigger,
    private val api: MedVetApi,
) {
    fun observeRange(startAt: Long, endAt: Long): Flow<List<AppointmentEntity>> =
        dao.observeRange(startAt, endAt)

    fun observeNext(fromAt: Long, limit: Int = 8): Flow<List<AppointmentEntity>> =
        dao.observeNext(fromAt, limit)

    fun observeOne(localId: String): Flow<AppointmentEntity?> = dao.observeOne(localId)

    fun observePending(): Flow<List<AppointmentEntity>> = dao.observePending()

    fun observePendingCount(): Flow<Int> = pendingOpDao.observePendingCount()

    fun observeFailedOps(): Flow<List<PendingSyncOpEntity>> =
        pendingOpDao.observeFailedOps(SyncEngine.ENTITY_APPOINTMENT)

    suspend fun get(localId: String): AppointmentEntity? = dao.get(localId)

    suspend fun save(draft: AppointmentDraft): Result<String> {
        val existing = draft.localId?.let { dao.get(it) }
        val localId = existing?.localId ?: UUID.randomUUID().toString()
        val status = when {
            existing == null -> SyncStatus.PENDING_CREATE
            existing.syncStatus == SyncStatus.PENDING_CREATE -> SyncStatus.PENDING_CREATE
            else -> SyncStatus.PENDING_UPDATE
        }
        val entity = AppointmentEntity(
            localId = localId,
            serverId = existing?.serverId,
            animalLocalId = draft.animalLocalId,
            animalServerId = draft.animalServerId ?: existing?.animalServerId,
            professionalId = draft.professionalId,
            consultationTypeName = draft.consultationTypeName.trim().ifBlank { "Consulta general" },
            startAt = draft.startAt,
            endAt = draft.endAt,
            status = draft.status,
            notes = draft.notes,
            consultationId = existing?.consultationId,
            syncStatus = status,
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsert(entity)
        enqueueSingleOp(
            localId,
            if (status == SyncStatus.PENDING_CREATE) SyncEngine.OP_CREATE else SyncEngine.OP_UPDATE,
        )
        scheduler.requestSync()
        val operation = pendingOpDao.forEntity(localId).firstOrNull() ?: return Result.success(localId)
        if (entity.animalServerId == null) return Result.success(localId)
        return tryPush(entity, operation)
    }

    suspend fun transition(localId: String, status: String): Result<Unit> {
        val existing = dao.get(localId) ?: return Result.failure(ApiFailure.NotFound())
        dao.upsert(existing.copy(status = status, syncStatus = SyncStatus.PENDING_UPDATE))
        enqueueSingleOp(localId, SyncEngine.OP_TRANSITION)
        scheduler.requestSync()
        val serverId = existing.serverId ?: return Result.success(Unit)
        val operation = pendingOpDao.forEntity(localId).firstOrNull() ?: return Result.success(Unit)
        return try {
            api.transitionAppointment(serverId, AppointmentTransitionDto(status))
            dao.markSynced(localId, serverId)
            pendingOpDao.deleteForEntity(localId)
            Result.success(Unit)
        } catch (error: IOException) {
            Result.success(Unit)
        } catch (error: HttpException) {
            val failure = error.toApiFailure()
            pendingOpDao.markAttempt(operation.id, failure.message)
            if (failure is ApiFailure.Conflict) {
                dao.upsert(existing.copy(syncStatus = SyncStatus.FAILED_CONFLICT))
            }
            Result.failure(failure)
        } catch (failure: ApiFailure) {
            pendingOpDao.markAttempt(operation.id, failure.message)
            if (failure is ApiFailure.Conflict) {
                dao.upsert(existing.copy(syncStatus = SyncStatus.FAILED_CONFLICT))
            }
            Result.failure(failure)
        }
    }

    suspend fun delete(localId: String) {
        enqueueSingleOp(localId, SyncEngine.OP_DELETE)
        dao.markStatus(localId, SyncStatus.PENDING_UPDATE)
        scheduler.requestSync()
    }

    suspend fun retry(localId: String) {
        val entity = dao.get(localId) ?: return
        dao.markStatus(localId, SyncStatus.PENDING_UPDATE)
        enqueueSingleOp(
            localId,
            if (entity.serverId == null) SyncEngine.OP_CREATE else SyncEngine.OP_UPDATE,
        )
        scheduler.requestSync()
    }

    private suspend fun tryPush(
        entity: AppointmentEntity,
        operation: PendingSyncOpEntity,
    ): Result<String> {
        if (operation.operation !in setOf(SyncEngine.OP_CREATE, SyncEngine.OP_UPDATE)) {
            return Result.success(entity.localId)
        }
        if (operation.operation == SyncEngine.OP_UPDATE && entity.serverId == null) {
            return Result.success(entity.localId)
        }
        return try {
            when (operation.operation) {
                SyncEngine.OP_CREATE -> {
                    val created = api.createAppointment(operation.idempotencyKey, entity.toCreateDto())
                    dao.markSynced(entity.localId, created.id)
                }
                else -> {
                    api.updateAppointment(
                        requireNotNull(entity.serverId),
                        operation.idempotencyKey,
                        entity.toUpdateDto(),
                    )
                    dao.markStatus(entity.localId, SyncStatus.SYNCED)
                }
            }
            pendingOpDao.deleteForEntity(entity.localId)
            Result.success(entity.localId)
        } catch (error: IOException) {
            Result.success(entity.localId)
        } catch (error: HttpException) {
            failPush(entity, operation, error.toApiFailure())
        } catch (failure: ApiFailure) {
            failPush(entity, operation, failure)
        }
    }

    private suspend fun failPush(
        entity: AppointmentEntity,
        operation: PendingSyncOpEntity,
        failure: ApiFailure,
    ): Result<String> {
        pendingOpDao.markAttempt(operation.id, failure.message)
        if (failure is ApiFailure.Conflict) {
            dao.markStatus(entity.localId, SyncStatus.FAILED_CONFLICT)
            return Result.failure(ApiFailure.Conflict(failure.detail))
        }
        return Result.success(entity.localId)
    }

    private suspend fun enqueueSingleOp(localId: String, operation: String) {
        pendingOpDao.deleteForEntity(localId)
        pendingOpDao.insert(
            PendingSyncOpEntity(
                id = UUID.randomUUID().toString(),
                entityType = SyncEngine.ENTITY_APPOINTMENT,
                entityLocalId = localId,
                operation = operation,
                idempotencyKey = UUID.randomUUID().toString(),
                createdAt = System.currentTimeMillis(),
            ),
        )
    }
}
