package com.medvet.android.core.sync

import com.medvet.android.data.local.AnimalDao
import com.medvet.android.data.local.AnimalEntity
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
import com.medvet.android.data.remote.dto.ClientDto
import com.medvet.android.data.remote.dto.ClientWriteDto
import com.medvet.android.data.remote.dto.ContactDto
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import retrofit2.HttpException

@Singleton
class SyncEngine @Inject constructor(
    private val api: MedVetApi,
    private val catalogDao: CatalogDao,
    private val clientDao: ClientDao,
    private val animalDao: AnimalDao,
    private val pendingOpDao: PendingOpDao,
    private val stateStore: SyncStateStore,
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
                else -> pendingOpDao.delete(op.id)
            }
        }
    }

    suspend fun pull() {
        catalogDao.upsertSpecies(api.species().map { SpecieEntity(it.id, it.name) })
        catalogDao.upsertBreeds(api.breeds().map { BreedEntity(it.id, it.name, it.specieId) })
        catalogDao.upsertColors(api.colors().map { ColorEntity(it.id, it.name, it.specieId) })
        pullClients()
        pullAnimals()
    }

    private suspend fun pullClients() {
        val since = stateStore.lastClientsSync()
        val page = api.clients(updatedSince = since)
        page.items.forEach { dto ->
            val existing = clientDao.findByServerId(dto.id)
            if (existing != null && existing.syncStatus != SyncStatus.SYNCED) return@forEach
            val localId = existing?.localId ?: "server-${dto.id}"
            clientDao.upsert(dto.toEntity(localId, existing))
            clientDao.clearContacts(localId)
            clientDao.upsertContacts(
                dto.contacts.map { ClientContactEntity(clientLocalId = localId, name = it.name, phone = it.phone, cellphone = it.cellphone) },
            )
        }
        stateStore.setLastClientsSync(Instant.now().toString())
    }

    private suspend fun pullAnimals() {
        val since = stateStore.lastAnimalsSync()
        val page = api.animals(updatedSince = since)
        page.items.forEach { dto ->
            val existing = animalDao.findByServerId(dto.id)
            if (existing != null && existing.syncStatus != SyncStatus.SYNCED) return@forEach
            val owner = clientDao.findByServerId(dto.ownerId) ?: return@forEach
            animalDao.upsert(dto.toEntity(existing?.localId ?: "server-${dto.id}", owner.localId, existing))
        }
        stateStore.setLastAnimalsSync(Instant.now().toString())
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

    private suspend fun markConflict(
        entityType: String,
        localId: String,
        op: PendingSyncOpEntity,
        error: HttpException,
    ) {
        if (error.code() in CONFLICT_CODES) {
            val message = "HTTP ${error.code()}"
            pendingOpDao.markAttempt(op.id, message)
            if (entityType == ENTITY_CLIENT) {
                clientDao.markStatus(localId, SyncStatus.FAILED_CONFLICT)
            } else {
                animalDao.markStatus(localId, SyncStatus.FAILED_CONFLICT)
            }
        } else {
            throw IOException("Error ${error.code()} al sincronizar", error)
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
        const val OP_CREATE = "create"
        const val OP_UPDATE = "update"
        const val OP_DELETE = "delete"

        private val CONFLICT_CODES = setOf(400, 409, 422)
    }
}
