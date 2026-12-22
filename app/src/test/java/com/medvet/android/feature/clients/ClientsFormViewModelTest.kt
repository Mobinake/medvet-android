package com.medvet.android.feature.clients

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.testing.FakeSyncTrigger
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.ClientServiceRow
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.ClientRepository
import com.medvet.android.data.repository.ContactDraft
import com.medvet.android.testing.FakeAnimalDao
import com.medvet.android.testing.FakeClientDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeTimelineDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ClientsFormViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clients = FakeClientDao()
    private val pending = FakePendingOpDao()
    private val api = FakeMedVetApi()
    private val repository = ClientRepository(clients, pending, FakeSyncTrigger())

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun formViewModel() = ClientFormViewModel(repository, SavedStateHandle())

    private fun completeForm(state: ClientFormState) = state.copy(
        name = "Ana Pérez",
        cedula = "1234567",
        email = "ana@medvet.local",
        phone = "021123456",
        cellphone = "0981123456",
        zipcode = "1101",
        street = "Av. Brasil",
        streetComplement = "Casa 2",
        number = "45",
        district = "Centro",
        city = "Asunción",
        state = "Capital",
        country = "PY",
        note = "Cliente de prueba",
        contacts = listOf(ContactDraft("María", "021999", "0981999")),
    )

    @Test
    fun `guardar arma el draft con todos los campos de direccion`() = runTest(dispatcher) {
        val viewModel = formViewModel()
        viewModel.update { completeForm(it) }
        var savedId: String? = null

        viewModel.requestSave { savedId = it }
        advanceUntilIdle()

        assertNotNull(savedId)
        val stored = clients.rows.getValue(savedId!!)
        assertEquals("Ana Pérez", stored.name)
        assertEquals("1234567", stored.cedula)
        assertEquals("ana@medvet.local", stored.email)
        assertEquals("1101", stored.zipcode)
        assertEquals("Av. Brasil", stored.street)
        assertEquals("Casa 2", stored.streetComplement)
        assertEquals(45, stored.number)
        assertEquals("Centro", stored.district)
        assertEquals("Asunción", stored.city)
        assertEquals("Capital", stored.state)
        assertEquals("PY", stored.country)
        assertEquals("Cliente de prueba", stored.note)
        assertEquals(1, clients.contactRows.getValue(savedId!!).size)
        assertFalse(viewModel.uiState.value.saving)
    }

    @Test
    fun `duplicateWarning se activa cuando hay nombre duplicado y no guarda`() = runTest(dispatcher) {
        clients.sameNameCount = 1
        val viewModel = formViewModel()
        viewModel.update { it.copy(name = "Ana Pérez") }
        var savedCalls = 0

        viewModel.requestSave { savedCalls++ }
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.duplicateWarning)
        assertEquals(0, savedCalls)
        assertTrue(clients.rows.isEmpty())
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `borrar cliente sin id de servidor lo elimina localmente sin encolar delete`() = runTest(dispatcher) {
        val localId = "cliente-offline"
        clients.rows[localId] = ClientEntity(
            localId = localId,
            name = "Sin sincronizar",
            syncStatus = SyncStatus.PENDING_CREATE,
        )
        val handle = SavedStateHandle(mapOf("localId" to localId))
        val animalRepository = AnimalRepository(
            FakeAnimalDao(),
            FakePendingOpDao(),
            FakeSyncTrigger(),
            FakeMedVetApi(),
        )
        val timelines = FakeTimelineDao()
        val viewModel = ClientDetailViewModel(repository, animalRepository, timelines, handle)
        advanceUntilIdle()

        viewModel.requestDelete()
        advanceUntilIdle()

        assertEquals(0, viewModel.deleteState.value?.animalCount)
        var deleted = false
        viewModel.confirmDelete { deleted = true }
        advanceUntilIdle()

        assertTrue(deleted)
        assertNull(viewModel.deleteState.value)
        assertEquals(0, api.deleteClientCalls)
        // why: sin id del servidor no hay nada que borrar alla; la fila local no puede quedar
        // visible en PENDING_UPDATE — #48
        assertNull(clients.rows[localId])
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `detalle del cliente expone servicios reales de forma reactiva`() = runTest(dispatcher) {
        val localId = "cliente-1"
        val otherId = "cliente-2"
        clients.rows[localId] = ClientEntity(localId = localId, name = "Ana", syncStatus = SyncStatus.SYNCED)
        val animalRepository = AnimalRepository(
            FakeAnimalDao(),
            FakePendingOpDao(),
            FakeSyncTrigger(),
            FakeMedVetApi(),
        )
        val timelines = FakeTimelineDao()
        val viewModel = ClientDetailViewModel(
            repository,
            animalRepository,
            timelines,
            SavedStateHandle(mapOf("localId" to localId)),
        )
        viewModel.setCanViewClinical(true)
        val collector = launch { viewModel.uiState.collect {} }
        runCurrent()

        assertTrue(viewModel.uiState.value.services.isEmpty())

        val row = ClientServiceRow(
            kind = "vaccine",
            localId = "v-1",
            serverId = 10,
            animalLocalId = "a-1",
            animalName = "Luna",
            date = "2026-12-20",
            title = "Rabia",
            lot = "L-42",
            boosterDate = "2027-12-20",
            serviceCost = "120.00",
            paid = false,
        )
        val otherRow = row.copy(localId = "v-2", animalLocalId = "a-2", animalName = "Max")
        timelines.clientServices.value = mapOf(localId to listOf(row), otherId to listOf(otherRow))
        advanceUntilIdle()

        assertEquals(listOf(row), viewModel.uiState.value.services)
        assertEquals(listOf(row), timelines.observeClientServices(localId).first())
        collector.cancel()
    }

    @Test
    fun `detalle del cliente sin permiso clinico no consulta ni expone servicios`() = runTest(dispatcher) {
        val localId = "cliente-1"
        clients.rows[localId] = ClientEntity(localId = localId, name = "Ana", syncStatus = SyncStatus.SYNCED)
        val animalRepository = AnimalRepository(
            FakeAnimalDao(),
            FakePendingOpDao(),
            FakeSyncTrigger(),
            FakeMedVetApi(),
        )
        val timelines = FakeTimelineDao()
        val row = ClientServiceRow(
            kind = "consultation",
            localId = "c-1",
            serverId = 10,
            animalLocalId = "a-1",
            animalName = "Luna",
            date = "2026-12-20",
            title = "Control anual",
            serviceCost = "120.00",
            paid = false,
        )
        timelines.clientServices.value = mapOf(localId to listOf(row))
        val viewModel = ClientDetailViewModel(
            repository,
            animalRepository,
            timelines,
            SavedStateHandle(mapOf("localId" to localId)),
        )
        val collector = launch { viewModel.uiState.collect {} }
        runCurrent()

        assertEquals(0, timelines.observeClientServicesCalls)
        assertTrue(viewModel.uiState.value.services.isEmpty())

        viewModel.setCanViewClinical(true)
        advanceUntilIdle()
        assertEquals(1, timelines.observeClientServicesCalls)
        assertEquals(listOf(row), viewModel.uiState.value.services)

        viewModel.setCanViewClinical(false)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.services.isEmpty())
        collector.cancel()
    }
}
