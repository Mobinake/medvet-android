package com.medvet.android.core.sync

import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.core.session.SignupData
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.ConsultationEntity
import com.medvet.android.data.local.ExamEntity
import com.medvet.android.data.local.ExamNameEntity
import com.medvet.android.data.local.ExamNameRefEntity
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.local.VaccineEntity
import com.medvet.android.data.remote.dto.ConsultationDto
import com.medvet.android.data.remote.dto.SyncPullResponseDto
import com.medvet.android.data.remote.dto.SyncPushResponseDto
import com.medvet.android.data.remote.dto.SyncPushResultDto
import com.medvet.android.data.remote.dto.VaccineDto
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
import com.medvet.android.testing.httpError
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncEngineClinicalTest {
    private val clients = FakeClientDao()
    private val animals = FakeAnimalDao()
    private val appointments = FakeAppointmentDao()
    private val pending = FakePendingOpDao()
    private val catalog = FakeClinicalCatalogDao()
    private val consultations = FakeConsultationDao()
    private val vaccines = FakeVaccineDao()
    private val exams = FakeExamDao()
    private val attachments = FakeAttachmentStore()
    private val api = FakeMedVetApi()
    private val state = FakeSyncStateStore()

    private fun engine(auth: AuthGateway = ClinicalAuth()) = SyncEngine(
        api = api,
        catalogDao = FakeCatalogDao(),
        clientDao = clients,
        animalDao = animals,
        appointmentDao = appointments,
        pendingOpDao = pending,
        stateStore = state,
        auth = auth,
        clinicalCatalogDao = catalog,
        consultationDao = consultations,
        vaccineDao = vaccines,
        examDao = exams,
        attachmentStore = attachments,
        window = SyncWindow(),
    )

    @Test
    fun `sube el animal antes que la consulta aunque la consulta se haya encolado primero`() = runBlocking {
        clients.rows["owner-1"] = client(1)
        animals.rows["animal-1"] = animal(serverId = null)
        pending.rows += op(SyncEngine.ENTITY_CONSULTATION, "consulta-1", createdAt = 1L)
        pending.rows += op(SyncEngine.ENTITY_ANIMAL, "animal-1", createdAt = 5L)
        consultations.rows["consulta-1"] = consultation("consulta-1")

        engine().push()

        assertEquals(1, api.createAnimalCalls)
        assertEquals(5, animals.rows["animal-1"]?.serverId)
        val pushed = api.pushOperations.single()
        assertEquals("consultation", pushed.entity)
        assertEquals(5, pushed.animalId)
        assertEquals(SyncStatus.SYNCED, consultations.rows["consulta-1"]?.syncStatus)
        assertNotNull(consultations.rows["consulta-1"]?.serverId)
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `una consulta sin animal sincronizado espera y no llama al servidor`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = null)
        pending.rows += op(SyncEngine.ENTITY_CONSULTATION, "consulta-1")
        consultations.rows["consulta-1"] = consultation("consulta-1")

        engine().push()

        assertTrue(api.pushOperations.isEmpty())
        assertEquals(1, pending.rows.size)
        assertEquals(1, pending.rows.first().attempts)
        assertEquals(SyncStatus.PENDING_CREATE, consultations.rows["consulta-1"]?.syncStatus)
    }

    @Test
    fun `409 del sync push deja la consulta en conflicto sin borrar el dato local`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = 5)
        pending.rows += op(SyncEngine.ENTITY_CONSULTATION, "consulta-1")
        consultations.rows["consulta-1"] = consultation("consulta-1")
        api.pushResponse = { request ->
            SyncPushResponseDto(
                request.operations.map {
                    SyncPushResultDto(
                        localId = it.localId,
                        status = "conflict",
                        detail = "updated_at del servidor: 2026-12-01T00:00:00Z",
                    )
                },
            )
        }

        engine().push()

        val row = consultations.rows.getValue("consulta-1")
        assertEquals(SyncStatus.FAILED_CONFLICT, row.syncStatus)
        assertNull(row.serverId)
        assertEquals(1, pending.rows.size)
        assertTrue(pending.rows.first().lastError.orEmpty().contains("updated_at"))
    }

    @Test
    fun `un 500 conserva la operacion y el reintento la sube`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = 5)
        pending.rows += op(SyncEngine.ENTITY_CONSULTATION, "consulta-1")
        consultations.rows["consulta-1"] = consultation("consulta-1")
        api.pushError = httpError(500)

        val first = runCatching { engine().push() }

        assertTrue(first.exceptionOrNull() is IOException)
        assertEquals(1, pending.rows.size)
        assertEquals(SyncStatus.PENDING_CREATE, consultations.rows["consulta-1"]?.syncStatus)

        api.pushError = null
        engine().push()

        assertEquals(SyncStatus.SYNCED, consultations.rows["consulta-1"]?.syncStatus)
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `la vacuna viaja con lote frecuencia y refuerzo`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = 5)
        pending.rows += op(SyncEngine.ENTITY_VACCINE, "vacuna-1")
        vaccines.rows["vacuna-1"] = vaccine("vacuna-1")

        engine().push()

        val payload = api.pushOperations.single().payload
        assertEquals("vaccine", api.pushOperations.single().entity)
        assertEquals(3, payload["vaccine_type_id"]?.jsonPrimitive?.content?.toInt())
        assertEquals("L-77", payload["lot"]?.jsonPrimitive?.content)
        assertEquals("30d", payload["booster_frequency"]?.jsonPrimitive?.content)
        assertEquals(SyncStatus.SYNCED, vaccines.rows["vacuna-1"]?.syncStatus)
    }

    @Test
    fun `el examen espera a que sus nombres de examen tengan id del servidor`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = 5)
        catalog.examNames["nombre-local"] = ExamNameEntity("nombre-local", null, "Hemograma", "50.00", 1)
        exams.rows["examen-1"] = exam("examen-1")
        exams.refs["examen-1"] = mutableListOf(ExamNameRefEntity("examen-1", "nombre-local", "50.00"))
        pending.rows += op(SyncEngine.ENTITY_EXAM, "examen-1")

        engine().push()

        assertTrue(api.pushOperations.isEmpty())
        assertEquals(1, pending.rows.size)
        assertTrue(pending.rows.first().lastError.orEmpty().contains("Nombres de examen"))
    }

    @Test
    fun `el examen sube despues de crear el nombre de examen y del catalogo`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = 5)
        catalog.examNames["nombre-local"] = ExamNameEntity("nombre-local", null, "Hemograma", "50.00", 1)
        exams.rows["examen-1"] = exam("examen-1")
        exams.refs["examen-1"] = mutableListOf(ExamNameRefEntity("examen-1", "nombre-local", "50.00"))
        pending.rows += op(SyncEngine.ENTITY_EXAM, "examen-1")
        pending.rows += op(SyncEngine.ENTITY_EXAM_NAME, "nombre-local")

        engine().push()

        assertEquals(1, api.createExamNameCalls)
        assertEquals(500, catalog.examNames["nombre-local"]?.serverId)
        val payload = api.pushOperations.single().payload
        assertEquals("[500]", payload["exam_name_ids"].toString())
        assertEquals(SyncStatus.SYNCED, exams.rows["examen-1"]?.syncStatus)
    }

    @Test
    fun `el adjunto sube solo cuando el examen ya tiene id del servidor`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = 5)
        exams.rows["examen-1"] = exam("examen-1").copy(
            serverId = 10,
            syncStatus = SyncStatus.SYNCED,
            attachmentLocalPath = "/privado/adjunto.jpg",
            attachmentName = "adjunto.jpg",
        )
        attachments.files["/privado/adjunto.jpg"] = byteArrayOf(1, 2, 3)
        pending.rows += op(SyncEngine.ENTITY_EXAM_ATTACHMENT, "examen-1")

        engine().push()

        assertEquals(listOf(10), api.uploadedExamIds)
        assertTrue(exams.rows.getValue("examen-1").attachmentUploaded)
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `un adjunto sin examen sincronizado queda pendiente`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = 5)
        exams.rows["examen-1"] = exam("examen-1").copy(attachmentLocalPath = "/privado/adjunto.jpg")
        attachments.files["/privado/adjunto.jpg"] = byteArrayOf(1)
        pending.rows += op(SyncEngine.ENTITY_EXAM_ATTACHMENT, "examen-1")

        engine().push()

        assertTrue(api.uploadedExamIds.isEmpty())
        assertEquals(1, pending.rows.size)
        assertTrue(pending.rows.first().lastError.orEmpty().contains("Examen pendiente"))
    }

    @Test
    fun `pull clinico usa el since guardado y actualiza la marca del servidor`() = runBlocking {
        animals.rows["server-1"] = animal(serverId = 1).copy(localId = "server-1", syncStatus = SyncStatus.SYNCED)
        state.clinical = "2026-12-01T00:00:00Z"
        api.pullResponse = SyncPullResponseDto(
            serverTime = "2026-12-10T09:00:00Z",
            consultations = listOf(
                ConsultationDto(
                    id = 30,
                    animalId = 1,
                    date = "2026-12-09",
                    consultationTypeId = 2,
                    consultationTypeName = "Control",
                ),
            ),
            vaccines = listOf(
                VaccineDto(
                    id = 31,
                    animalId = 1,
                    date = "2026-12-09",
                    vaccineTypeId = 3,
                    vaccineTypeName = "Rabia",
                    booster = "2027-12-09",
                ),
            ),
        )

        engine().pull()

        assertEquals(listOf<String?>("2026-12-01T00:00:00Z"), api.pullSince)
        assertEquals("server-1", consultations.rows["server-30"]?.animalLocalId)
        assertEquals(SyncStatus.SYNCED, vaccines.rows["server-31"]?.syncStatus)
        assertEquals("2026-12-10T09:00:00Z", state.clinical)
    }

    @Test
    fun `pull clinico no avanza el since si falta el animal local`() = runBlocking {
        state.clinical = "2026-12-01T00:00:00Z"
        api.pullResponse = SyncPullResponseDto(
            serverTime = "2026-12-10T09:00:00Z",
            consultations = listOf(
                ConsultationDto(
                    id = 40,
                    animalId = 99,
                    date = "2026-12-09",
                    consultationTypeId = 2,
                ),
            ),
        )

        engine().pull()

        assertNull(consultations.rows["server-40"])
        assertEquals("2026-12-01T00:00:00Z", state.clinical)
    }

    @Test
    fun `sin permisos clinicos el pull no llama al endpoint de servicios`() = runBlocking {
        engine(auth = ClinicalAuth(emptySet())).pull()

        assertEquals(0, api.pullCalls)
    }

    @Test
    fun `los permisos en singular del server viejo tambien habilitan el pull clinico`() = runBlocking {
        val legacy = ClinicalAuth(
            setOf("client.view_client", "animal.view_animal", "service.view_consultation"),
        )

        engine(auth = legacy).pull()

        assertEquals(1, api.pullCalls)
    }

    @Test
    fun `una consulta aplicada marca la cita como atendida`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = 5)
        appointments.rows["cita-1"] = com.medvet.android.data.local.AppointmentEntity(
            localId = "cita-1",
            serverId = 10,
            animalLocalId = "animal-1",
            animalServerId = 5,
            consultationTypeName = "Control",
            startAt = 1_800_000_000_000L,
            endAt = 1_800_000_400_000L,
            status = com.medvet.android.domain.model.AppointmentStatus.CONFIRMED,
            syncStatus = SyncStatus.SYNCED,
        )
        consultations.rows["consulta-1"] = consultation("consulta-1").copy(appointmentLocalId = "cita-1")
        pending.rows += op(SyncEngine.ENTITY_CONSULTATION, "consulta-1")

        engine().push()

        // why: el servidor enlaza y atiende en la misma transaccion; el reflejo local es inmediato — #48
        assertEquals(
            com.medvet.android.domain.model.AppointmentStatus.ATTENDED,
            appointments.rows["cita-1"]?.status,
        )
        assertEquals(SyncStatus.SYNCED, appointments.rows["cita-1"]?.syncStatus)
    }

    @Test
    fun `la vacuna viaja con el id de la consulta en la que se aplico`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = 5)
        vaccines.rows["vacuna-1"] = vaccine("vacuna-1").copy(vaccineInConsultationId = 77)
        pending.rows += op(SyncEngine.ENTITY_VACCINE, "vacuna-1")

        engine().push()

        val payload = api.pushOperations.single().payload
        assertEquals(77, payload["vaccine_in_consultation_id"]?.jsonPrimitive?.content?.toInt())
    }

    @Test
    fun `el examen viaja con el id de la consulta en la que se pidio`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = 5)
        catalog.examNames["nombre-local"] = ExamNameEntity("nombre-local", 500, "Hemograma", "50.00", 1)
        exams.rows["examen-1"] = exam("examen-1").copy(examInConsultationId = 88)
        exams.refs["examen-1"] = mutableListOf(ExamNameRefEntity("examen-1", "nombre-local", "50.00"))
        pending.rows += op(SyncEngine.ENTITY_EXAM, "examen-1")

        engine().push()

        val payload = api.pushOperations.single().payload
        assertEquals(88, payload["exam_in_consultation_id"]?.jsonPrimitive?.content?.toInt())
    }

    @Test
    fun `un adjunto rechazado con 413 queda en conflicto con el detail y no se reintenta`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = 5)
        exams.rows["examen-1"] = exam("examen-1").copy(
            serverId = 10,
            syncStatus = SyncStatus.SYNCED,
            attachmentLocalPath = "/privado/adjunto.pdf",
            attachmentName = "adjunto.pdf",
        )
        attachments.files["/privado/adjunto.pdf"] = byteArrayOf(1, 2, 3)
        pending.rows += op(SyncEngine.ENTITY_EXAM_ATTACHMENT, "examen-1")
        api.uploadError = httpError(413, """{"detail":"El adjunto supera los 5 MB"}""")

        engine().push()
        engine().push()

        val op = pending.rows.single()
        assertEquals("El adjunto supera los 5 MB", op.lastError)
        assertTrue(op.terminal)
        assertEquals(SyncStatus.FAILED_CONFLICT, exams.rows["examen-1"]?.syncStatus)
        assertEquals(1, api.uploadedExamIds.size)
    }

    @Test
    fun `un nombre de examen rechazado deja el examen en conflicto sin reintentar en vano`() = runBlocking {
        animals.rows["animal-1"] = animal(serverId = 5)
        catalog.examNames["nombre-local"] = ExamNameEntity("nombre-local", null, "Hemograma", "50.00", 1)
        exams.rows["examen-1"] = exam("examen-1")
        exams.refs["examen-1"] = mutableListOf(ExamNameRefEntity("examen-1", "nombre-local", "50.00"))
        pending.rows += op(SyncEngine.ENTITY_EXAM_NAME, "nombre-local")
        pending.rows += op(SyncEngine.ENTITY_EXAM, "examen-1")
        api.createExamNameError = httpError(422, """{"detail":"El nombre de examen ya existe."}""")

        engine().push()
        engine().push()

        val examOp = pending.rows.single { it.entityType == SyncEngine.ENTITY_EXAM }
        assertTrue(examOp.terminal)
        assertEquals("El nombre de examen ya existe.", examOp.lastError)
        assertEquals(SyncStatus.FAILED_CONFLICT, exams.rows["examen-1"]?.syncStatus)
        assertTrue(api.pushOperations.isEmpty())
        assertEquals(1, api.createExamNameCalls)
    }

    @Test
    fun `un nombre de examen rechazado con 403 no se reintenta solo`() = runBlocking {
        catalog.examNames["nombre-local"] = ExamNameEntity("nombre-local", null, "Hemograma", "50.00", 1)
        pending.rows += op(SyncEngine.ENTITY_EXAM_NAME, "nombre-local")
        api.createExamNameError = httpError(403, """{"detail":"Permiso insuficiente"}""")

        engine().push()
        engine().push()

        val op = pending.rows.single()
        assertEquals("Permiso insuficiente", op.lastError)
        assertTrue(op.terminal)
        assertEquals(1, api.createExamNameCalls)
    }

    private fun op(
        type: String,
        localId: String,
        createdAt: Long = 1L,
    ) = PendingSyncOpEntity(
        id = "op-$localId",
        entityType = type,
        entityLocalId = localId,
        operation = SyncEngine.OP_CREATE,
        idempotencyKey = "key-$localId",
        createdAt = createdAt,
    )

    private fun client(serverId: Int) = ClientEntity(
        localId = "owner-1",
        serverId = serverId,
        name = "Dueño",
        syncStatus = SyncStatus.SYNCED,
    )

    private fun animal(serverId: Int?) = AnimalEntity(
        localId = "animal-1",
        serverId = serverId,
        ownerLocalId = "owner-1",
        specieId = 1,
        breedId = 1,
        name = "Firulais",
        syncStatus = if (serverId == null) SyncStatus.PENDING_CREATE else SyncStatus.SYNCED,
    )

    private fun consultation(localId: String) = ConsultationEntity(
        localId = localId,
        animalLocalId = "animal-1",
        animalServerId = null,
        date = "2026-12-09",
        consultationTypeId = 2,
        consultationTypeName = "Control",
        temperature = "38.50",
        bodyweight = "12.30",
        bodyCondition = "3",
        syncStatus = SyncStatus.PENDING_CREATE,
    )

    private fun vaccine(localId: String) = VaccineEntity(
        localId = localId,
        animalLocalId = "animal-1",
        date = "2026-12-09",
        vaccineTypeId = 3,
        vaccineTypeName = "Rabia",
        lot = "L-77",
        booster = "2027-01-08",
        boosterFrequency = "30d",
        syncStatus = SyncStatus.PENDING_CREATE,
    )

    private fun exam(localId: String) = ExamEntity(
        localId = localId,
        animalLocalId = "animal-1",
        date = "2026-12-09",
        examType = "collect",
        syncStatus = SyncStatus.PENDING_CREATE,
    )
}

private class ClinicalAuth(
    permissions: Set<String> = setOf(
        "client.view_client",
        "animal.view_animal",
        "services.view_consultation",
        "services.view_vaccine",
        "services.view_exam",
    ),
) : AuthGateway {
    private val _state: MutableStateFlow<SessionState> = MutableStateFlow(
        SessionState.LoggedIn(
            UserAccount(
                id = 1,
                username = "vet",
                email = null,
                fullName = "Vet",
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
