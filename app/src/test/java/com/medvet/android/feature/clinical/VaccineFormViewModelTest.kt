package com.medvet.android.feature.clinical

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.local.VaccineTypeEntity
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.data.repository.ClinicalCatalogRepository
import com.medvet.android.data.repository.ClinicalRepository
import com.medvet.android.testing.FakeAnimalDao
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeClinicalCatalogDao
import com.medvet.android.testing.FakeConsultationDao
import com.medvet.android.testing.FakeExamDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import com.medvet.android.testing.FakeTimelineDao
import com.medvet.android.testing.FakeVaccineDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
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
class VaccineFormViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val catalog = FakeClinicalCatalogDao()
    private val vaccines = FakeVaccineDao()
    private val animals = FakeAnimalDao()
    private val pending = FakePendingOpDao()
    private val scheduler = FakeSyncTrigger()
    private val api = FakeMedVetApi()

    private val clinical = ClinicalRepository(
        consultationDao = FakeConsultationDao(),
        vaccineDao = vaccines,
        examDao = FakeExamDao(),
        timelineDao = FakeTimelineDao(),
        catalogDao = catalog,
        pendingOpDao = pending,
        scheduler = scheduler,
        appointments = AppointmentRepository(FakeAppointmentDao(), pending, scheduler, api),
    )
    private val clinicalCatalog = ClinicalCatalogRepository(catalog, pending, scheduler)
    private val animalRepository = AnimalRepository(animals, pending, scheduler, api)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        animals.rows["animal-1"] = AnimalEntity(
            localId = "animal-1",
            ownerLocalId = "owner-1",
            specieId = 1,
            breedId = 1,
            name = "Michi",
            syncStatus = SyncStatus.SYNCED,
        )
        catalog.vaccineTypes[3] = VaccineTypeEntity(3, "Rabia", "80.00", 1, "1y")
        catalog.vaccineTypes[4] = VaccineTypeEntity(4, "Moquillo", "60.00", 2, "30d")
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        handle: SavedStateHandle = SavedStateHandle(mapOf("animalLocalId" to "animal-1")),
    ) = VaccineFormViewModel(
        repository = clinical,
        catalog = clinicalCatalog,
        animals = animalRepository,
        savedStateHandle = handle,
    )

    @Test
    fun `solo ofrece vacunas de la especie del animal`() = runTest(dispatcher) {
        val viewModel = viewModel()
        val job = launch { viewModel.types.collect { } }
        advanceUntilIdle()

        assertEquals(listOf("Rabia"), viewModel.types.value.map { it.name })
        job.cancel()
    }

    @Test
    fun `calcular refuerzo segun la frecuencia elegida`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update {
            it.copy(vaccineTypeId = 3, date = "2026-12-09", boosterFrequency = "30d", lot = "L-1")
        }

        viewModel.save { }
        advanceUntilIdle()

        val row = vaccines.rows.values.single()
        assertEquals("Rabia", row.vaccineTypeName)
        assertEquals("80.00", row.serviceCost)
        assertEquals("L-1", row.lot)
        assertEquals("2027-01-08", row.booster)
        assertEquals("30d", row.boosterFrequency)
        assertEquals(SyncStatus.PENDING_CREATE, row.syncStatus)
        assertEquals(1, pending.rows.size)
        assertEquals("vaccine", pending.rows.single().entityType)
    }

    @Test
    fun `frecuencia personalizada respeta el refuerzo cargado`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update {
            it.copy(
                vaccineTypeId = 3,
                date = "2026-12-09",
                boosterFrequency = "custom",
                booster = "2027-06-01",
            )
        }

        viewModel.save { }
        advanceUntilIdle()

        assertEquals("2027-06-01", vaccines.rows.values.single().booster)
    }

    @Test
    fun `sin tipo de vacuna no guarda`() = runTest(dispatcher) {
        val viewModel = viewModel()

        viewModel.save { }
        advanceUntilIdle()

        assertTrue(vaccines.rows.isEmpty())
        assertNotNull(viewModel.uiState.value.error)
    }

    @Test
    fun `el borrador de la vacuna se restaura al recrear el formulario`() {
        val handle = SavedStateHandle(
            mapOf(
                "animalLocalId" to "animal-1",
                "draft_vaccine_type" to 3,
                "draft_vaccine_date" to "2026-12-01",
                "draft_vaccine_lot" to "L-7",
                "draft_vaccine_frequency" to "30d",
                "draft_vaccine_booster" to "2027-01-01",
                "draft_vaccine_note" to "nota",
            ),
        )

        val viewModel = viewModel(handle)

        val state = viewModel.uiState.value
        assertEquals(3, state.vaccineTypeId)
        assertEquals("2026-12-01", state.date)
        assertEquals("L-7", state.lot)
        assertEquals("30d", state.boosterFrequency)
        assertEquals("2027-01-01", state.booster)
        assertEquals("nota", state.note)
    }

    @Test
    fun `guardar la vacuna limpia el borrador persistido`() = runTest(dispatcher) {
        val handle = SavedStateHandle(mapOf<String, Any>("animalLocalId" to "animal-1"))
        val viewModel = viewModel(handle)
        viewModel.update { it.copy(vaccineTypeId = 3, date = "2026-12-09", lot = "L-1") }
        assertTrue(handle.contains("draft_vaccine_date"))

        viewModel.save { }
        advanceUntilIdle()

        assertFalse(handle.contains("draft_vaccine_date"))
        assertFalse(handle.contains("draft_vaccine_lot"))
    }
}
