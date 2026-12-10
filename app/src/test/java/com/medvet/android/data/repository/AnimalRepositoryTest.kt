package com.medvet.android.data.repository

import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.testing.FakeSyncTrigger
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.testing.FakeAnimalDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimalRepositoryTest {
    private val animals = FakeAnimalDao()
    private val pending = FakePendingOpDao()
    private val api = FakeMedVetApi()
    private val repository = AnimalRepository(animals, pending, FakeSyncTrigger(), api)

    private fun draft(name: String = "Michi") = AnimalDraft(
        localId = "animal-1",
        ownerLocalId = "dueño-1",
        specieId = 1,
        breedId = 2,
        colorId = 3,
        name = name,
        sex = "F",
        fur = "corto",
        birthdate = "2022-04-05",
        spayNeuter = true,
        spayNeuterDate = "2024-06-07",
        microchip = "123456789",
        isDeceased = false,
        note = "Manso",
    )

    private fun conflictoSinServidor() {
        animals.rows["animal-1"] = AnimalEntity(
            localId = "animal-1",
            ownerLocalId = "dueño-1",
            specieId = 1,
            breedId = 2,
            colorId = 3,
            name = "Michi",
            sex = "F",
            fur = "corto",
            birthdate = "2022-04-05",
            spayNeuter = true,
            spayNeuterDate = "2024-06-07",
            microchip = "123456789",
            isDeceased = false,
            note = "Manso",
            syncStatus = SyncStatus.FAILED_CONFLICT,
        )
        pending.rows += PendingSyncOpEntity(
            id = "op-original",
            entityType = SyncEngine.ENTITY_ANIMAL,
            entityLocalId = "animal-1",
            operation = SyncEngine.OP_CREATE,
            idempotencyKey = "clave-original",
            createdAt = 1L,
            lastError = "422 Validation",
        )
    }

    @Test
    fun `editar dos veces un pending create deja una sola operacion create`() = runBlocking {
        animals.rows["animal-1"] = AnimalEntity(
            localId = "animal-1",
            ownerLocalId = "dueño-1",
            specieId = 1,
            breedId = 2,
            name = "Original",
            syncStatus = SyncStatus.PENDING_CREATE,
        )

        repository.save(draft("Primera edición"))
        repository.save(draft("Segunda edición"))

        assertEquals(1, pending.rows.size)
        assertEquals(SyncEngine.OP_CREATE, pending.rows.single().operation)
        assertEquals(SyncEngine.ENTITY_ANIMAL, pending.rows.single().entityType)
        assertEquals("Segunda edición", animals.rows["animal-1"]?.name)
    }

    @Test
    fun `editar un failed conflict reemplaza la operacion vieja`() = runBlocking {
        animals.rows["animal-1"] = AnimalEntity(
            localId = "animal-1",
            serverId = 11,
            ownerLocalId = "dueño-1",
            specieId = 1,
            breedId = 2,
            name = "Conflicto",
            syncStatus = SyncStatus.FAILED_CONFLICT,
        )
        pending.rows += PendingSyncOpEntity(
            id = "op-vieja",
            entityType = SyncEngine.ENTITY_ANIMAL,
            entityLocalId = "animal-1",
            operation = SyncEngine.OP_CREATE,
            idempotencyKey = "clave-vieja",
            createdAt = 1L,
            lastError = "409 Conflict",
        )

        repository.save(draft("Corregido"))

        assertEquals(1, pending.rows.size)
        val operation = pending.rows.single()
        assertNotEquals("op-vieja", operation.id)
        assertEquals(SyncEngine.OP_UPDATE, operation.operation)
        assertNull(operation.lastError)
        assertEquals(SyncStatus.PENDING_UPDATE, animals.rows["animal-1"]?.syncStatus)
    }

    @Test
    fun `save conserva spayNeuterDate y el resto de campos del animal`() = runBlocking {
        val localId = repository.save(draft())

        val stored = animals.rows.getValue(localId)
        assertEquals("2024-06-07", stored.spayNeuterDate)
        assertTrue(stored.spayNeuter)
        assertEquals("2022-04-05", stored.birthdate)
        assertEquals(3, stored.colorId)
        assertEquals("F", stored.sex)
        assertEquals("corto", stored.fur)
        assertEquals("123456789", stored.microchip)
        assertEquals("Manso", stored.note)
        assertEquals(SyncStatus.PENDING_CREATE, stored.syncStatus)
    }

    @Test
    fun `retry reencola una operacion update`() = runBlocking {
        animals.rows["animal-1"] = AnimalEntity(
            localId = "animal-1",
            serverId = 4,
            ownerLocalId = "dueño-1",
            specieId = 1,
            breedId = 2,
            name = "Fallido",
            syncStatus = SyncStatus.FAILED_CONFLICT,
        )
        pending.rows += PendingSyncOpEntity(
            id = "op-vieja",
            entityType = SyncEngine.ENTITY_ANIMAL,
            entityLocalId = "animal-1",
            operation = SyncEngine.OP_CREATE,
            idempotencyKey = "clave-vieja",
            createdAt = 1L,
            lastError = "conflicto",
        )

        repository.retry("animal-1")

        assertEquals(SyncStatus.PENDING_UPDATE, animals.rows["animal-1"]?.syncStatus)
        assertEquals(1, pending.rows.size)
        assertEquals(SyncEngine.OP_UPDATE, pending.rows.single().operation)
        assertNotEquals("op-vieja", pending.rows.single().id)
    }

    @Test
    fun `save sobre failed conflict sin serverId reencola create con la misma clave`() = runBlocking {
        conflictoSinServidor()

        repository.save(draft())

        assertEquals(1, pending.rows.size)
        assertEquals(SyncEngine.OP_CREATE, pending.rows.single().operation)
        assertEquals("clave-original", pending.rows.single().idempotencyKey)
        assertEquals(SyncStatus.PENDING_CREATE, animals.rows["animal-1"]?.syncStatus)
        assertNull(animals.rows["animal-1"]?.serverId)
    }

    @Test
    fun `save sobre failed conflict sin serverId con cuerpo nuevo usa clave nueva`() = runBlocking {
        conflictoSinServidor()

        repository.save(draft("Michi Corregido"))

        assertEquals(SyncEngine.OP_CREATE, pending.rows.single().operation)
        assertNotEquals("clave-original", pending.rows.single().idempotencyKey)
        assertEquals(SyncStatus.PENDING_CREATE, animals.rows["animal-1"]?.syncStatus)
    }

    @Test
    fun `retry sobre failed conflict sin serverId reencola create con la misma clave`() = runBlocking {
        conflictoSinServidor()

        repository.retry("animal-1")

        assertEquals(1, pending.rows.size)
        assertEquals(SyncEngine.OP_CREATE, pending.rows.single().operation)
        assertEquals("clave-original", pending.rows.single().idempotencyKey)
        assertEquals(SyncStatus.PENDING_CREATE, animals.rows["animal-1"]?.syncStatus)
    }

    @Test
    fun `borrar un animal creado offline lo elimina localmente y limpia la cola`() = runBlocking {
        animals.rows["animal-1"] = AnimalEntity(
            localId = "animal-1",
            ownerLocalId = "dueño-1",
            specieId = 1,
            breedId = 2,
            name = "Michi",
            syncStatus = SyncStatus.PENDING_CREATE,
        )
        pending.insert(
            PendingSyncOpEntity(
                id = "op-create",
                entityType = SyncEngine.ENTITY_ANIMAL,
                entityLocalId = "animal-1",
                operation = SyncEngine.OP_CREATE,
                idempotencyKey = "clave",
                createdAt = 1L,
            ),
        )

        repository.delete("animal-1")

        // why: sin id del servidor no hay nada que borrar alla y la fila no puede quedar visible — #48
        assertNull(animals.rows["animal-1"])
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `retry despues de un delete fallido vuelve a encolar el delete`() = runBlocking {
        animals.rows["animal-1"] = AnimalEntity(
            localId = "animal-1",
            serverId = 9,
            ownerLocalId = "dueño-1",
            specieId = 1,
            breedId = 2,
            name = "Michi",
            syncStatus = SyncStatus.PENDING_UPDATE,
        )
        pending.insert(
            PendingSyncOpEntity(
                id = "op-delete",
                entityType = SyncEngine.ENTITY_ANIMAL,
                entityLocalId = "animal-1",
                operation = SyncEngine.OP_DELETE,
                idempotencyKey = "clave-delete",
                createdAt = 1L,
            ),
        )

        repository.retry("animal-1")

        // why: reintentar no puede resucitar el animal como update — #48
        assertEquals(SyncEngine.OP_DELETE, pending.rows.single().operation)
        assertEquals("clave-delete", pending.rows.single().idempotencyKey)
    }
}
