package com.medvet.android.data.repository

import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.testing.FakeSyncTrigger
import com.medvet.android.data.local.ClientContactEntity
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.testing.FakeClientDao
import com.medvet.android.testing.FakePendingOpDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClientRepositoryTest {
    private val clients = FakeClientDao()
    private val pending = FakePendingOpDao()
    private val repository = ClientRepository(clients, pending, FakeSyncTrigger())

    private fun draft(name: String = "Ana") = ClientDraft(
        localId = "local-1",
        name = name,
        zipcode = "1101",
        street = "Av. Brasil",
        streetComplement = "Casa 2",
        number = 123,
        district = "Centro",
        city = "Asunción",
        state = "Capital",
        country = "PY",
        contacts = listOf(ContactDraft("María", "021000000", "0981000000")),
    )

    private fun conflictoSinServidor() {
        clients.rows["local-1"] = ClientEntity(
            localId = "local-1",
            name = "Ana",
            zipcode = "1101",
            street = "Av. Brasil",
            streetComplement = "Casa 2",
            number = 123,
            district = "Centro",
            city = "Asunción",
            state = "Capital",
            country = "PY",
            syncStatus = SyncStatus.FAILED_CONFLICT,
        )
        clients.contactRows["local-1"] = listOf(
            ClientContactEntity(
                clientLocalId = "local-1",
                name = "María",
                phone = "021000000",
                cellphone = "0981000000",
            ),
        )
        pending.rows += PendingSyncOpEntity(
            id = "op-original",
            entityType = SyncEngine.ENTITY_CLIENT,
            entityLocalId = "local-1",
            operation = SyncEngine.OP_CREATE,
            idempotencyKey = "clave-original",
            createdAt = 1L,
            lastError = "409 Conflict",
        )
    }

    @Test
    fun `editar dos veces un pending create deja una sola operacion create`() = runBlocking {
        clients.rows["local-1"] = ClientEntity(
            localId = "local-1",
            name = "Original",
            syncStatus = SyncStatus.PENDING_CREATE,
        )

        repository.save(draft("Primera edición"))
        repository.save(draft("Segunda edición"))

        assertEquals(1, pending.rows.size)
        assertEquals(SyncEngine.OP_CREATE, pending.rows.single().operation)
        assertEquals(SyncEngine.ENTITY_CLIENT, pending.rows.single().entityType)
        assertEquals("Segunda edición", clients.rows["local-1"]?.name)
    }

    @Test
    fun `editar un failed conflict reemplaza la operacion vieja`() = runBlocking {
        clients.rows["local-1"] = ClientEntity(
            localId = "local-1",
            serverId = 8,
            name = "Conflicto",
            syncStatus = SyncStatus.FAILED_CONFLICT,
        )
        pending.rows += PendingSyncOpEntity(
            id = "op-vieja",
            entityType = SyncEngine.ENTITY_CLIENT,
            entityLocalId = "local-1",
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
        assertEquals(SyncStatus.PENDING_UPDATE, clients.rows["local-1"]?.syncStatus)
    }

    @Test
    fun `save conserva todos los campos de direccion`() = runBlocking {
        val localId = repository.save(draft())

        val stored = clients.rows.getValue(localId)
        assertEquals("1101", stored.zipcode)
        assertEquals("Av. Brasil", stored.street)
        assertEquals("Casa 2", stored.streetComplement)
        assertEquals(123, stored.number)
        assertEquals("Centro", stored.district)
        assertEquals("Asunción", stored.city)
        assertEquals("Capital", stored.state)
        assertEquals("PY", stored.country)
        assertEquals(SyncStatus.PENDING_CREATE, stored.syncStatus)
        assertEquals(1, clients.contactRows.getValue(localId).size)
    }

    @Test
    fun `retry reencola una operacion update`() = runBlocking {
        clients.rows["local-1"] = ClientEntity(
            localId = "local-1",
            serverId = 3,
            name = "Fallido",
            syncStatus = SyncStatus.FAILED_CONFLICT,
        )
        pending.rows += PendingSyncOpEntity(
            id = "op-vieja",
            entityType = SyncEngine.ENTITY_CLIENT,
            entityLocalId = "local-1",
            operation = SyncEngine.OP_CREATE,
            idempotencyKey = "clave-vieja",
            createdAt = 1L,
            lastError = "conflicto",
        )

        repository.retry("local-1")

        assertEquals(SyncStatus.PENDING_UPDATE, clients.rows["local-1"]?.syncStatus)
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
        assertEquals(SyncStatus.PENDING_CREATE, clients.rows["local-1"]?.syncStatus)
        assertNull(clients.rows["local-1"]?.serverId)
    }

    @Test
    fun `save sobre failed conflict sin serverId con cuerpo nuevo usa clave nueva`() = runBlocking {
        conflictoSinServidor()

        repository.save(draft("Ana Corregida"))

        assertEquals(SyncEngine.OP_CREATE, pending.rows.single().operation)
        assertNotEquals("clave-original", pending.rows.single().idempotencyKey)
        assertEquals(SyncStatus.PENDING_CREATE, clients.rows["local-1"]?.syncStatus)
    }

    @Test
    fun `retry sobre failed conflict sin serverId reencola create con la misma clave`() = runBlocking {
        conflictoSinServidor()

        repository.retry("local-1")

        assertEquals(1, pending.rows.size)
        assertEquals(SyncEngine.OP_CREATE, pending.rows.single().operation)
        assertEquals("clave-original", pending.rows.single().idempotencyKey)
        assertEquals(SyncStatus.PENDING_CREATE, clients.rows["local-1"]?.syncStatus)
    }

    @Test
    fun `borrar un cliente creado offline lo elimina localmente y limpia la cola`() = runBlocking {
        clients.rows["local-1"] = ClientEntity(
            localId = "local-1",
            name = "Ana",
            syncStatus = SyncStatus.PENDING_CREATE,
        )
        pending.insert(
            PendingSyncOpEntity(
                id = "op-create",
                entityType = SyncEngine.ENTITY_CLIENT,
                entityLocalId = "local-1",
                operation = SyncEngine.OP_CREATE,
                idempotencyKey = "clave",
                createdAt = 1L,
            ),
        )

        repository.delete("local-1")

        assertNull(clients.rows["local-1"])
        assertEquals(0, pending.rows.size)
    }

    @Test
    fun `retry despues de un delete fallido vuelve a encolar el delete`() = runBlocking {
        clients.rows["local-1"] = ClientEntity(
            localId = "local-1",
            serverId = 9,
            name = "Ana",
            syncStatus = SyncStatus.PENDING_UPDATE,
        )
        pending.insert(
            PendingSyncOpEntity(
                id = "op-delete",
                entityType = SyncEngine.ENTITY_CLIENT,
                entityLocalId = "local-1",
                operation = SyncEngine.OP_DELETE,
                idempotencyKey = "clave-delete",
                createdAt = 1L,
            ),
        )

        repository.retry("local-1")

        assertEquals(SyncEngine.OP_DELETE, pending.rows.single().operation)
        assertEquals("clave-delete", pending.rows.single().idempotencyKey)
    }
}
