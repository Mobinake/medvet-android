package com.medvet.android.data.repository

import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.remote.dto.AppointmentCreateDto
import com.medvet.android.data.remote.dto.AppointmentDto
import com.medvet.android.data.remote.dto.AppointmentUpdateDto
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

internal fun parseServerInstant(value: String): Long = runCatching {
    Instant.parse(value).toEpochMilli()
}.getOrElse {
    LocalDateTime.parse(value).toInstant(ZoneOffset.UTC).toEpochMilli()
}

internal fun Long.toServerDateTime(): String = Instant.ofEpochMilli(this).toString()

internal fun AppointmentDto.toEntity(
    localId: String,
    previous: AppointmentEntity? = null,
    animalLocalId: String? = null,
): AppointmentEntity = AppointmentEntity(
    localId = localId,
    serverId = id,
    animalLocalId = animalLocalId ?: previous?.animalLocalId ?: "server-$animalId",
    animalServerId = animalId,
    professionalId = professionalId,
    consultationTypeName = consultationTypeName,
    startAt = parseServerInstant(startAt),
    endAt = parseServerInstant(endAt),
    status = status,
    notes = notes,
    consultationId = consultationId,
    syncStatus = SyncStatus.SYNCED,
    updatedAt = previous?.updatedAt ?: System.currentTimeMillis(),
)

internal fun AppointmentEntity.toCreateDto(): AppointmentCreateDto = AppointmentCreateDto(
    animalId = requireNotNull(animalServerId),
    professionalId = professionalId,
    consultationTypeName = consultationTypeName,
    startAt = startAt.toServerDateTime(),
    endAt = endAt.toServerDateTime(),
    notes = notes,
)

internal fun AppointmentEntity.toUpdateDto(): AppointmentUpdateDto = AppointmentUpdateDto(
    animalId = requireNotNull(animalServerId),
    professionalId = professionalId,
    consultationTypeName = consultationTypeName,
    startAt = startAt.toServerDateTime(),
    endAt = endAt.toServerDateTime(),
    notes = notes,
)
