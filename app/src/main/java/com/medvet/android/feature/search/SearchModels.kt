package com.medvet.android.feature.search

import com.medvet.android.data.local.AnimalSearchRow
import com.medvet.android.data.local.AppointmentSearchRow
import com.medvet.android.data.local.ClientSearchRow
import com.medvet.android.data.remote.dto.SearchItemDto
import com.medvet.android.data.remote.dto.SearchResultDto
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class SearchKind { CLIENT, ANIMAL, APPOINTMENT }

data class SearchHit(
    val kind: SearchKind,
    val label: String,
    val subtitle: String,
    val localId: String? = null,
    val serverId: Int? = null,
)

data class SearchTarget(val kind: SearchKind, val localId: String)

fun ClientSearchRow.toHit(): SearchHit = SearchHit(
    kind = SearchKind.CLIENT,
    label = name,
    subtitle = subtitleOf(cedula, cellphone.ifBlank { phone }, city),
    localId = localId,
    serverId = serverId,
)

fun AnimalSearchRow.toHit(): SearchHit = SearchHit(
    kind = SearchKind.ANIMAL,
    label = name,
    subtitle = subtitleOf(ownerName, specieName, breedName),
    localId = localId,
    serverId = serverId,
)

fun AppointmentSearchRow.toHit(): SearchHit = SearchHit(
    kind = SearchKind.APPOINTMENT,
    label = consultationTypeName,
    subtitle = subtitleOf(animalName, ownerName, shortDate(startAt)),
    localId = localId,
    serverId = serverId,
)

fun SearchItemDto.toHit(): SearchHit? {
    val kind = when (type) {
        "client" -> SearchKind.CLIENT
        "animal" -> SearchKind.ANIMAL
        "appointment" -> SearchKind.APPOINTMENT
        else -> return null
    }
    return SearchHit(kind = kind, label = label, subtitle = subtitle, serverId = id)
}

fun SearchResultDto.toHits(): List<SearchHit> = buildList {
    clients.mapNotNullTo(this) { it.toHit() }
    animals.mapNotNullTo(this) { it.toHit() }
    appointments.mapNotNullTo(this) { it.toHit() }
}

// why: el detalle se abre por localId; el remoto se resuelve contra Room y se descarta si no hay copia — #43
fun mergeHits(local: List<SearchHit>, remote: List<SearchHit>): List<SearchHit> {
    val localServerIds = local.mapNotNull { hit -> hit.serverId?.let { serverKey(hit.kind, it) } }.toSet()
    val unsyncedLabels = local.filter { it.serverId == null }
        .map { labelKey(it.kind, it.label) }
        .toSet()
    val extras = remote.filter { hit ->
        val idKey = hit.serverId?.let { serverKey(hit.kind, it) }
        val duplicated = (idKey != null && idKey in localServerIds) ||
            labelKey(hit.kind, hit.label) in unsyncedLabels
        !duplicated
    }.distinctBy { hit ->
        hit.serverId?.let { serverKey(hit.kind, it) } ?: labelKey(hit.kind, hit.label)
    }
    return local + extras
}

private fun serverKey(kind: SearchKind, serverId: Int): String = "${kind.name}#$serverId"

private fun labelKey(kind: SearchKind, label: String): String =
    "${kind.name}:${label.trim().lowercase()}"

private fun subtitleOf(vararg parts: String): String =
    parts.filter { it.isNotBlank() }.joinToString(" · ")

private val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

private fun shortDate(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFormat)
