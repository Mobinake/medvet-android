package com.medvet.android.core.sync

import com.medvet.android.data.local.AnimalDao
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.BreedEntity
import com.medvet.android.data.local.CatalogDao
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.ClientContactEntity
import com.medvet.android.data.local.ClientDao
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.ClientWithContacts
import com.medvet.android.data.local.ColorEntity
import com.medvet.android.data.local.PendingOpDao
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SpecieEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.AdminPasswordDto
import com.medvet.android.data.remote.dto.AnimalDeleteCheckDto
import com.medvet.android.data.remote.dto.AnimalDto
import com.medvet.android.data.remote.dto.AnimalPageDto
import com.medvet.android.data.remote.dto.AnimalWriteDto
import com.medvet.android.data.remote.dto.BreedDto
import com.medvet.android.data.remote.dto.ChangePasswordRequestDto
import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.data.remote.dto.ClinicConfigUpdateDto
import com.medvet.android.data.remote.dto.ClientDeleteCheckDto
import com.medvet.android.data.remote.dto.ClientDto
import com.medvet.android.data.remote.dto.ClientPageDto
import com.medvet.android.data.remote.dto.ClientWriteDto
import com.medvet.android.data.remote.dto.ColorDto
import com.medvet.android.data.remote.dto.AppointmentCreateDto
import com.medvet.android.data.remote.dto.AppointmentDeleteResultDto
import com.medvet.android.data.remote.dto.AppointmentDto
import com.medvet.android.data.remote.dto.AppointmentPageDto
import com.medvet.android.data.remote.dto.AppointmentTransitionDto
import com.medvet.android.data.remote.dto.AppointmentUpdateDto
import com.medvet.android.data.remote.dto.DashboardSummaryDto
import com.medvet.android.data.remote.dto.LoginRequestDto
import com.medvet.android.data.remote.dto.MeDto
import com.medvet.android.data.remote.dto.PulseDto
import com.medvet.android.data.remote.dto.RefreshRequestDto
import com.medvet.android.data.remote.dto.SignupRequestDto
import com.medvet.android.data.remote.dto.SignupStatusDto
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.data.remote.dto.SpecieDto
import com.medvet.android.data.remote.dto.TokenResponseDto
import com.medvet.android.data.remote.dto.UserCreateDto
import com.medvet.android.data.remote.dto.UserDto
import com.medvet.android.data.remote.dto.UserPageDto
import com.medvet.android.data.remote.dto.UserUpdateDto
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.core.session.SignupData
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.domain.model.UserAccount
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException

class SyncEngineTest {
    private val clients = FakeClientDao()
    private val animals = FakeAnimalDao()
    private val appointments = FakeAppointmentDao()
    private val pending = FakePendingOpDao()
    private val api = FakeApi()

    private fun engine(
        auth: FakeAuth = FakeAuth.permissive(),
        state: SyncStateStore = MemorySyncState(),
        window: SyncWindow = SyncWindow(),
    ): SyncEngine = SyncEngine(
        api = api,
        catalogDao = FakeCatalogDao(),
        clientDao = clients,
        animalDao = animals,
        appointmentDao = appointments,
        pendingOpDao = pending,
        stateStore = state,
        auth = auth,
        clinicalCatalogDao = com.medvet.android.testing.FakeClinicalCatalogDao(),
        consultationDao = com.medvet.android.testing.FakeConsultationDao(),
        vaccineDao = com.medvet.android.testing.FakeVaccineDao(),
        examDao = com.medvet.android.testing.FakeExamDao(),
        attachmentStore = com.medvet.android.testing.FakeAttachmentStore(),
        window = window,
    )

