package com.medvet.android.feature.animals

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.testing.FakeSyncTrigger
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.CatalogRepository
import com.medvet.android.data.repository.ClientRepository
import com.medvet.android.testing.FakeAnimalDao
import com.medvet.android.testing.FakeCatalogDao
import com.medvet.android.testing.FakeClientDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AnimalFormViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val animals = FakeAnimalDao()
    private val pending = FakePendingOpDao()
    private val api = FakeMedVetApi()
    private val repository = AnimalRepository(animals, pending, FakeSyncTrigger(), api)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle()) = AnimalFormViewModel(
        repository = repository,
        catalog = CatalogRepository(FakeCatalogDao()),
        clients = ClientRepository(FakeClientDao(), FakePendingOpDao(), FakeSyncTrigger()),
        savedStateHandle = handle,
    )

    @Test
    fun `guardar arma el draft con todos los campos incluido spayNeuterDate`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update {
            it.copy(
                ownerLocalId = "dueño-1",
                specieId = 1,
                breedId = 2,
                colorId = 3,
                name = "Michi",
                sex = "F",
                fur = "largo",
                birthdate = "2020-01-02",
                spayNeuter = true,
                spayNeuterDate = "2023-03-04",
                microchip = "ABC123",
                isDeceased = true,
                note = "Muy manso",
            )
        }
        var saved = false

        viewModel.save { saved = true }
        advanceUntilIdle()

        assertTrue(saved)
        assertEquals(1, animals.rows.size)
        val stored = animals.rows.values.single()
        assertEquals("dueño-1", stored.ownerLocalId)
        assertEquals(1, stored.specieId)
        assertEquals(2, stored.breedId)
        assertEquals(3, stored.colorId)
        assertEquals("Michi", stored.name)
        assertEquals("F", stored.sex)
        assertEquals("largo", stored.fur)
        assertEquals("2020-01-02", stored.birthdate)
        assertTrue(stored.spayNeuter)
        assertEquals("2023-03-04", stored.spayNeuterDate)
        assertEquals("ABC123", stored.microchip)
        assertTrue(stored.isDeceased)
        assertEquals("Muy manso", stored.note)
    }

    @Test
    fun `borrar animal sin id de servidor no llama a la api y deja feedback`() = runTest(dispatcher) {
        animals.rows["animal-1"] = AnimalEntity(
            localId = "animal-1",
            ownerLocalId = "dueño-1",
            specieId = 1,
            breedId = 2,
            name = "Pendiente",
            syncStatus = SyncStatus.PENDING_CREATE,
        )
        val viewModel = viewModel(SavedStateHandle(mapOf("localId" to "animal-1")))
        advanceUntilIdle()
        assertEquals("Pendiente", viewModel.uiState.value.name)

        viewModel.requestDelete()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNotNull(state.deleteFeedback)
        assertTrue(state.deleteFeedback!!.contains("no se sincronizó"))
        assertNull(state.dependencyCount)
        assertEquals(0, api.deleteAnimalCalls)
        assertTrue(pending.rows.isEmpty())
    }
}
