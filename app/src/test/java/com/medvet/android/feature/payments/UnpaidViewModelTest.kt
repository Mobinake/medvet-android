package com.medvet.android.feature.payments

import com.medvet.android.R
import com.medvet.android.data.local.UnpaidServiceEntity
import com.medvet.android.data.remote.dto.UnpaidServiceDto
import com.medvet.android.data.repository.PaymentDraft
import com.medvet.android.data.repository.PaymentRepository
import com.medvet.android.feature.shell.PaymentsRoute
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePaymentDao
import com.medvet.android.testing.savedStateHandleFor
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * why: el ViewModel deserializa la ruta con `toRoute()`, que decodifica los argumentos a través de
 * un `Bundle`; en JVM puro los stubs de `android.os` lanzan "not mocked" — #72
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class UnpaidViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMedVetApi()
    private val dao = FakePaymentDao()
    private lateinit var repository: PaymentRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = PaymentRepository(api, dao, Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `carga los impagos cacheados con el rango por defecto`() = runTest {
        api.unpaidRows = listOf(dto(10, clientId = 3), dto(11, clientId = 3))

        val viewModel = UnpaidViewModel(repository, savedStateHandleFor(PaymentsRoute()))
        advanceUntilIdle()

        assertEquals(2, viewModel.state.value.services.size)
        assertFalse(viewModel.state.value.loading)
        assertFalse(viewModel.state.value.canCharge)
        assertNull(api.unpaidQueries.single().third)
    }

    @Test
    fun `seleccionar dos servicios del mismo cliente suma el total`() = runTest {
        api.unpaidRows = listOf(dto(10, cost = "50000.00"), dto(11, cost = "25000.00"))
        val viewModel = UnpaidViewModel(repository, savedStateHandleFor(PaymentsRoute()))
        advanceUntilIdle()

        viewModel.toggle(10)
        viewModel.toggle(11)

        assertEquals(setOf(10, 11), viewModel.state.value.selected)
        assertEquals("75000.00", viewModel.state.value.selectedTotal)
        assertEquals(3, viewModel.state.value.selectedClientId ?: 0)
        assertTrue(viewModel.state.value.canCharge)
        assertNull(viewModel.state.value.selectionErrorRes)
    }

    @Test
    fun `no se puede mezclar clientes en la seleccion`() = runTest {
        api.unpaidRows = listOf(dto(10, clientId = 3), dto(20, clientId = 4))
        val viewModel = UnpaidViewModel(repository, savedStateHandleFor(PaymentsRoute()))
        advanceUntilIdle()

        viewModel.toggle(10)
        viewModel.toggle(20)

        assertEquals(setOf(10), viewModel.state.value.selected)
        assertEquals(R.string.payment_selection_other_client, viewModel.state.value.selectionErrorRes)
    }

    @Test
    fun `volver a tocar un servicio lo deselecciona y limpia el cliente`() = runTest {
        api.unpaidRows = listOf(dto(10))
        val viewModel = UnpaidViewModel(repository, savedStateHandleFor(PaymentsRoute()))
        advanceUntilIdle()

        viewModel.toggle(10)
        viewModel.toggle(10)

        assertTrue(viewModel.state.value.selected.isEmpty())
        assertNull(viewModel.state.value.selectedClientId)
        assertEquals("0.00", viewModel.state.value.selectedTotal)
    }

    @Test
    fun `un rango de fechas invalido no consulta la api`() = runTest {
        api.unpaidRows = listOf(dto(10))
        val viewModel = UnpaidViewModel(repository, savedStateHandleFor(PaymentsRoute()))
        advanceUntilIdle()
        api.unpaidQueries.clear()

        viewModel.onDateFromChange("2026-13-01")
        viewModel.applyFilter()
        advanceUntilIdle()

        assertEquals(R.string.payment_filter_invalid, viewModel.state.value.errorRes)
        assertTrue(api.unpaidQueries.isEmpty())
    }

    @Test
    fun `un rango valido vuelve a consultar con las fechas nuevas`() = runTest {
        api.unpaidRows = listOf(dto(10))
        val viewModel = UnpaidViewModel(repository, savedStateHandleFor(PaymentsRoute()))
        advanceUntilIdle()
        api.unpaidQueries.clear()

        viewModel.onDateFromChange("2026-11-01")
        viewModel.onDateToChange("2026-11-30")
        viewModel.applyFilter()
        advanceUntilIdle()

        assertEquals(Triple("2026-11-01", "2026-11-30", null), api.unpaidQueries.single())
        assertNull(viewModel.state.value.errorRes)
    }

    @Test
    fun `sin red conserva la lista cacheada y avisa que se muestran datos guardados`() = runTest {
        dao.insertUnpaid(listOf(entity(10)))
        api.unpaidError = IOException("sin red")

        val viewModel = UnpaidViewModel(repository, savedStateHandleFor(PaymentsRoute()))
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.services.size)
        assertEquals(R.string.payment_unpaid_offline_cached, viewModel.state.value.errorRes)
    }

    @Test
    fun `sin red y sin cache avisa que no hay servicios guardados`() = runTest {
        api.unpaidError = IOException("sin red")

        val viewModel = UnpaidViewModel(repository, savedStateHandleFor(PaymentsRoute()))
        advanceUntilIdle()

        assertTrue(viewModel.state.value.services.isEmpty())
        assertEquals(R.string.payment_unpaid_offline_empty, viewModel.state.value.errorRes)
    }

    @Test
    fun `el filtro por cliente de la ruta llega a la consulta`() = runTest {
        api.unpaidRows = listOf(dto(10, clientId = 3))
        val handle = savedStateHandleFor(PaymentsRoute(clientId = 3, clientName = "Ana Vera"))

        val viewModel = UnpaidViewModel(repository, handle)
        advanceUntilIdle()

        assertEquals(3, api.unpaidQueries.single().third)
        assertEquals("Ana Vera", viewModel.state.value.clientName)
    }

    @Test
    fun `un servicio con cuotas ya cobradas no se puede seleccionar`() = runTest {
        api.unpaidRows = listOf(dto(10), dto(11, paymentId = 7, installment = 2, paid = 1))
        val viewModel = UnpaidViewModel(repository, savedStateHandleFor(PaymentsRoute()))
        advanceUntilIdle()

        viewModel.toggle(11)

        assertTrue(viewModel.state.value.selected.isEmpty())
        assertFalse(viewModel.state.value.canCharge)
    }

    @Test
    fun `una fecha intermedia invalida no consulta Room ni borra la seleccion`() = runTest {
        api.unpaidRows = listOf(dto(10), dto(11))
        val viewModel = UnpaidViewModel(repository, savedStateHandleFor(PaymentsRoute()))
        advanceUntilIdle()
        viewModel.toggle(10)
        val queriesBefore = api.unpaidQueries.size

        viewModel.onDateFromChange("2026-1")
        advanceUntilIdle()

        assertEquals(setOf(10), viewModel.state.value.selected)
        assertEquals(queriesBefore, api.unpaidQueries.size)
    }

    @Test
    fun `una consulta vacia limpia la seleccion`() = runTest {
        api.unpaidRows = listOf(dto(10), dto(11))
        val viewModel = UnpaidViewModel(repository, savedStateHandleFor(PaymentsRoute()))
        advanceUntilIdle()
        viewModel.toggle(10)

        api.unpaidRows = emptyList()
        viewModel.onDateFromChange("2026-11-01")
        viewModel.onDateToChange("2026-11-30")
        viewModel.applyFilter()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.services.isEmpty())
        assertTrue(viewModel.state.value.selected.isEmpty())
        assertNull(viewModel.state.value.selectedClientId)
        assertEquals("0.00", viewModel.state.value.selectedTotal)
        assertFalse(viewModel.state.value.canCharge)
    }

    @Test
    fun `cobrar el ultimo impago limpia la seleccion al volver a la pantalla`() = runTest {
        api.unpaidRows = listOf(dto(10))
        val viewModel = UnpaidViewModel(repository, savedStateHandleFor(PaymentsRoute()))
        advanceUntilIdle()
        viewModel.toggle(10)

        api.unpaidRows = emptyList()
        repository.createPayment(PaymentDraft(serviceIds = listOf(10))).getOrThrow()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.services.isEmpty())
        assertTrue(viewModel.state.value.selected.isEmpty())
        assertNull(viewModel.state.value.selectedClientId)
        assertEquals("0.00", viewModel.state.value.selectedTotal)
        assertFalse(viewModel.state.value.canCharge)
    }

    private fun dto(
        serviceId: Int,
        clientId: Int = 3,
        cost: String = "50000.00",
        paymentId: Int? = null,
        installment: Int? = null,
        paid: Int = 0,
    ) = UnpaidServiceDto(
        serviceId = serviceId,
        serviceType = "consultation",
        date = "2026-12-10",
        animalId = 5,
        animalName = "Firulais",
        clientId = clientId,
        clientName = if (clientId == 3) "Ana Vera" else "Otro Cliente",
        serviceCost = cost,
        paymentId = paymentId,
        installment = installment,
        paidInstallments = paid,
    )

    private fun entity(serviceId: Int) = UnpaidServiceEntity(
        serviceId = serviceId,
        serviceType = "consultation",
        date = "2026-12-10",
        animalId = 5,
        animalName = "Firulais",
        clientId = 3,
        clientName = "Ana Vera",
        serviceCost = "50000.00",
    )
}
