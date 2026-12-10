package com.medvet.android.core.sync

import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.data.local.AnimalDao
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.AppointmentDao
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.BreedEntity
import com.medvet.android.data.local.CatalogDao
import com.medvet.android.data.local.ClientContactEntity
import com.medvet.android.data.local.ClientDao
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.ColorEntity
import com.medvet.android.data.local.PendingOpDao
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SpecieEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.AnimalDto
import com.medvet.android.data.remote.dto.AnimalWriteDto
import com.medvet.android.data.remote.dto.AppointmentTransitionDto
import com.medvet.android.data.remote.dto.ClientDto
import com.medvet.android.data.remote.dto.ClientWriteDto
import com.medvet.android.data.remote.dto.ContactDto
import com.medvet.android.data.repository.toCreateDto
import com.medvet.android.data.repository.toEntity
import com.medvet.android.data.repository.toUpdateDto
import com.medvet.android.domain.model.AppointmentStatus
import java.io.IOException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import retrofit2.HttpException

@Singleton
class SyncEngine @Inject constructor(
    private val api: MedVetApi,
    private val catalogDao: CatalogDao,
    private val clientDao: ClientDao,
    private val animalDao: AnimalDao,
    private val appointmentDao: AppointmentDao,
    private val pendingOpDao: PendingOpDao,
    private val stateStore: SyncStateStore,
    private val auth: AuthGateway,
) {
    suspend fun sync() {
        push()
        pull()
    }

    suspend fun push() {
        pendingOpDao.all().forEach { op ->
            when (op.entityType) {
                ENTITY_CLIENT -> pushClient(op)
                ENTITY_ANIMAL -> pushAnimal(op)
                ENTITY_APPOINTMENT -> pushAppointment(op)
                else -> pendingOpDao.delete(op.id)
            }
        }
    }

    suspend fun pull() {
        catalogDao.upsertSpecies(api.species().map { SpecieEntity(it.id, it.name) })
        catalogDao.upsertBreeds(api.breeds().map { BreedEntity(it.id, it.name, it.specieId) })
        catalogDao.upsertColors(api.colors().map { ColorEntity(it.id, it.name, it.specieId) })
        if (currentPermissions().contains(PERMISSION_CLIENT_VIEW)) {
            pullClients()
        }
        pullAnimals()
        if (currentPermissions().contains(PERMISSION_APPOINTMENT_VIEW)) {
            pullAppointments()
        }
    }

    private suspend fun pullAppointments() {
        val monday = LocalDate.now().with(DayOfWeek.MONDAY)
        val weekStart = monday.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val weekEnd = monday.plusDays(WEEK_DAYS)
            .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val kept = mutableSetOf<Int>()
        var offset = 0
        while (true) {
            // why: AppointmentOut no expone updated_at, el pull de la semana es completo — #41
            val page = api.appointments(
                date = monday.toString(),
                view = "week",
                updatedSince = null,
                limit = PAGE_SIZE,
                offset = offset,
            )
            page.items.forEach { dto ->
                kept += dto.id
                val existing = appointmentDao.findByServerId(dto.id)
                if (existing != null && existing.syncStatus != SyncStatus.SYNCED) return@forEach
                val animalLocalId = animalDao.findByServerId(dto.animalId)?.localId
                if (animalLocalId == null && existing == null) return@forEach
                appointmentDao.upsert(
                    dto.toEntity(existing?.localId ?: "server-${dto.id}", existing, animalLocalId),
                )
            }
            offset += page.items.size
            if (page.items.isEmpty() || offset >= page.total) break
        }
        appointmentDao.deleteSyncedNotIn(weekStart, weekEnd, kept.ifEmpty { setOf(NO_SERVER_ID) }.toList())
    }

    private fun currentPermissions(): Set<String> =
        (auth.state.value as? SessionState.LoggedIn)?.user?.permissions ?: emptySet()

    private suspend fun pullClients() {
        var offset = 0
        var maxUpdated: String? = null
        while (true) {
            val page = api.clients(
                updatedSince = stateStore.lastClientsSync(),
                limit = PAGE_SIZE,
                offset = offset,
            )
            page.items.forEach { dto ->
                maxUpdated = later(maxUpdated, dto.updatedAt)
                val existing = clientDao.findByServerId(dto.id)
                if (existing != null && existing.syncStatus != SyncStatus.SYNCED) return@forEach
                val localId = existing?.localId ?: "server-${dto.id}"
                clientDao.upsert(dto.toEntity(localId, existing))
                clientDao.clearContacts(localId)
                clientDao.upsertContacts(
                    dto.contacts.map {
                        ClientContactEntity(
                            clientLocalId = localId,
                            name = it.name,
                            phone = it.phone,
                            cellphone = it.cellphone,
                        )
                    },
                )
            }
            offset += page.items.size
            if (page.items.isEmpty() || offset >= page.total) break
        }
        maxUpdated?.let { stateStore.setLastClientsSync(it) }
    }

    private suspend fun pullAnimals() {
        var offset = 0
        var maxUpdated: String? = null
        while (true) {
            val page = api.animals(
                updatedSince = stateStore.lastAnimalsSync(),
                limit = PAGE_SIZE,
                offset = offset,
            )
            page.items.forEach { dto ->
                maxUpdated = later(maxUpdated, dto.updatedAt)
                val existing = animalDao.findByServerId(dto.id)
                if (existing != null && existing.syncStatus != SyncStatus.SYNCED) return@forEach
                val ownerLocalId = ownerLocalId(dto.ownerId)
                animalDao.upsert(
                    dto.toEntity(existing?.localId ?: "server-${dto.id}", ownerLocalId, existing),
                )
            }
            offset += page.items.size
            if (page.items.isEmpty() || offset >= page.total) break
        }
        maxUpdated?.let { stateStore.setLastAnimalsSync(it) }
    }

    private suspend fun ownerLocalId(ownerServerId: Int): String {
        val existing = clientDao.findByServerId(ownerServerId)
        if (existing != null) return existing.localId
        // why: el animal importa aunque el rol no pueda listar clientes — #30
        val placeholderId = "server-$ownerServerId"
        val placeholder = ClientEntity(
            localId = placeholderId,
            serverId = ownerServerId,
            name = "Cliente #$ownerServerId",
            syncStatus = SyncStatus.SYNCED,
            updatedAt = System.currentTimeMillis(),
        )
        clientDao.upsert(placeholder)
        return placeholderId
    }

    private fun later(current: String?, candidate: String): String? {
        if (candidate.isBlank()) return current
        if (current.isNullOrBlank()) return candidate
        return maxOf(current, candidate)
    }

    private suspend fun pushClient(op: PendingSyncOpEntity) {
        val stored = clientDao.get(op.entityLocalId)
        if (stored == null) {
            pendingOpDao.delete(op.id)
            return
        }
        val client = stored.client
        try {
            when (op.operation) {
                OP_DELETE -> {
                    client.serverId?.let { api.deleteClient(it) }
                    clientDao.delete(client.localId)
                    pendingOpDao.deleteForEntity(client.localId)
                }
                OP_CREATE -> {
                    val created = api.createClient(op.idempotencyKey, client.toWriteDto(stored.contacts))
                    clientDao.markSynced(client.localId, created.id)
                    pendingOpDao.delete(op.id)
                }
                OP_UPDATE -> {
                    val serverId = client.serverId
                    if (serverId == null) {
                        pendingOpDao.markAttempt(op.id, "Falta id de servidor")
                    } else {
                        api.updateClient(serverId, op.idempotencyKey, client.toWriteDto(stored.contacts))
                        clientDao.markStatus(client.localId, SyncStatus.SYNCED)
                        pendingOpDao.delete(op.id)
                    }
                }
            }
        } catch (error: HttpException) {
            markConflict(ENTITY_CLIENT, client.localId, op, error)
        }
    }

    private suspend fun pushAnimal(op: PendingSyncOpEntity) {
        val animal = animalDao.get(op.entityLocalId)
        if (animal == null) {
            pendingOpDao.delete(op.id)
            return
        }
        val owner = clientDao.get(animal.ownerLocalId)
        val ownerServerId = owner?.client?.serverId
        if (op.operation != OP_DELETE && ownerServerId == null) {
            pendingOpDao.markAttempt(op.id, "Propietario pendiente de sincronizar")
            return
        }
        try {
            when (op.operation) {
                OP_DELETE -> {
                    animal.serverId?.let { api.deleteAnimal(it) }
                    animalDao.delete(animal.localId)
                    pendingOpDao.deleteForEntity(animal.localId)
                }
                OP_CREATE -> {
                    val created = api.createAnimal(op.idempotencyKey, animal.toWriteDto(ownerServerId!!))
                    animalDao.markSynced(animal.localId, created.id)
                    pendingOpDao.delete(op.id)
                }
                OP_UPDATE -> {
                    val serverId = animal.serverId
                    if (serverId == null || ownerServerId == null) {
                        pendingOpDao.markAttempt(op.id, "Falta id de servidor")
                    } else {
                        api.updateAnimal(serverId, op.idempotencyKey, animal.toWriteDto(ownerServerId))
                        animalDao.markStatus(animal.localId, SyncStatus.SYNCED)
                        pendingOpDao.delete(op.id)
                    }
                }
            }
        } catch (error: HttpException) {
            markConflict(ENTITY_ANIMAL, animal.localId, op, error)
        }
    }

    private suspend fun pushAppointment(op: PendingSyncOpEntity) {
        val stored = appointmentDao.get(op.entityLocalId) ?: run {
            pendingOpDao.delete(op.id)
            return
        }
        val appointment = if (stored.animalServerId == null) {
            animalDao.get(stored.animalLocalId)?.serverId?.let { serverId ->
                stored.copy(animalServerId = serverId)
            } ?: stored
        } else {
            stored
        }
        val serverId = appointment.serverId
        try {
            when (op.operation) {
                OP_DELETE -> pushDelete(appointment, serverId)
                OP_CREATE -> {
                    if (appointment.animalServerId == null) {
                        pendingOpDao.markAttempt(op.id, "Animal pendiente de sincronizar")
                        return
                    }
                    val created = api.createAppointment(op.idempotencyKey, appointment.toCreateDto())
                    appointmentDao.markSynced(appointment.localId, created.id)
                    if (appointment.status != AppointmentStatus.PENDING) {
                        api.transitionAppointment(
                            created.id,
                            AppointmentTransitionDto(appointment.status),
                        )
                        appointmentDao.markSyncedStatus(appointment.localId, appointment.status)
                    }
                    pendingOpDao.delete(op.id)
                }
                OP_UPDATE -> {
                    if (serverId == null || appointment.animalServerId == null) {
                        pendingOpDao.markAttempt(op.id, "Cita pendiente de id de servidor")
                        return
                    }
                    api.updateAppointment(serverId, op.idempotencyKey, appointment.toUpdateDto())
                    appointmentDao.markStatus(appointment.localId, SyncStatus.SYNCED)
                    pendingOpDao.delete(op.id)
                }
                OP_TRANSITION -> {
                    if (serverId == null) {
                        pendingOpDao.markAttempt(op.id, "Cita pendiente de id de servidor")
                        return
                    }
                    api.transitionAppointment(serverId, AppointmentTransitionDto(appointment.status))
                    appointmentDao.markStatus(appointment.localId, SyncStatus.SYNCED)
                    pendingOpDao.delete(op.id)
                }
            }
        } catch (error: HttpException) {
            markConflict(ENTITY_APPOINTMENT, appointment.localId, op, error)
        }
    }

    private suspend fun pushDelete(appointment: AppointmentEntity, serverId: Int?) {
        try {
            if (serverId != null) {
                // why: el backend responde 204 vacio al borrar y 200 {"result":"cancelled"} cuando la
                // cita tiene consulta; solo la segunda conserva la fila — #41
                val body = api.deleteAppointment(serverId).body()
                if (body?.result == DELETE_CANCELLED) {
                    appointmentDao.markSyncedStatus(appointment.localId, AppointmentStatus.CANCELLED)
                } else {
                    appointmentDao.delete(appointment.localId)
                }
            } else {
                appointmentDao.delete(appointment.localId)
            }
        } catch (error: HttpException) {
            if (error.code() != HTTP_NOT_FOUND) throw error
            appointmentDao.delete(appointment.localId)
        }
        pendingOpDao.deleteForEntity(appointment.localId)
    }

    private suspend fun markConflict(
        entityType: String,
        localId: String,
        op: PendingSyncOpEntity,
        error: HttpException,
    ) {
        val failure = error.toApiFailure()
        val retryable = error.code() >= 500 || error.code() in RETRYABLE_CODES
        val message = (failure as? ApiFailure.Conflict)?.detail ?: "HTTP ${error.code()}"
        pendingOpDao.markAttempt(op.id, message)
        if (retryable) throw IOException("Error ${error.code()} al sincronizar", error)
        if (error.code() !in CONFLICT_CODES) return
        when (entityType) {
            ENTITY_CLIENT -> clientDao.markStatus(localId, SyncStatus.FAILED_CONFLICT)
            ENTITY_ANIMAL -> animalDao.markStatus(localId, SyncStatus.FAILED_CONFLICT)
            else -> appointmentDao.markStatus(localId, SyncStatus.FAILED_CONFLICT)
        }
    }

    private fun ClientDto.toEntity(localId: String, existing: ClientEntity?) = ClientEntity(
        localId = localId,
        serverId = id,
        name = name,
        cedula = cedula,
        email = email,
        phone = phone,
        cellphone = cellphone,
        zipcode = zipcode,
        street = street,
        streetComplement = streetComplement,
        number = number,
        district = district,
        city = city,
        state = state,
        country = country,
        note = note,
        syncStatus = SyncStatus.SYNCED,
        updatedAt = existing?.updatedAt ?: System.currentTimeMillis(),
    )

    private fun AnimalDto.toEntity(
        localId: String,
        ownerLocalId: String,
        existing: AnimalEntity?,
    ) = AnimalEntity(
        localId = localId,
        serverId = id,
        ownerLocalId = ownerLocalId,
        specieId = specieId,
        breedId = breedId,
        colorId = colorId,
        name = name,
        sex = sex,
        fur = fur,
        birthdate = birthdate,
        spayNeuter = spayNeuter,
        spayNeuterDate = spayNeuterDate,
        microchip = microchip,
        isDeceased = isDeceased,
        note = note,
        syncStatus = SyncStatus.SYNCED,
        updatedAt = existing?.updatedAt ?: System.currentTimeMillis(),
    )

    private fun ClientEntity.toWriteDto(contacts: List<ClientContactEntity>) = ClientWriteDto(
        name = name,
        cedula = cedula.ifBlank { null },
        email = email,
        phone = phone,
        cellphone = cellphone,
        zipcode = zipcode,
        street = street,
        streetComplement = streetComplement,
        number = number,
        district = district,
        city = city,
        state = state,
        country = country,
        note = note,
        contacts = contacts.map { ContactDto(name = it.name, phone = it.phone, cellphone = it.cellphone) },
    )

    private fun AnimalEntity.toWriteDto(ownerServerId: Int) = AnimalWriteDto(
        ownerId = ownerServerId,
        specieId = specieId,
        breedId = breedId,
        colorId = colorId,
        name = name,
        sex = sex,
        fur = fur,
        birthdate = birthdate,
        spayNeuter = spayNeuter,
        spayNeuterDate = spayNeuterDate,
        microchip = microchip,
        isDeceased = isDeceased,
        note = note,
    )

    companion object {
        const val ENTITY_CLIENT = "client"
        const val ENTITY_ANIMAL = "animal"
        const val ENTITY_APPOINTMENT = "appointment"
        const val OP_CREATE = "create"
        const val OP_UPDATE = "update"
        const val OP_DELETE = "delete"
        const val OP_TRANSITION = "transition"

        private const val PAGE_SIZE = 200
        private const val WEEK_DAYS = 7L
        private const val DELETE_CANCELLED = "cancelled"
        private const val NO_SERVER_ID = -1
        private const val HTTP_NOT_FOUND = 404
        private const val PERMISSION_CLIENT_VIEW = "client.view_client"
        private const val PERMISSION_APPOINTMENT_VIEW = "appointment.view_appointment"
        private val CONFLICT_CODES = setOf(400, 409, 422)
        private val RETRYABLE_CODES = setOf(401, 408, 425, 429)
    }
}
