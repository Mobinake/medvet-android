package com.medvet.android.feature.sync

import androidx.annotation.StringRes
import com.medvet.android.R
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.data.local.PendingSyncOpEntity

enum class SyncRecordTarget { CLIENT, ANIMAL, APPOINTMENT }

data class SyncConflictItem(
    val id: String,
    val entityType: String,
    val entityLocalId: String,
    @param:StringRes val entityLabelRes: Int,
    @param:StringRes val operationLabelRes: Int,
    @param:StringRes val reasonRes: Int,
)

data class SyncStatusState(
    val offline: Boolean = false,
    val syncing: Boolean = false,
    val pendingCreate: Int = 0,
    val pendingUpdate: Int = 0,
    val conflicts: List<SyncConflictItem> = emptyList(),
) {
    val pendingCount: Int get() = pendingCreate + pendingUpdate
    val conflictCount: Int get() = conflicts.size
    val indicatorVisible: Boolean get() = syncIndicatorVisible(offline, syncing, conflictCount)
}

fun syncIndicatorVisible(offline: Boolean, syncing: Boolean, conflictCount: Int): Boolean =
    offline || syncing || conflictCount > 0

@StringRes
fun syncEntityLabelRes(entityType: String): Int = when (entityType) {
    SyncEngine.ENTITY_CLIENT -> R.string.sync_entity_client
    SyncEngine.ENTITY_ANIMAL -> R.string.sync_entity_animal
    SyncEngine.ENTITY_APPOINTMENT -> R.string.sync_entity_appointment
    SyncEngine.ENTITY_CONSULTATION -> R.string.sync_entity_consultation
    SyncEngine.ENTITY_VACCINE -> R.string.sync_entity_vaccine
    SyncEngine.ENTITY_EXAM -> R.string.sync_entity_exam
    SyncEngine.ENTITY_EXAM_NAME -> R.string.sync_entity_exam_name
    SyncEngine.ENTITY_EXAM_ATTACHMENT -> R.string.sync_entity_exam_attachment
    else -> R.string.sync_entity_other
}

@StringRes
fun syncOperationLabelRes(operation: String): Int = when (operation) {
    SyncEngine.OP_CREATE -> R.string.sync_op_create
    SyncEngine.OP_UPDATE, SyncEngine.OP_TRANSITION -> R.string.sync_op_update
    SyncEngine.OP_DELETE -> R.string.sync_op_delete
    else -> R.string.sync_op_other
}

@StringRes
fun syncConflictReasonRes(lastError: String?): Int {
    val error = lastError.orEmpty().lowercase()
    return when {
        error.isBlank() -> R.string.sync_reason_unknown
        hasCode(error, 403) || error.anyOf("forbidden", "permiso", "permission") ->
            R.string.sync_reason_forbidden
        hasCode(error, 404) || error.anyOf("not found", "no existe", "no encontrad") ->
            R.string.sync_reason_not_found
        hasCode(error, 409) || error.anyOf("conflict", "ya existe", "duplicad", "duplicate") ->
            R.string.sync_reason_conflict
        hasCode(error, 413) || error.anyOf("too large", "demasiado grande", "tamaño") ->
            R.string.sync_reason_too_large
        hasCode(error, 400) || hasCode(error, 422) ||
            error.anyOf("validation", "inválid", "invalid", "requerid", "required") ->
            R.string.sync_reason_invalid
        error.anyOf("network", "timeout", "sin red", "conexion", "conexión", "connection") ->
            R.string.sync_reason_network
        else -> R.string.sync_reason_unknown
    }
}

fun syncRecordTarget(
    entityType: String,
    canViewClients: Boolean,
    canViewAnimals: Boolean,
    canViewAppointments: Boolean,
): SyncRecordTarget? = when (entityType) {
    SyncEngine.ENTITY_CLIENT -> SyncRecordTarget.CLIENT.takeIf { canViewClients }
    SyncEngine.ENTITY_ANIMAL -> SyncRecordTarget.ANIMAL.takeIf { canViewAnimals }
    SyncEngine.ENTITY_APPOINTMENT -> SyncRecordTarget.APPOINTMENT.takeIf { canViewAppointments }
    else -> null
}

fun buildSyncStatus(
    ops: List<PendingSyncOpEntity>,
    offline: Boolean,
    syncing: Boolean,
): SyncStatusState {
    val pending = ops.filterNot { it.terminal }
    val conflicts = ops.filter { it.terminal }.map { op ->
        SyncConflictItem(
            id = op.id,
            entityType = op.entityType,
            entityLocalId = op.entityLocalId,
            entityLabelRes = syncEntityLabelRes(op.entityType),
            operationLabelRes = syncOperationLabelRes(op.operation),
            reasonRes = syncConflictReasonRes(op.lastError),
        )
    }
    return SyncStatusState(
        offline = offline,
        syncing = syncing,
        pendingCreate = pending.count { it.operation == SyncEngine.OP_CREATE },
        pendingUpdate = pending.count { it.operation != SyncEngine.OP_CREATE },
        conflicts = conflicts,
    )
}

private fun hasCode(error: String, code: Int): Boolean =
    Regex("\\b$code\\b").containsMatchIn(error)

private fun String.anyOf(vararg needles: String): Boolean = needles.any { it in this }