    @Test
    fun `push de cliente usa la idempotency key y marca synced`() = runBlocking {
        val op = pendingOp(operation = SyncEngine.OP_CREATE, entityLocalId = "local-1")
        clients.rows["local-1"] = clientRow("local-1")
        pending.rows += op
        api.createdClientId = 77

        engine().push()

        assertEquals(listOf("key-local-1"), api.clientKeys)
        assertEquals(77, clients.rows["local-1"]?.serverId)
        assertEquals(SyncStatus.SYNCED, clients.rows["local-1"]?.syncStatus)
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `409 deja el cliente en FAILED_CONFLICT y conserva la operacion`() = runBlocking {
        clients.rows["local-1"] = clientRow("local-1")
        pending.rows += pendingOp(operation = SyncEngine.OP_CREATE, entityLocalId = "local-1")
        api.clientErrorCode = 409

        engine().push()

        assertEquals(SyncStatus.FAILED_CONFLICT, clients.rows["local-1"]?.syncStatus)
        assertEquals(1, pending.rows.size)
        assertNotNull(pending.rows.first().lastError)
    }

    @Test
    fun `animal espera al propietario sin id de servidor`() = runBlocking {
        clients.rows["owner-1"] = clientRow("owner-1")
        animals.rows["animal-1"] = animalRow("animal-1", "owner-1")
        pending.rows += pendingOp(operation = SyncEngine.OP_CREATE, entityLocalId = "animal-1", type = SyncEngine.ENTITY_ANIMAL)

        engine().push()

        assertTrue(api.animalWrites.isEmpty())
        assertEquals(1, pending.rows.size)
        assertEquals(1, pending.rows.first().attempts)
    }

    @Test
    fun `pull no pisa registros pendientes`() = runBlocking {
        clients.rows["server-1"] = clientRow("server-1").copy(
            serverId = 1,
            syncStatus = SyncStatus.PENDING_UPDATE,
        )
        api.clientList = listOf(clientDto(1, "Nombre del servidor"))

        engine().pull()

        assertEquals("Cliente local", clients.rows["server-1"]?.name)
    }

    @Test
    fun `push de actualizacion usa updateClient y marca synced`() = runBlocking {
        clients.rows["local-1"] = clientRow("local-1").copy(serverId = 9, syncStatus = SyncStatus.PENDING_UPDATE)
        pending.rows += pendingOp(operation = SyncEngine.OP_UPDATE, entityLocalId = "local-1")

        engine().push()

        assertEquals(listOf(9), api.updatedClientIds)
        assertEquals(SyncStatus.SYNCED, clients.rows["local-1"]?.syncStatus)
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `pull de cliente sin permiso no llama al endpoint de clientes`() = runBlocking {
        api.clientList = listOf(clientDto(1, "Invisible"))

        engine(FakeAuth(emptySet())).pull()

        assertEquals(0, api.clientCalls)
        assertNull(clients.rows["server-1"])
    }

    @Test
    fun `pull conserva el animal aunque falte el dueno local`() = runBlocking {
        api.animalList = listOf(
            AnimalDto(id = 3, ownerId = 42, specieId = 1, breedId = 1, name = "Michi"),
        )

        engine().pull()

        val animal = animals.rows["server-3"]
        assertEquals("server-42", animal?.ownerLocalId)
        assertNotNull(clients.rows["server-42"])
    }

    @Test
    fun `422 deja el cliente en FAILED_CONFLICT`() = runBlocking {
        clients.rows["local-1"] = clientRow("local-1")
        pending.rows += pendingOp(operation = SyncEngine.OP_CREATE, entityLocalId = "local-1")
        api.clientErrorCode = 422

        engine().push()

        assertEquals(SyncStatus.FAILED_CONFLICT, clients.rows["local-1"]?.syncStatus)
    }

    @Test
    fun `pull pagina hasta agotar total y guarda el mayor updated_at del servidor`() = runBlocking {
        api.clientList = (1..250).map { id ->
            clientDto(id, "Cliente $id").copy(updatedAt = "2026-12-09T10:00:0${id % 10}Z")
        }

        val state = MemorySyncState()
        SyncEngine(
            api = api,
            catalogDao = FakeCatalogDao(),
            clientDao = clients,
            animalDao = animals,
            appointmentDao = appointments,
            pendingOpDao = pending,
            stateStore = state,
            auth = FakeAuth.permissive(),
            clinicalCatalogDao = com.medvet.android.testing.FakeClinicalCatalogDao(),
            consultationDao = com.medvet.android.testing.FakeConsultationDao(),
            vaccineDao = com.medvet.android.testing.FakeVaccineDao(),
            examDao = com.medvet.android.testing.FakeExamDao(),
            attachmentStore = com.medvet.android.testing.FakeAttachmentStore(),
            window = SyncWindow(),
        ).pull()

        assertEquals(2, api.clientCalls)
        assertEquals(250, clients.rows.size)
        assertEquals("2026-12-09T10:00:09Z", state.lastClientsSync())
    }

    @Test
    fun `push de cita encolada crea en el servidor y limpia la cola`() = runBlocking {
        appointments.upsert(appointmentRow("cita-1"))
        pending.rows += pendingOp(
            operation = SyncEngine.OP_CREATE,
            entityLocalId = "cita-1",
            type = SyncEngine.ENTITY_APPOINTMENT,
        )

        engine().push()

        assertEquals(1, api.appointmentCreateCalls)
        assertEquals(10, appointments.rows["cita-1"]?.serverId)
        assertEquals(SyncStatus.SYNCED, appointments.rows["cita-1"]?.syncStatus)
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `conflicto 409 de cita conserva el detalle en la cola`() = runBlocking {
        appointments.upsert(appointmentRow("cita-1"))
        pending.rows += pendingOp(
            operation = SyncEngine.OP_CREATE,
            entityLocalId = "cita-1",
            type = SyncEngine.ENTITY_APPOINTMENT,
        )
        api.appointmentCreateErrorCode = 409

        engine().push()

        assertEquals(SyncStatus.FAILED_CONFLICT, appointments.rows["cita-1"]?.syncStatus)
        assertEquals("HTTP 409", pending.rows.single().lastError)
        assertEquals(1, pending.rows.size)
    }

    @Test
    fun `push de actualizacion de cita usa updateAppointment y marca synced`() = runBlocking {
        appointments.upsert(
            appointmentRow("cita-1", serverId = 10, syncStatus = SyncStatus.PENDING_UPDATE),
        )
        pending.rows += pendingOp(
            operation = SyncEngine.OP_UPDATE,
            entityLocalId = "cita-1",
            type = SyncEngine.ENTITY_APPOINTMENT,
        )

        engine().push()

        assertEquals(listOf(10), api.appointmentUpdateIds)
        assertEquals("key-cita-1", api.appointmentUpdateKeys.single())
        assertEquals(SyncStatus.SYNCED, appointments.rows["cita-1"]?.syncStatus)
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `delete 204 vacio borra la fila y la cola`() = runBlocking {
        appointments.upsert(
            appointmentRow("cita-1", serverId = 10, syncStatus = SyncStatus.PENDING_UPDATE),
        )
        pending.rows += pendingOp(
            operation = SyncEngine.OP_DELETE,
            entityLocalId = "cita-1",
            type = SyncEngine.ENTITY_APPOINTMENT,
        )

        engine().push()

        assertEquals(1, api.appointmentDeleteCalls)
        assertNull(appointments.rows["cita-1"])
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `delete 200 cancelled conserva la cita como cancelada`() = runBlocking {
        appointments.upsert(
            appointmentRow("cita-1", serverId = 10, syncStatus = SyncStatus.PENDING_UPDATE),
        )
        pending.rows += pendingOp(
            operation = SyncEngine.OP_DELETE,
            entityLocalId = "cita-1",
            type = SyncEngine.ENTITY_APPOINTMENT,
        )
        api.appointmentDeleteBody = AppointmentDeleteResultDto("cancelled")

        engine().push()

        val row = appointments.rows["cita-1"]
        assertEquals(AppointmentStatus.CANCELLED, row?.status)
        assertEquals(SyncStatus.SYNCED, row?.syncStatus)
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `delete 404 limpia la fila local`() = runBlocking {
        appointments.upsert(
            appointmentRow("cita-1", serverId = 10, syncStatus = SyncStatus.PENDING_UPDATE),
        )
        pending.rows += pendingOp(
            operation = SyncEngine.OP_DELETE,
            entityLocalId = "cita-1",
            type = SyncEngine.ENTITY_APPOINTMENT,
        )
        api.appointmentDeleteErrorCode = 404

        engine().push()

        assertNull(appointments.rows["cita-1"])
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `push de transicion usa transitionAppointment y marca synced`() = runBlocking {
        appointments.upsert(
            appointmentRow(
                "cita-1",
                serverId = 10,
                status = AppointmentStatus.CONFIRMED,
                syncStatus = SyncStatus.PENDING_UPDATE,
            ),
        )
        pending.rows += pendingOp(
            operation = SyncEngine.OP_TRANSITION,
            entityLocalId = "cita-1",
            type = SyncEngine.ENTITY_APPOINTMENT,
        )

        engine().push()

        assertEquals(listOf(10), api.appointmentTransitionIds)
        assertEquals(AppointmentStatus.CONFIRMED, api.appointmentTransitionStatuses.single())
        assertEquals(SyncStatus.SYNCED, appointments.rows["cita-1"]?.syncStatus)
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `pull de citas resuelve el animal creado offline por su server id`() = runBlocking {
        animals.rows["animal-1"] = animalRow("animal-1", "owner-1")
            .copy(serverId = 5, syncStatus = SyncStatus.SYNCED)
        api.appointmentList = listOf(
            AppointmentDto(
                id = 20,
                animalId = 5,
                consultationTypeName = "Consulta general",
                startAt = weekInstant(9),
                endAt = weekInstant(10),
                status = AppointmentStatus.PENDING,
            ),
        )

        engine(FakeAuth.withAppointments()).pull()

        val row = appointments.rows["server-20"]
        assertEquals(20, row?.serverId)
        assertEquals("animal-1", row?.animalLocalId)
    }

    @Test
    fun `pull de citas cubre la semana visible mas el margen y no envia updated since`() = runBlocking {
        engine(FakeAuth.withAppointments()).pull()

        val today = LocalDate.now()
        val monday = today.with(DayOfWeek.MONDAY)
        // why: el sync deja de limitarse a la semana de hoy; cubre anterior/actual/siguiente y, si
        // hoy es domingo, tambien la semana de manana — #48/#111
        val expected = listOf(monday.minusDays(7), monday, monday.plusDays(7)) +
            if (today.dayOfWeek == DayOfWeek.SUNDAY) listOf(monday.plusDays(14)) else emptyList()
        assertEquals(List(expected.size) { "week" }, api.appointmentQueryViews)
        assertEquals(expected.map { it.toString() }, api.appointmentQueryDates)
        assertTrue(api.appointmentUpdatedSince.all { it == null })
    }

    @Test
    fun `el pull de citas siempre incluye hoy y manana aunque la agenda mire otro mes`() = runBlocking {
        val window = SyncWindow()
        val today = LocalDate.now()
        val target = today.plusMonths(2)
        window.setVisibleDate(target)

        engine(FakeAuth.withAppointments(), window = window).pull()

        val todayMonday = today.with(DayOfWeek.MONDAY).toString()
        val tomorrowMonday = today.plusDays(1).with(DayOfWeek.MONDAY).toString()
        val visibleMonday = target.with(DayOfWeek.MONDAY).toString()
        assertTrue(api.appointmentQueryDates.contains(todayMonday))
        assertTrue(api.appointmentQueryDates.contains(tomorrowMonday))
        assertTrue(api.appointmentQueryDates.contains(visibleMonday))
    }

    @Test
    fun `el pull de citas sigue la fecha visible que informa la agenda`() = runBlocking {
        val window = SyncWindow()
        val target = LocalDate.of(2027, 3, 10)
        window.setVisibleDate(target)

        SyncEngine(
            api = api,
            catalogDao = FakeCatalogDao(),
            clientDao = clients,
            animalDao = animals,
            appointmentDao = appointments,
            pendingOpDao = pending,
            stateStore = MemorySyncState(),
            auth = FakeAuth.withAppointments(),
            clinicalCatalogDao = com.medvet.android.testing.FakeClinicalCatalogDao(),
            consultationDao = com.medvet.android.testing.FakeConsultationDao(),
            vaccineDao = com.medvet.android.testing.FakeVaccineDao(),
            examDao = com.medvet.android.testing.FakeExamDao(),
            attachmentStore = com.medvet.android.testing.FakeAttachmentStore(),
            window = window,
        ).pull()

        val monday = target.with(DayOfWeek.MONDAY)
        assertTrue(api.appointmentQueryDates.contains(monday.toString()))
        assertTrue(api.appointmentQueryDates.contains(monday.plusDays(7).toString()))
    }

    @Test
    fun `pull de animales envia updated since cuando hay marca`() = runBlocking {
        val state = MemorySyncState()
        state.setLastAnimalsSync("2026-12-01T00:00:00Z")

        engine(state = state).pull()

        assertEquals(listOf<String?>("2026-12-01T00:00:00Z"), api.animalUpdatedSince)
    }

    @Test
    fun `el 422 propaga el detail del servidor a la cola`() = runBlocking {
        clients.rows["local-1"] = clientRow("local-1")
        pending.rows += pendingOp(operation = SyncEngine.OP_CREATE, entityLocalId = "local-1")
        api.clientErrorCode = 422
        api.clientErrorBody = """{"detail":[{"loc":["body","name"],"msg":"El nombre es obligatorio"}]}"""

        engine().push()

        val op = pending.rows.single()
        assertEquals("name: El nombre es obligatorio", op.lastError)
        assertTrue(op.terminal)
        assertEquals(SyncStatus.FAILED_CONFLICT, clients.rows["local-1"]?.syncStatus)
    }

    @Test
    fun `una operacion terminal no se reenvia en el siguiente push`() = runBlocking {
        clients.rows["local-1"] = clientRow("local-1")
        pending.rows += pendingOp(operation = SyncEngine.OP_CREATE, entityLocalId = "local-1")
        api.clientErrorCode = 403

        engine().push()
        engine().push()

        // why: el rechazo se reintenta solo cuando el usuario lo pide — #48
        assertEquals(1, api.clientKeys.size)
        assertTrue(pending.rows.single().terminal)
        assertEquals(SyncStatus.FAILED_CONFLICT, clients.rows["local-1"]?.syncStatus)
    }

    @Test
    fun `un 401 no quema la operacion`() = runBlocking {
        clients.rows["local-1"] = clientRow("local-1")
        pending.rows += pendingOp(operation = SyncEngine.OP_CREATE, entityLocalId = "local-1")
        api.clientErrorCode = 401

        engine().push()

        val op = pending.rows.single()
        assertTrue(!op.terminal)
        assertEquals(SyncStatus.PENDING_CREATE, clients.rows["local-1"]?.syncStatus)
    }

    @Test
    fun `el pull trae las citas antes que los servicios clinicos`() = runBlocking {
        // why: la consulta necesita el appointmentLocalId ya resuelto — #48
        engine(
            FakeAuth(
                setOf(
                    "client.view_client",
                    "animal.view_animal",
                    "appointment.view_appointment",
                    "services.view_consultation",
                ),
            ),
        ).pull()

        val appointmentsAt = api.callOrder.indexOf("appointments")
        val clinicalAt = api.callOrder.indexOf("clinical")
        assertTrue(appointmentsAt >= 0)
        assertTrue(clinicalAt >= 0)
        assertTrue(appointmentsAt < clinicalAt)
    }

    @Test
    fun `el cursor guarda el instante mayor y no el string mayor`() = runBlocking {
        api.clientList = listOf(
            clientDto(1, "Uno").copy(updatedAt = "2026-12-09T10:00:00Z"),
            clientDto(2, "Dos").copy(updatedAt = "2026-12-09T10:00:00.500Z"),
        )

        val state = MemorySyncState()
        SyncEngine(
            api = api,
            catalogDao = FakeCatalogDao(),
            clientDao = clients,
            animalDao = animals,
            appointmentDao = appointments,
            pendingOpDao = pending,
            stateStore = state,
            auth = FakeAuth.permissive(),
            clinicalCatalogDao = com.medvet.android.testing.FakeClinicalCatalogDao(),
            consultationDao = com.medvet.android.testing.FakeConsultationDao(),
            vaccineDao = com.medvet.android.testing.FakeVaccineDao(),
            examDao = com.medvet.android.testing.FakeExamDao(),
            attachmentStore = com.medvet.android.testing.FakeAttachmentStore(),
            window = SyncWindow(),
        ).pull()

        // "…00.500Z" es posterior a "…00Z" aunque como texto sea menor
        assertEquals("2026-12-09T10:00:00.500Z", state.lastClientsSync())
    }

    private fun weekInstant(hour: Int): String =
        LocalDate.now().with(DayOfWeek.MONDAY)
            .atTime(LocalTime.of(hour, 0))
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toString()

    private fun appointmentRow(
        localId: String,
        serverId: Int? = null,
        status: String = AppointmentStatus.PENDING,
        syncStatus: SyncStatus = SyncStatus.PENDING_CREATE,
    ) = AppointmentEntity(
        localId = localId,
        serverId = serverId,
        animalLocalId = "animal-1",
        animalServerId = 3,
        consultationTypeName = "Consulta general",
        startAt = 1_800_000_000_000L,
        endAt = 1_800_000_400_000L,
        status = status,
        syncStatus = syncStatus,
    )

    private fun clientRow(localId: String) = ClientEntity(
        localId = localId,
        name = "Cliente local",
        syncStatus = SyncStatus.PENDING_CREATE,
    )

    private fun animalRow(localId: String, owner: String) = AnimalEntity(
        localId = localId,
        ownerLocalId = owner,
        specieId = 1,
        breedId = 1,
        name = "Firulais",
        syncStatus = SyncStatus.PENDING_CREATE,
    )

    private fun pendingOp(
        operation: String,
        entityLocalId: String,
        type: String = SyncEngine.ENTITY_CLIENT,
    ) = PendingSyncOpEntity(
        id = "op-$entityLocalId",
        entityType = type,
        entityLocalId = entityLocalId,
        operation = operation,
        idempotencyKey = "key-$entityLocalId",
        createdAt = 1L,
    )

    private fun clientDto(id: Int, name: String) = ClientDto(id = id, name = name)
}

private class MemorySyncState : SyncStateStore {
    private var clients: String? = null
    private var animals: String? = null
    private var clinical: String? = null

    suspend fun lastClientsSyncValue(): String? = clients

    override suspend fun lastClientsSync(): String? = clients

    override suspend fun setLastClientsSync(value: String) {
        clients = value
    }

    override suspend fun lastAnimalsSync(): String? = animals

    override suspend fun setLastAnimalsSync(value: String) {
        animals = value
    }

    override suspend fun lastClinicalSync(): String? = clinical

    override suspend fun setLastClinicalSync(value: String) {
        clinical = value
    }

    override suspend fun clear() {
        clients = null
        animals = null
        clinical = null
    }
}

private class FakePendingOpDao : PendingOpDao {
    val rows = mutableListOf<PendingSyncOpEntity>()

    override suspend fun insert(op: PendingSyncOpEntity) {
        rows.add(op)
    }

    override suspend fun all(): List<PendingSyncOpEntity> = rows.toList()

    override fun observeAll(): Flow<List<PendingSyncOpEntity>> = flowOf(rows.toList())

    override suspend fun forEntity(localId: String): List<PendingSyncOpEntity> =
        rows.filter { it.entityLocalId == localId }

    override suspend fun delete(id: String) {
        rows.removeAll { it.id == id }
    }

    override suspend fun deleteForEntity(localId: String) {
        rows.removeAll { it.entityLocalId == localId }
    }

    override suspend fun markAttempt(id: String, error: String?) {
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0) rows[index] = rows[index].copy(attempts = rows[index].attempts + 1, lastError = error)
    }

    override suspend fun clearTerminal(id: String) {
        val index = rows.indexOfFirst { it.id == id && it.terminal }
        if (index >= 0) {
            rows[index] = rows[index].copy(attempts = 0, lastError = null, terminal = false)
        }
    }

    override suspend fun markTerminal(id: String, error: String?) {
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0) {
            rows[index] = rows[index].copy(
                attempts = rows[index].attempts + 1,
                lastError = error,
                terminal = true,
            )
        }
    }

    override fun observePendingCount(): Flow<Int> = flowOf(rows.size)

    override fun observeFailedOps(entityType: String): Flow<List<PendingSyncOpEntity>> =
        flowOf(rows.filter { it.entityType == entityType })
}

private class FakeClientDao : ClientDao {
    val rows = mutableMapOf<String, ClientEntity>()
    val contacts = mutableMapOf<String, List<ClientContactEntity>>()

    override suspend fun get(localId: String): ClientWithContacts? = rows[localId]?.let {
        ClientWithContacts(it, contacts[localId].orEmpty())
    }

    override suspend fun findByServerId(serverId: Int): ClientEntity? =
        rows.values.firstOrNull { it.serverId == serverId }

    override suspend fun upsert(client: ClientEntity) {
        rows[client.localId] = client
    }

    override suspend fun clearContacts(localId: String) {
        contacts[localId] = emptyList()
    }

    override suspend fun upsertContacts(list: List<ClientContactEntity>) {
        list.groupBy { it.clientLocalId }.forEach { (clientId, items) ->
            contacts[clientId] = contacts[clientId].orEmpty() + items
        }
    }

    override suspend fun markSynced(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId, syncStatus = SyncStatus.SYNCED)
    }

    override suspend fun setServerId(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId)
    }

    override suspend fun markStatus(localId: String, status: SyncStatus) {
        rows[localId] = rows.getValue(localId).copy(syncStatus = status)
    }

    override suspend fun delete(localId: String) {
        rows.remove(localId)
    }

    override suspend fun animalCount(localId: String): Int = 0

    override suspend fun countSameName(name: String, localId: String): Int = 0

    override fun observe(query: String): Flow<List<ClientWithContacts>> = flowOf(emptyList())

    override fun observeOne(localId: String): Flow<ClientWithContacts?> = flowOf(null)

    override fun observeAllClients(): Flow<List<ClientEntity>> = flowOf(emptyList())
}

private class FakeAnimalDao : AnimalDao {
    val rows = mutableMapOf<String, AnimalEntity>()

    override suspend fun get(localId: String): AnimalEntity? = rows[localId]

    override suspend fun findByServerId(serverId: Int): AnimalEntity? =
        rows.values.firstOrNull { it.serverId == serverId }

    override suspend fun upsert(animal: AnimalEntity) {
        rows[animal.localId] = animal
    }

    override suspend fun markSynced(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId, syncStatus = SyncStatus.SYNCED)
    }

    override suspend fun setServerId(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId)
    }

    override suspend fun markStatus(localId: String, status: SyncStatus) {
        rows[localId] = rows.getValue(localId).copy(syncStatus = status)
    }

    override suspend fun delete(localId: String) {
        rows.remove(localId)
    }

    override suspend fun deleteByOwner(ownerLocalId: String) {
        rows.entries.removeAll { (_, row) -> row.ownerLocalId == ownerLocalId }
    }

    override suspend fun reassignOwner(localId: String, ownerLocalId: String) {
        rows[localId] = rows.getValue(localId).copy(ownerLocalId = ownerLocalId)
    }

    override fun observe(query: String): Flow<List<AnimalEntity>> = flowOf(emptyList())

    override fun observeByOwner(ownerLocalId: String): Flow<List<AnimalEntity>> = flowOf(emptyList())

    override fun observeOne(localId: String): Flow<AnimalEntity?> = flowOf(null)
}

private class FakeCatalogDao : CatalogDao {
    override suspend fun upsertSpecies(items: List<SpecieEntity>) = Unit

    override suspend fun upsertBreeds(items: List<BreedEntity>) = Unit

    override suspend fun upsertColors(items: List<ColorEntity>) = Unit

    override suspend fun specieName(id: Int): String? = null

    override suspend fun breedName(id: Int): String? = null

    override suspend fun colorName(id: Int): String? = null

    override fun observeSpecies(): Flow<List<SpecieEntity>> = flowOf(emptyList())

    override fun observeBreeds(specieId: Int): Flow<List<BreedEntity>> = flowOf(emptyList())

    override fun observeColors(specieId: Int): Flow<List<ColorEntity>> = flowOf(emptyList())
}

private class FakeApi : MedVetApi {
    var createdClientId = 1
    var clientErrorCode: Int? = null
    var clientErrorBody: String = "{}"
    val clientKeys = mutableListOf<String>()
    var clientList: List<ClientDto> = emptyList()
    var animalList: List<AnimalDto> = emptyList()
    var clientCalls = 0
    val animalWrites = mutableListOf<AnimalWriteDto>()
    val updatedClientIds = mutableListOf<Int>()
    var appointmentCreateErrorCode: Int? = null
    var appointmentCreateCalls = 0
    var appointmentUpdateErrorCode: Int? = null
    val appointmentUpdateIds = mutableListOf<Int>()
    val appointmentUpdateKeys = mutableListOf<String>()
    val appointmentTransitionIds = mutableListOf<Int>()
    val appointmentTransitionStatuses = mutableListOf<String>()
    var appointmentDeleteErrorCode: Int? = null
    var appointmentDeleteCalls = 0
    var appointmentDeleteBody: AppointmentDeleteResultDto? = null
    var appointmentList: List<AppointmentDto> = emptyList()
    val appointmentQueryDates = mutableListOf<String?>()
    val appointmentQueryViews = mutableListOf<String?>()
    val appointmentUpdatedSince = mutableListOf<String?>()
    val animalUpdatedSince = mutableListOf<String?>()
    val callOrder = mutableListOf<String>()

    override suspend fun createClient(
        idempotencyKey: String,
        body: ClientWriteDto,
    ): ClientDto {
        clientKeys += idempotencyKey
        clientErrorCode?.let { throw httpError(it) }
        return ClientDto(id = createdClientId, name = body.name)
    }

    override suspend fun clients(
        query: String?,
        updatedSince: String?,
        limit: Int,
        offset: Int,
    ): ClientPageDto {
        clientCalls += 1
        return ClientPageDto(clientList.drop(offset).take(limit), clientList.size, limit, offset)
    }

    override suspend fun createAnimal(
        idempotencyKey: String,
        body: AnimalWriteDto,
    ): AnimalDto {
        animalWrites += body
        return AnimalDto(
            id = 5,
            ownerId = body.ownerId,
            specieId = body.specieId,
            breedId = body.breedId,
            name = body.name,
        )
    }

    override suspend fun animals(
        query: String?,
        ownerId: Int?,
        updatedSince: String?,
        limit: Int,
        offset: Int,
    ): AnimalPageDto {
        animalUpdatedSince += updatedSince
        return AnimalPageDto(animalList.drop(offset).take(limit), animalList.size, limit, offset)
    }

    override suspend fun species(): List<SpecieDto> = emptyList()

    override suspend fun breeds(specieId: Int?): List<BreedDto> = emptyList()

    override suspend fun colors(specieId: Int?): List<ColorDto> = emptyList()

    private fun httpError(code: Int): HttpException {
        val request = Request.Builder().url("https://medvet.local/api/v1/clients").build()
        val raw = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("error")
            .build()
        return HttpException(
            retrofit2.Response.error<Any>(
                clientErrorBody.toResponseBody("application/json".toMediaType()),
                raw,
            ),
        )
    }

    override suspend fun updateClient(
        id: Int,
        idempotencyKey: String,
        body: ClientWriteDto,
    ): ClientDto {
        updatedClientIds += id
        clientErrorCode?.let { throw httpError(it) }
        return ClientDto(id = id, name = body.name)
    }

    override suspend fun deleteClient(id: Int) = TODO("no usado")

    override suspend fun clientDeleteCheck(id: Int): ClientDeleteCheckDto = TODO("no usado")

    override suspend fun updateAnimal(
        id: Int,
        idempotencyKey: String,
        body: AnimalWriteDto,
    ): AnimalDto = AnimalDto(
        id = id,
        ownerId = body.ownerId,
        specieId = body.specieId,
        breedId = body.breedId,
        name = body.name,
    )

    override suspend fun deleteAnimal(id: Int) = TODO("no usado")

    override suspend fun animalDeleteCheck(id: Int): AnimalDeleteCheckDto = TODO("no usado")

    override suspend fun login(body: LoginRequestDto): TokenResponseDto = TODO("no usado")

    override suspend fun signupStatus(): SignupStatusDto = TODO("no usado")

    override suspend fun signup(body: SignupRequestDto): TokenResponseDto = TODO("no usado")

    override suspend fun refresh(body: RefreshRequestDto): TokenResponseDto = TODO("no usado")

    override suspend fun logout(body: RefreshRequestDto) = TODO("no usado")

    override suspend fun changePassword(body: ChangePasswordRequestDto) = TODO("no usado")

    override suspend fun me(): MeDto = TODO("no usado")

    override suspend fun users(
        query: String?,
        includeInactive: Int?,
        limit: Int,
        offset: Int,
    ): UserPageDto = TODO("no usado")

    override suspend fun createUser(body: UserCreateDto): UserDto = TODO("no usado")

    override suspend fun updateUser(id: Int, body: UserUpdateDto): UserDto = TODO("no usado")

    override suspend fun deactivateUser(id: Int) = TODO("no usado")

    override suspend fun activateUser(id: Int): UserDto = TODO("no usado")

    override suspend fun resetUserPassword(id: Int, body: AdminPasswordDto) = TODO("no usado")

    override suspend fun clinicConfig(): ClinicConfigDto = TODO("no usado")

    override suspend fun updateSmtpConfig(
        body: com.medvet.android.data.remote.dto.SmtpConfigUpdateDto,
    ): ClinicConfigDto = TODO("no usado")

    override suspend fun testSmtp(
        body: com.medvet.android.data.remote.dto.SmtpTestDto,
    ): com.medvet.android.data.remote.dto.SmtpTestResultDto = TODO("no usado")

    override suspend fun sendEmail(
        idempotencyKey: String,
        toEmail: okhttp3.RequestBody,
        subject: okhttp3.RequestBody,
        body: okhttp3.RequestBody,
        kind: okhttp3.RequestBody,
        file: okhttp3.MultipartBody.Part?,
    ): com.medvet.android.data.remote.dto.EmailLogDto = TODO("no usado")

    override suspend fun emails(
        status: String?,
        kind: String?,
        limit: Int,
        offset: Int,
    ): com.medvet.android.data.remote.dto.EmailLogPageDto = TODO("no usado")

    override suspend fun updateClinicConfig(body: ClinicConfigUpdateDto): ClinicConfigDto =
        TODO("no usado")

    override suspend fun todos(): com.medvet.android.data.remote.dto.TodoListDto =
        TODO("no usado")

    override suspend fun appointments(
        date: String?,
        view: String,
        status: String?,
        professionalId: Int?,
        updatedSince: String?,
        limit: Int,
        offset: Int,
    ): AppointmentPageDto {
        callOrder += "appointments"
        appointmentQueryDates += date
        appointmentQueryViews += view
        appointmentUpdatedSince += updatedSince
        return AppointmentPageDto(appointmentList.drop(offset).take(limit), appointmentList.size, limit, offset)
    }

    override suspend fun pulse(date: String?): PulseDto = PulseDto("2026-12-09")

    override suspend fun dashboardSummary(date: String?): DashboardSummaryDto =
        DashboardSummaryDto("2026-12-09")

    override suspend fun createAppointment(
        idempotencyKey: String,
        body: AppointmentCreateDto,
    ): AppointmentDto {
        appointmentCreateCalls += 1
        appointmentCreateErrorCode?.let { throw httpError(it) }
        return AppointmentDto(
            id = 10,
            animalId = body.animalId,
            consultationTypeName = body.consultationTypeName,
            startAt = body.startAt,
            endAt = body.endAt,
            status = "pending",
        )
    }

    override suspend fun updateAppointment(
        id: Int,
        idempotencyKey: String,
        body: AppointmentUpdateDto,
    ): AppointmentDto {
        appointmentUpdateIds += id
        appointmentUpdateKeys += idempotencyKey
        appointmentUpdateErrorCode?.let { throw httpError(it) }
        return AppointmentDto(
            id = id,
            animalId = body.animalId,
            professionalId = body.professionalId,
            consultationTypeName = body.consultationTypeName,
            startAt = body.startAt,
            endAt = body.endAt,
            status = "pending",
            notes = body.notes,
        )
    }

    override suspend fun transitionAppointment(
        id: Int,
        body: AppointmentTransitionDto,
    ): AppointmentDto {
        appointmentTransitionIds += id
        appointmentTransitionStatuses += body.status
        return AppointmentDto(
            id = id,
            animalId = 3,
            consultationTypeName = "Consulta general",
            startAt = "2026-12-09T09:00:00Z",
            endAt = "2026-12-09T10:00:00Z",
            status = body.status,
        )
    }

    override suspend fun attendAppointment(
        id: Int,
        idempotencyKey: String,
        body: com.medvet.android.data.remote.dto.ConsultationWriteDto,
    ): com.medvet.android.data.remote.dto.AppointmentAttendDto =
        com.medvet.android.data.remote.dto.AppointmentAttendDto(
            appointment = AppointmentDto(
                id = id,
                animalId = 3,
                consultationTypeName = "Consulta general",
                startAt = "2026-12-09T09:00:00Z",
                endAt = "2026-12-09T10:00:00Z",
                status = "attended",
                consultationId = 900,
            ),
            consultation = com.medvet.android.data.remote.dto.ConsultationDto(
                id = 900,
                animalId = 3,
                date = body.date,
                consultationTypeId = body.consultationTypeId,
            ),
        )

    override suspend fun deleteAppointment(id: Int): retrofit2.Response<AppointmentDeleteResultDto> {
        appointmentDeleteCalls += 1
        appointmentDeleteErrorCode?.let { throw httpError(it) }
        return retrofit2.Response.success<AppointmentDeleteResultDto>(appointmentDeleteBody)
    }

    override suspend fun search(query: String): com.medvet.android.data.remote.dto.SearchResultDto =
        throw UnsupportedOperationException("no usado")

    override suspend fun consultationTypes(): List<com.medvet.android.data.remote.dto.ConsultationTypeDto> =
        emptyList()

    override suspend fun vaccineTypes(specieId: Int?): List<com.medvet.android.data.remote.dto.VaccineTypeDto> =
        emptyList()

    override suspend fun examCategories(): List<com.medvet.android.data.remote.dto.ExamCategoryDto> =
        emptyList()

    override suspend fun examNames(categoryId: Int?): List<com.medvet.android.data.remote.dto.ExamNameDto> =
        emptyList()

    override suspend fun createExamName(
        body: com.medvet.android.data.remote.dto.ExamNameWriteDto,
    ): com.medvet.android.data.remote.dto.ExamNameDto = throw UnsupportedOperationException("no usado")

    override suspend fun boosters(days: Int, overdue: Boolean): List<com.medvet.android.data.remote.dto.BoosterDto> =
        emptyList()

    override suspend fun pullClinical(
        body: com.medvet.android.data.remote.dto.SyncPullRequestDto,
    ): com.medvet.android.data.remote.dto.SyncPullResponseDto {
        callOrder += "clinical"
        return com.medvet.android.data.remote.dto.SyncPullResponseDto()
    }

    override suspend fun pushClinical(
        idempotencyKey: String,
        body: com.medvet.android.data.remote.dto.SyncPushRequestDto,
    ): com.medvet.android.data.remote.dto.SyncPushResponseDto =
        com.medvet.android.data.remote.dto.SyncPushResponseDto()

    override suspend fun uploadExamAttachment(
        id: Int,
        file: okhttp3.MultipartBody.Part,
    ): com.medvet.android.data.remote.dto.AttachmentDto =
        throw UnsupportedOperationException("no usado")

    override suspend fun downloadExamAttachment(id: Int): okhttp3.ResponseBody =
        throw UnsupportedOperationException("no usado")

    override suspend fun whatsappReminders(
        boosterDays: Int,
        unpaidDays: Int,
    ): com.medvet.android.data.remote.dto.WhatsAppRemindersDto =
        throw UnsupportedOperationException("no usado")

    override suspend fun unpaidServices(
        dateFrom: String?,
        dateTo: String?,
        clientId: Int?,
        limit: Int,
        offset: Int,
    ): List<com.medvet.android.data.remote.dto.UnpaidServiceDto> =
        throw UnsupportedOperationException("no usado")

    override suspend fun createPayment(
        idempotencyKey: String?,
        body: com.medvet.android.data.remote.dto.PaymentCreateDto,
    ): com.medvet.android.data.remote.dto.PaymentRegisterDto =
        throw UnsupportedOperationException("no usado")

    override suspend fun payment(id: Int): com.medvet.android.data.remote.dto.PaymentRegisterDto =
        throw UnsupportedOperationException("no usado")

    override suspend fun updatePayment(
        id: Int,
        idempotencyKey: String?,
        body: com.medvet.android.data.remote.dto.PaymentUpdateDto,
    ): com.medvet.android.data.remote.dto.PaymentRegisterDto =
        throw UnsupportedOperationException("no usado")

    override suspend fun paymentMethods(): List<com.medvet.android.data.remote.dto.PaymentMethodDto> =
        emptyList()

    override suspend fun createPaymentMethod(
        body: com.medvet.android.data.remote.dto.PaymentMethodWriteDto,
    ): com.medvet.android.data.remote.dto.PaymentMethodDto =
        throw UnsupportedOperationException("no usado")

    override suspend fun invoiceSeries(): List<com.medvet.android.data.remote.dto.InvoiceSerieDto> =
        emptyList()

    override suspend fun invoiceSerie(id: Int): com.medvet.android.data.remote.dto.InvoiceSerieDto =
        throw UnsupportedOperationException("no usado")

    override suspend fun createInvoiceSerie(
        body: com.medvet.android.data.remote.dto.InvoiceSerieWriteDto,
    ): com.medvet.android.data.remote.dto.InvoiceSerieDto =
        throw UnsupportedOperationException("no usado")

    override suspend fun updateInvoiceSerie(
        id: Int,
        body: com.medvet.android.data.remote.dto.InvoiceSeriePatchDto,
    ): com.medvet.android.data.remote.dto.InvoiceSerieDto =
        throw UnsupportedOperationException("no usado")

    override suspend fun deleteInvoiceSerie(id: Int) = throw UnsupportedOperationException("no usado")

    override suspend fun financeSummary(
        year: Int?,
        month: Int?,
    ): com.medvet.android.data.remote.dto.FinanceSummaryDto =
        throw UnsupportedOperationException("no usado")

    override suspend fun financeActivity(year: Int): com.medvet.android.data.remote.dto.FinanceActivityDto =
        throw UnsupportedOperationException("no usado")
}

class FakeAuth(permissions: Set<String>) : AuthGateway {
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

    companion object {
        fun permissive() = FakeAuth(setOf("client.view_client", "animal.view_animal"))

        fun withAppointments() = FakeAuth(
            setOf("client.view_client", "animal.view_animal", "appointment.view_appointment"),
        )
    }
}
