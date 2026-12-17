package com.medvet.android.feature.agenda

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.R
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppointmentTransitionsTest {
    private val dispatcher = StandardTestDispatcher()
    private val dao = FakeAppointmentDao()
    private val pendingOps = FakePendingOpDao()
    private val scheduler = FakeSyncTrigger()
    private val api = FakeMedVetApi()
    private val repository = AppointmentRepository(dao, pendingOps, scheduler, api)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun row(
        localId: String = "cita-1",
        status: String = AppointmentStatus.IN_CONSULTATION,
    ) = AppointmentEntity(
        localId = localId,
        serverId = 10,
        animalLocalId = "animal-1",
        animalServerId = 3,
        consultationTypeName = "Consulta general",
        startAt = 1_800_000_000_000L,
        endAt = 1_800_000_400_000L,
        status = status,
        syncStatus = SyncStatus.SYNCED,
    )

    private fun viewModel(localId: String): AppointmentDetailViewModel {
        val handle = SavedStateHandle()
        handle[AppointmentDetailViewModel.KEY_LOCAL_ID] = localId
        return AppointmentDetailViewModel(repository, handle)
    }

    @Test
    fun `pendiente ofrece confirmar cancelar y no presentado`() {
        val actions = availableTransitions(AppointmentStatus.PENDING)
        assertEquals(
            listOf(
                AppointmentStatus.CONFIRMED,
                AppointmentStatus.CANCELLED,
                AppointmentStatus.NO_SHOW,
            ),
            actions.map { it.target },
        )
        assertEquals(R.string.appointment_confirm, actions.first().labelRes)
        assertEquals(R.string.appointment_action_no_show, actions.last().labelRes)
    }

    @Test
    fun `confirmada y en consulta exponen la transicion siguiente`() {
        val confirmed = availableTransitions(AppointmentStatus.CONFIRMED)
        assertEquals(AppointmentStatus.IN_CONSULTATION, confirmed.first().target)
        assertEquals(R.string.appointment_start_consultation, confirmed.first().labelRes)

        val inConsultation = availableTransitions(AppointmentStatus.IN_CONSULTATION)
        assertEquals(AppointmentStatus.ATTENDED, inConsultation.first().target)
        assertEquals(R.string.appointment_finish_attention, inConsultation.first().labelRes)
    }

    @Test
    fun `estados terminales no ofrecen transiciones`() {
        listOf(
            AppointmentStatus.ATTENDED,
            AppointmentStatus.CANCELLED,
            AppointmentStatus.NO_SHOW,
        ).forEach { status ->
            assertTrue(availableTransitions(status).isEmpty())
        }
    }

    @Test
    fun `finalizar atencion desde en consulta persiste attended`() = runTest(dispatcher) {
        dao.upsert(row(status = AppointmentStatus.IN_CONSULTATION))
        val viewModel = viewModel("cita-1")
        advanceUntilIdle()

        viewModel.transition(AppointmentStatus.ATTENDED)
        advanceUntilIdle()

        assertEquals(AppointmentStatus.ATTENDED, dao.rows.getValue("cita-1").status)
        assertEquals(AppointmentStatus.ATTENDED, api.appointmentTransitions.single().second.status)
    }
}
