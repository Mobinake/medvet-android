package com.medvet.android.feature

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.data.repository.CatalogRepository
import com.medvet.android.data.repository.ClientRepository
import com.medvet.android.feature.agenda.AppointmentFormViewModel
import com.medvet.android.feature.animals.AnimalFormViewModel
import com.medvet.android.testing.FakeAnimalDao
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeCatalogDao
import com.medvet.android.testing.FakeClientDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FormErgonomicsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val pending = FakePendingOpDao()
    private val api = FakeMedVetApi()
    private val scheduler = FakeSyncTrigger()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `un preset de duracion calcula la hora fin y marca el formulario dirty`() = runTest(dispatcher) {
        val appointments = AppointmentRepository(FakeAppointmentDao(), pending, scheduler, api)
        val animals = AnimalRepository(FakeAnimalDao(), pending, scheduler, api)
        val viewModel = AppointmentFormViewModel(
            repository = appointments,
            animals = animals,
            savedStateHandle = SavedStateHandle(mapOf("date" to "2026-12-09")),
        )

        viewModel.update { it.copy(startTime = "09:00", endTime = "09:00") }
        viewModel.applyPreset(30)

        val state = viewModel.uiState.value
        assertEquals("09:30", state.endTime)
        assertTrue(state.dirty)
    }

    @Test
    fun `animal sin nombre reporta el error inline en el campo nombre`() = runTest(dispatcher) {
        val animalDao = FakeAnimalDao()
        val animals = AnimalRepository(animalDao, pending, scheduler, api)
        val clients = ClientRepository(FakeClientDao(), pending, scheduler)
        val viewModel = AnimalFormViewModel(
            repository = animals,
            catalog = CatalogRepository(FakeCatalogDao()),
            clients = clients,
            savedStateHandle = SavedStateHandle(),
        )
        viewModel.update {
            it.copy(ownerLocalId = "owner-1", specieId = 1, breedId = 2, name = "")
        }

        viewModel.save {}

        val state = viewModel.uiState.value
        assertEquals("name", state.errorField)
        assertNotNull(state.errorRes)
        assertFalse(state.saving)
        assertTrue(animalDao.rows.isEmpty())
    }
}
