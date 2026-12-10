package com.medvet.android.feature.agenda

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.testing.FakeAnimalDao
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppointmentFormViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val appointmentDao = FakeAppointmentDao()
    private val animalDao = FakeAnimalDao()
    private val pendingOps = FakePendingOpDao()
    private val scheduler = FakeSyncTrigger()
    private val api = FakeMedVetApi()
    private val repository = AppointmentRepository(appointmentDao, pendingOps, scheduler, api)
    private val animals = AnimalRepository(animalDao, pendingOps, scheduler, api)
    private val day = LocalDate.of(2026, 12, 9)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun at(hour: Int, minute: Int = 0): Long =
        day.atTime(LocalTime.of(hour, minute))
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle()) =
        AppointmentFormViewModel(repository, animals, handle)

    private fun handleWithLocalId(localId: String) = SavedStateHandle().apply {
        set(AppointmentDetailViewModel.KEY_LOCAL_ID, localId)
    }

    private fun storedAppointment(
        localId: String = "cita-1",
        status: String = AppointmentStatus.CONFIRMED,
        consultationId: Int? = 55,
    ) = AppointmentEntity(
        localId = localId,
        serverId = 10,
        animalLocalId = "animal-1",
        animalServerId = 3,
        professionalId = 7,
        consultationTypeName = "Vacunación",
        startAt = at(9),
        endAt = at(10, 30),
        status = status,
        notes = "Traer carnet",
        consultationId = consultationId,
        syncStatus = SyncStatus.SYNCED,
    )

    private fun animalRow(localId: String = "animal-1", serverId: Int? = 3) = AnimalEntity(
        localId = localId,
        serverId = serverId,
        ownerLocalId = "cliente-1",
        specieId = 1,
        breedId = 1,
        name = "Firulais",
        syncStatus = SyncStatus.SYNCED,
    )

    @Test
    fun `carga la cita por la clave localId del saved state con todos los campos`() =
        runTest(dispatcher) {
            appointmentDao.upsert(storedAppointment())

            val viewModel = viewModel(handleWithLocalId("cita-1"))
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals("cita-1", state.localId)
            assertEquals("animal-1", state.animalLocalId)
            assertEquals("Vacunación", state.consultationTypeName)
            assertEquals("2026-12-09", state.date)
            assertEquals("09:00", state.startTime)
            assertEquals("10:30", state.endTime)
            assertEquals("7", state.professionalId)
            assertEquals("Traer carnet", state.notes)
        }

    @Test
    fun `una cita nueva no hereda el localId de la ruta`() = runTest(dispatcher) {
        val handle = SavedStateHandle().apply { set("date", "2026-12-10") }

        val viewModel = viewModel(handle)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.localId)
        assertEquals("2026-12-10", state.date)
        assertEquals("", state.animalLocalId)
        assertEquals("Consulta general", state.consultationTypeName)
    }

    @Test
    fun `guardar una edicion conserva status y consultationId`() = runTest(dispatcher) {
        appointmentDao.upsert(storedAppointment())
        animalDao.upsert(animalRow())

        val viewModel = viewModel(handleWithLocalId("cita-1"))
        advanceUntilIdle()

        viewModel.update { state ->
            state.copy(
                notes = "Control post operatorio",
                startTime = "11:00",
                endTime = "12:00",
            )
        }
        viewModel.save {}
        advanceUntilIdle()

        val saved = appointmentDao.rows.getValue("cita-1")
        assertEquals(AppointmentStatus.CONFIRMED, saved.status)
        assertEquals(55, saved.consultationId)
        assertEquals("Control post operatorio", saved.notes)
        assertEquals(10, saved.serverId)
        assertEquals(SyncStatus.SYNCED, saved.syncStatus)
        assertEquals(1, api.appointmentUpdates.size)
        assertEquals("Control post operatorio", api.appointmentUpdates.single().second.notes)
        assertTrue(pendingOps.rows.isEmpty())
    }

    @Test
    fun `restaura el borrador del saved state al recrear la pantalla`() = runTest(dispatcher) {
        val handle = SavedStateHandle().apply {
            set(AppointmentDetailViewModel.KEY_LOCAL_ID, "cita-1")
            set("draft_appointment_local_id", "cita-1")
            set("draft_appointment_animal", "animal-1")
            set("draft_appointment_type", "Cirugía")
            set("draft_appointment_date", "2026-12-11")
            set("draft_appointment_start", "08:30")
            set("draft_appointment_end", "09:15")
            set("draft_appointment_professional", "4")
            set("draft_appointment_notes", "Ayuno de 12 horas")
        }

        val viewModel = viewModel(handle)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("cita-1", state.localId)
        assertEquals("animal-1", state.animalLocalId)
        assertEquals("Cirugía", state.consultationTypeName)
        assertEquals("2026-12-11", state.date)
        assertEquals("08:30", state.startTime)
        assertEquals("09:15", state.endTime)
        assertEquals("4", state.professionalId)
        assertEquals("Ayuno de 12 horas", state.notes)
        assertTrue(appointmentDao.rows.isEmpty())
    }

    @Test
    fun `un horario invalido no llega al repositorio`() = runTest(dispatcher) {
        appointmentDao.upsert(storedAppointment())
        animalDao.upsert(animalRow())

        val viewModel = viewModel(handleWithLocalId("cita-1"))
        advanceUntilIdle()

        viewModel.update { state -> state.copy(startTime = "12:00", endTime = "11:00") }
        viewModel.save {}
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.invalidTime)
        assertTrue(api.appointmentUpdates.isEmpty())
        assertTrue(api.appointmentCreates.isEmpty())
        assertEquals(AppointmentStatus.CONFIRMED, appointmentDao.rows.getValue("cita-1").status)
    }
}
