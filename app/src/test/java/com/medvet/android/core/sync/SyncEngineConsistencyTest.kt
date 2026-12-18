package com.medvet.android.core.sync

import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.core.session.SignupData
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.testing.FakeAnimalDao
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeAttachmentStore
import com.medvet.android.testing.FakeCatalogDao
import com.medvet.android.testing.FakeClientDao
import com.medvet.android.testing.FakeClinicalCatalogDao
import com.medvet.android.testing.FakeConsultationDao
import com.medvet.android.testing.FakeExamDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncStateStore
import com.medvet.android.testing.FakeVaccineDao
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncEngineConsistencyTest {
    private val clients = FakeClientDao()
    private val animals = FakeAnimalDao()
    private val appointments = FakeAppointmentDao()
    private val pending = FakePendingOpDao()
    private val api = FakeMedVetApi()

    private fun engine(auth: AuthGateway = TestAuth(PERMISSIVE)) = SyncEngine(
        api = api,
        catalogDao = FakeCatalogDao(),
        clientDao = clients,
        animalDao = animals,
        appointmentDao = appointments,
        pendingOpDao = pending,
        stateStore = FakeSyncStateStore(),
        auth = auth,
        clinicalCatalogDao = FakeClinicalCatalogDao(),
        consultationDao = FakeConsultationDao(),
        vaccineDao = FakeVaccineDao(),
        examDao = FakeExamDao(),
        attachmentStore = FakeAttachmentStore(),
        window = SyncWindow(),
    )

    @Test
    fun `sync concurrente se serializa con el mutex`() = runBlocking {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val calls = AtomicInteger(0)
        api.onClients = {
            calls.incrementAndGet()
            val current = active.incrementAndGet()
            maxActive.updateAndGet { maxOf(it, current) }
            delay(50)
            active.decrementAndGet()
        }
        val engine = engine()

        coroutineScope {
            listOf(async { engine.sync() }, async { engine.sync() }).awaitAll()
        }

        assertEquals(2, calls.get())
        assertEquals(1, maxActive.get())
    }

    @Test
    fun `delete de cita con 403 no borra la cita local y deja la op terminal`() = runBlocking {
        appointments.upsert(appointmentRow("cita-1"))
        pending.rows += deleteOp("cita-1")
        api.deleteAppointmentResponseCode = 403

        engine().push()

        assertNotNull(appointments.rows["cita-1"])
        assertEquals(SyncStatus.FAILED_CONFLICT, appointments.rows["cita-1"]?.syncStatus)
        val op = pending.rows.single()
        assertTrue(op.terminal)
        assertEquals("HTTP 403", op.lastError)
    }

    @Test
    fun `delete de cita con 500 conserva la cita y la op reintentable`() = runBlocking {
        appointments.upsert(appointmentRow("cita-1"))
        pending.rows += deleteOp("cita-1")
        api.deleteAppointmentResponseCode = 500

        val result = runCatching { engine().push() }

        assertTrue(result.isFailure)
        assertNotNull(appointments.rows["cita-1"])
        val op = pending.rows.single()
        assertFalse(op.terminal)
        assertEquals(1, op.attempts)
        assertEquals("HTTP 500", op.lastError)

        api.deleteAppointmentResponseCode = null
        engine().push()

        assertTrue(pending.rows.isEmpty())
        assertEquals(null, appointments.rows["cita-1"])
    }

    @Test
    fun `push de actualizacion de cliente no marca SYNCED si hay una op mas nueva`() = runBlocking {
        clients.rows["local-1"] = ClientEntity(
            localId = "local-1",
            serverId = 9,
            name = "Cliente local",
            syncStatus = SyncStatus.PENDING_UPDATE,
        )
        pending.rows += PendingSyncOpEntity(
            id = "op-old",
            entityType = SyncEngine.ENTITY_CLIENT,
            entityLocalId = "local-1",
            operation = SyncEngine.OP_UPDATE,
            idempotencyKey = "key-old",
            createdAt = 1L,
        )
        api.onUpdateClient = {
            pending.rows += PendingSyncOpEntity(
                id = "op-new",
                entityType = SyncEngine.ENTITY_CLIENT,
                entityLocalId = "local-1",
                operation = SyncEngine.OP_UPDATE,
                idempotencyKey = "key-new",
                createdAt = 2L,
            )
        }

        engine().push()

        assertEquals(SyncStatus.PENDING_UPDATE, clients.rows["local-1"]?.syncStatus)
        assertEquals(listOf("op-new"), pending.rows.map { it.id })
    }

    @Test
    fun `push de actualizacion de cita no marca SYNCED si hay una op mas nueva`() = runBlocking {
        appointments.upsert(appointmentRow("cita-1"))
        pending.rows += PendingSyncOpEntity(
            id = "op-old",
            entityType = SyncEngine.ENTITY_APPOINTMENT,
            entityLocalId = "cita-1",
            operation = SyncEngine.OP_UPDATE,
            idempotencyKey = "key-old",
            createdAt = 1L,
        )
        api.onUpdateAppointment = {
            pending.rows += PendingSyncOpEntity(
                id = "op-new",
                entityType = SyncEngine.ENTITY_APPOINTMENT,
                entityLocalId = "cita-1",
                operation = SyncEngine.OP_UPDATE,
                idempotencyKey = "key-new",
                createdAt = 2L,
            )
        }

        engine().push()

        assertEquals(SyncStatus.PENDING_UPDATE, appointments.rows["cita-1"]?.syncStatus)
        assertEquals(listOf("op-new"), pending.rows.map { it.id })
    }

    private fun appointmentRow(localId: String) = AppointmentEntity(
        localId = localId,
        serverId = 10,
        animalLocalId = "animal-1",
        animalServerId = 3,
        consultationTypeName = "Consulta general",
        startAt = 1_800_000_000_000L,
        endAt = 1_800_000_400_000L,
        status = AppointmentStatus.PENDING,
        syncStatus = SyncStatus.PENDING_UPDATE,
    )

    private fun deleteOp(localId: String) = PendingSyncOpEntity(
        id = "op-delete-$localId",
        entityType = SyncEngine.ENTITY_APPOINTMENT,
        entityLocalId = localId,
        operation = SyncEngine.OP_DELETE,
        idempotencyKey = "key-delete-$localId",
        createdAt = 1L,
    )

    private class TestAuth(permissions: Set<String>) : AuthGateway {
        private val _state = MutableStateFlow<SessionState>(
            SessionState.LoggedIn(
                UserAccount(
                    id = 1,
                    username = "test",
                    email = null,
                    fullName = "Test",
                    role = null,
                    isActive = true,
                    permissions = permissions,
                ),
            ),
        )
        override val state: StateFlow<SessionState> = _state

        override suspend fun bootstrap() = Unit

        override suspend fun login(username: String, password: String): Result<Unit> =
            Result.failure(UnsupportedOperationException("no usado"))

        override suspend fun signupOpen(): Result<Boolean> = Result.success(false)

        override suspend fun signup(data: SignupData): Result<Unit> =
            Result.failure(UnsupportedOperationException("no usado"))

        override suspend fun logout() = Unit

        override suspend fun changePassword(currentPassword: String, newPassword: String): Result<Unit> =
            Result.failure(UnsupportedOperationException("no usado"))

        override suspend fun refreshProfile() = Unit

        override suspend fun overrideServerUrl(url: String): Boolean = true
    }

    private companion object {
        val PERMISSIVE = setOf("client.view_client", "animal.view_animal")
    }
}
