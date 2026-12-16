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
import com.medvet.android.data.remote.dto.AppointmentAttendDto
import com.medvet.android.data.remote.dto.AppointmentTransitionDto
import com.medvet.android.data.remote.dto.ConsultationWriteDto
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
    val status: String? = null,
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

    /** Pull-to-refresh: fuerza un sync completo (push + pull) sin pasar por WorkManager. */
    suspend fun refresh() {
        scheduler.syncNow()
    }

    /**
     * Atiende la cita creando la consulta con `POST /appointments/{id}/attend`.
     *
     * why: el servidor enlaza `consultation_id` + `status=attended` en una transaccion; transicionar
     * antes de que la consulta exista devolvia 409 APPOINTMENT_REQUIRES_CONSULTATION — #48
     */
    suspend fun attend(
        localId: String,
        consultation: ConsultationWriteDto,
    ): Result<AppointmentAttendDto> {
        val existing = dao.get(localId) ?: return Result.failure(ApiFailure.NotFound())
        val serverId = existing.serverId
            ?: return Result.failure(ApiFailure.NotFound("La cita aún no existe en el servidor."))
        return try {
            val attended = api.attendAppointment(serverId, UUID.randomUUID().toString(), consultation)
            dao.upsert(
                existing.copy(
                    status = AppointmentStatus.ATTENDED,
                    consultationId = attended.consultation.id,
                    syncStatus = SyncStatus.SYNCED,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            pendingOpDao.deleteForEntity(localId)
            Result.success(attended)
        } catch (error: IOException) {
            Result.failure(error.toApiFailure())
        } catch (error: HttpException) {
            Result.failure(error.toApiFailure())
        }
    }

    suspend fun save(draft: AppointmentDraft): Result<String> {
        val existing = draft.localId?.let { dao.get(it) }
        val localId = existing?.localId ?: UUID.randomUUID().toString()
        val pendingCreate = existing == null || existing.serverId == null
        val entity = AppointmentEntity(
            localId = localId,
            serverId = existing?.serverId,
            animalLocalId = draft.animalLocalId,
            animalServerId = draft.animalServerId ?: existing?.animalServerId,
            professionalId = draft.professionalId,
            consultationTypeName = draft.consultationTypeName.trim().ifBlank { "Consulta general" },
            startAt = draft.startAt,
            endAt = draft.endAt,
            status = draft.status ?: existing?.status ?: AppointmentStatus.PENDING,
            notes = draft.notes,
            consultationId = existing?.consultationId,
            syncStatus = if (pendingCreate) SyncStatus.PENDING_CREATE else SyncStatus.PENDING_UPDATE,
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsert(entity)
        val operation = enqueueSingleOp(
            localId,
            if (pendingCreate) SyncEngine.OP_CREATE else SyncEngine.OP_UPDATE,
        )
        return dispatch(entity, operation)
    }

    suspend fun transition(localId: String, status: String): Result<Unit> {
        val existing = dao.get(localId) ?: return Result.failure(ApiFailure.NotFound())
        val serverId = existing.serverId
        if (serverId == null) {
            dao.upsert(
                existing.copy(
                    status = status,
                    syncStatus = SyncStatus.PENDING_CREATE,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            ensureQueued(
                existing.localId,
                SyncStatus.PENDING_CREATE,
                SyncEngine.OP_CREATE,
            )
            scheduler.requestSync()
            return Result.success(Unit)
        }
        dao.upsert(
            existing.copy(
                status = status,
                syncStatus = SyncStatus.PENDING_UPDATE,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        val operation = enqueueSingleOp(localId, SyncEngine.OP_TRANSITION)
        return try {
            api.transitionAppointment(serverId, AppointmentTransitionDto(status))
            dao.markSynced(localId, serverId)
            pendingOpDao.deleteForEntity(localId)
            Result.success(Unit)
        } catch (error: IOException) {
            scheduler.requestSync()
            Result.success(Unit)
        } catch (error: HttpException) {
            failTransition(existing, operation, error.toApiFailure())
        } catch (failure: ApiFailure) {
            failTransition(existing, operation, failure)
        }
    }

    suspend fun delete(localId: String) {
        val existing = dao.get(localId) ?: return
        if (existing.serverId == null) {
            pendingOpDao.deleteForEntity(localId)
            dao.delete(localId)
            return
        }
        enqueueSingleOp(localId, SyncEngine.OP_DELETE)
        dao.markStatus(localId, SyncStatus.PENDING_UPDATE)
        scheduler.requestSync()
    }

    suspend fun retry(localId: String) {
        val entity = dao.get(localId) ?: return
        val pendingCreate = entity.serverId == null
        dao.markStatus(
            localId,
            if (pendingCreate) SyncStatus.PENDING_CREATE else SyncStatus.PENDING_UPDATE,
        )
        val current = pendingOpDao.forEntity(localId).firstOrNull()
        val operation = when {
            current?.operation == SyncEngine.OP_DELETE -> SyncEngine.OP_DELETE
            pendingCreate -> SyncEngine.OP_CREATE
            // why: una transicion fallida no es un PATCH de datos; `AppointmentUpdateDto` no lleva
            // `status`, asi que convertirla en OP_UPDATE perdia el cambio de estado — #111
            current?.operation == SyncEngine.OP_TRANSITION -> SyncEngine.OP_TRANSITION
            else -> SyncEngine.OP_UPDATE
        }
        enqueueSingleOp(localId, operation, reuse = current?.takeIf { it.operation == operation })
        scheduler.requestSync()
    }

    private suspend fun dispatch(
        entity: AppointmentEntity,
        operation: PendingSyncOpEntity,
    ): Result<String> {
        if (entity.animalServerId == null) {
            scheduler.requestSync()
            return Result.success(entity.localId)
        }
        return when (val outcome = tryPush(entity, operation)) {
            PushOutcome.Synced -> Result.success(entity.localId)
            PushOutcome.Deferred -> {
                scheduler.requestSync()
                Result.success(entity.localId)
            }
            is PushOutcome.Rejected -> Result.failure(outcome.failure)
        }
    }

    private suspend fun tryPush(
        entity: AppointmentEntity,
        operation: PendingSyncOpEntity,
    ): PushOutcome {
        if (operation.operation !in PUSHABLE_OPS) return PushOutcome.Deferred
        val serverId = entity.serverId
        if (serverId == null && operation.operation == SyncEngine.OP_UPDATE) {
            return PushOutcome.Deferred
        }
        return try {
            when (operation.operation) {
                SyncEngine.OP_CREATE -> {
                    val created = api.createAppointment(operation.idempotencyKey, entity.toCreateDto())
                    dao.markSynced(entity.localId, created.id)
                }
                else -> {
                    if (serverId == null) return PushOutcome.Deferred
                    api.updateAppointment(serverId, operation.idempotencyKey, entity.toUpdateDto())
                    dao.markStatus(entity.localId, SyncStatus.SYNCED)
                }
            }
            pendingOpDao.deleteForEntity(entity.localId)
            PushOutcome.Synced
        } catch (error: IOException) {
            PushOutcome.Deferred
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
    ): PushOutcome {
        if (!failure.isTerminalRejection()) {
            pendingOpDao.markAttempt(operation.id, failure.message)
            return PushOutcome.Deferred
        }
        // why: una cita nueva rechazada (409 o 422) no existe en el servidor; dejarla como
        // FAILED_CONFLICT la mostraba como fantasma en la agenda — #48/#111
        if (entity.serverId == null && failure.clearsRejectedCreation()) {
            pendingOpDao.deleteForEntity(entity.localId)
            dao.delete(entity.localId)
            return PushOutcome.Rejected(failure)
        }
        pendingOpDao.markTerminal(operation.id, failure.message)
        if (failure is ApiFailure.Conflict || failure is ApiFailure.Validation) {
            dao.markStatus(entity.localId, SyncStatus.FAILED_CONFLICT)
        }
        return PushOutcome.Rejected(failure)
    }

    private suspend fun failTransition(
        existing: AppointmentEntity,
        operation: PendingSyncOpEntity,
        failure: ApiFailure,
    ): Result<Unit> {
        if (!failure.isTerminalRejection()) {
            pendingOpDao.markAttempt(operation.id, failure.message)
            scheduler.requestSync()
            return Result.success(Unit)
        }
        pendingOpDao.markTerminal(operation.id, failure.message)
        if (failure is ApiFailure.Conflict || failure is ApiFailure.Validation) {
            dao.get(existing.localId)?.let { current ->
                dao.upsert(current.copy(syncStatus = SyncStatus.FAILED_CONFLICT))
            }
        }
        return Result.failure(failure)
    }

    private suspend fun ensureQueued(localId: String, syncStatus: SyncStatus, operation: String) {
        dao.markStatus(localId, syncStatus)
        val current = pendingOpDao.forEntity(localId).firstOrNull()
        if (current?.operation == operation) return
        enqueueSingleOp(localId, operation)
    }

    private suspend fun enqueueSingleOp(
        localId: String,
        operation: String,
        reuse: PendingSyncOpEntity? = null,
    ): PendingSyncOpEntity {
        val previous = reuse?.takeIf { it.operation == operation }
        val op = PendingSyncOpEntity(
            id = previous?.id ?: UUID.randomUUID().toString(),
            entityType = SyncEngine.ENTITY_APPOINTMENT,
            entityLocalId = localId,
            operation = operation,
            idempotencyKey = previous?.idempotencyKey ?: UUID.randomUUID().toString(),
            createdAt = previous?.createdAt ?: System.currentTimeMillis(),
            attempts = previous?.attempts ?: 0,
            lastError = null,
        )
        pendingOpDao.deleteForEntity(localId)
        pendingOpDao.insert(op)
        return op
    }

    private fun ApiFailure.isServerRejection(): Boolean = when (this) {
        is ApiFailure.BadRequest,
        is ApiFailure.Forbidden,
        is ApiFailure.NotFound,
        is ApiFailure.Unauthorized,
        is ApiFailure.Validation,
        is ApiFailure.Conflict,
        -> true
        else -> false
    }

    /** Un 401 es transitorio (sesion vencida) y se reintenta cuando el login se renueve. */
    private fun ApiFailure.isTerminalRejection(): Boolean =
        isServerRejection() && this !is ApiFailure.Unauthorized

    /** Rechazos que garantizan que la cita nueva nunca quedo creada en el servidor. */
    private fun ApiFailure.clearsRejectedCreation(): Boolean =
        this is ApiFailure.Conflict || this is ApiFailure.Validation

    private sealed interface PushOutcome {
        data object Synced : PushOutcome

        data object Deferred : PushOutcome

        data class Rejected(val failure: ApiFailure) : PushOutcome
    }

    private companion object {
        val PUSHABLE_OPS = setOf(SyncEngine.OP_CREATE, SyncEngine.OP_UPDATE)
    }
}
