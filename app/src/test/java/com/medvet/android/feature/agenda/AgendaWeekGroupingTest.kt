package com.medvet.android.feature.agenda

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.sync.SyncWindow
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.data.repository.ClientRepository
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.testing.FakeAgendaPreferencesStorage
import com.medvet.android.testing.FakeAnimalDao
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeClientDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import java.time.Clock
import java.time.LocalDate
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgendaWeekGroupingTest {
    private val dispatcher = StandardTestDispatcher()
    private val appointmentDao = FakeAppointmentDao()
    private val animalDao = FakeAnimalDao()
    private val clientDao = FakeClientDao()
    private val pendingOps = FakePendingOpDao()
    private val scheduler = FakeSyncTrigger()
    private val api = FakeMedVetApi()
    private val preferences = FakeAgendaPreferencesStorage()
    private val appointments = AppointmentRepository(appointmentDao, pendingOps, scheduler, api)
    private val animals = AnimalRepository(animalDao, pendingOps, scheduler, api)
    private val clients = ClientRepository(clientDao, pendingOps, scheduler)
    private val monday = LocalDate.of(2026, 12, 7)
    private val fixedClock: Clock = Clock.fixed(
        LocalDate.of(2026, 12, 9).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant(),
        ZoneId.systemDefault(),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun at(date: LocalDate, hour: Long = 9L): Long =
        date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + hour * 3_600_000L

    private fun row(
        localId: String,
        date: LocalDate,
        hour: Long = 9L,
        animalLocalId: String = "animal-1",
    ) = AppointmentEntity(
        localId = localId,
        animalLocalId = animalLocalId,
        animalServerId = 3,
        consultationTypeName = "Consulta general",
        startAt = at(date, hour),
        endAt = at(date, hour + 1),
        status = AppointmentStatus.PENDING,
        syncStatus = SyncStatus.SYNCED,
    )

    private fun viewModel() = AgendaViewModel(
        repository = appointments,
        preferences = preferences,
        savedStateHandle = SavedStateHandle(),
        window = SyncWindow(),
        clock = fixedClock,
        animals = animals,
        clients = clients,
    )

    @Test
    fun `rango semanal cubre de lunes a domingo inclusive`() {
        val anchor = monday.plusDays(3)
        val (start, end) = agendaWeekRange(anchor)
        assertEquals(monday, start)
        assertEquals(monday.plusDays(6), end)

        val (startMillis, endMillis) = agendaRange(anchor, AgendaView.WEEK)
        assertEquals(at(monday, 0L), startMillis)
        assertEquals(at(monday.plusDays(7), 0L), endMillis)
    }

    @Test
    fun `agrupa citas por dia ordenadas por fecha y horario`() {
        val items = listOf(
            row("miercoles-tarde", monday.plusDays(2), hour = 15L),
            row("lunes-diez", monday, hour = 10L),
            row("lunes-nueve", monday, hour = 9L),
        )

        val groups = groupAgendaByDay(items)

        assertEquals(listOf(monday, monday.plusDays(2)), groups.map { it.date })
        assertEquals(
            listOf("lunes-nueve", "lunes-diez"),
            groups.first().items.map { it.localId },
        )
        assertEquals(listOf("miercoles-tarde"), groups.last().items.map { it.localId })
    }

    @Test
    fun `vista semana expone grupos por dia y nombres de animal y tutor`() = runTest(dispatcher) {
        appointmentDao.upsert(row("lunes", monday, hour = 9L))
        appointmentDao.upsert(row("martes", monday.plusDays(1), hour = 11L))
        clientDao.upsert(
            ClientEntity(
                localId = "cliente-1",
                serverId = 5,
                name = "Ana Vera",
                syncStatus = SyncStatus.SYNCED,
            ),
        )
        animalDao.upsert(
            AnimalEntity(
                localId = "animal-1",
                serverId = 3,
                ownerLocalId = "cliente-1",
                specieId = 1,
                breedId = 1,
                name = "Firulais",
                syncStatus = SyncStatus.SYNCED,
            ),
        )

        val viewModel = viewModel()
        viewModel.setView(AgendaView.WEEK)
        viewModel.setDate(monday)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(listOf(monday, monday.plusDays(1)), state.dayGroups.map { it.date })
        assertEquals(listOf("lunes"), state.dayGroups.first().items.map { it.localId })
        assertEquals("Firulais", state.animalNamesByLocalId["animal-1"])
        assertEquals("Ana Vera", state.ownerNamesByAnimalLocalId["animal-1"])
    }

    @Test
    fun `el boton hoy vuelve a la fecha actual del reloj`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.setDate(monday)
        advanceUntilIdle()

        viewModel.goToToday()
        advanceUntilIdle()

        assertEquals(LocalDate.of(2026, 12, 9), viewModel.uiState.value.date)
        assertTrue(viewModel.uiState.value.view == AgendaView.DAY)
    }
}
