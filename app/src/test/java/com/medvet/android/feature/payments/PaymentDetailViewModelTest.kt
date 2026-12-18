package com.medvet.android.feature.payments

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.R
import com.medvet.android.data.remote.dto.PaymentMethodDto
import com.medvet.android.data.remote.dto.PaymentRegisterDto
import com.medvet.android.data.remote.dto.PaymentRowDto
import com.medvet.android.data.repository.ClinicConfigRepository
import com.medvet.android.data.repository.EmailRepository
import com.medvet.android.data.repository.PaymentRepository
import com.medvet.android.feature.shell.PaymentDetailRoute
import com.medvet.android.testing.FakeClientDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePaymentDao
import com.medvet.android.testing.httpError
import com.medvet.android.testing.savedStateHandleFor
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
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
class PaymentDetailViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMedVetApi()
    private val dao = FakePaymentDao()
    private val clients = FakeClientDao()
    private lateinit var repository: PaymentRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = PaymentRepository(api, dao, Dispatchers.Unconfined)
        api.paymentMethodsList = listOf(PaymentMethodDto(1, "Efectivo"))
        api.paymentResult = register(fullyPaid = false, payments = 1, installment = 3)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `carga el cobro con sus cuotas y servicios`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(100, state.payment?.id)
        assertEquals("95000.00", state.payment?.total)
        assertEquals(1, state.registeredInstallments)
        assertEquals(2, state.remaining)
        assertFalse(state.fullyPaid)
        assertEquals(1, state.services.size)
        assertEquals("Efectivo", dao.methods[1]?.name)
        assertEquals("nota original", state.note)
    }

    @Test
    fun `registrar una cuota usa el metodo elegido y la fecha de hoy`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.registerInstallment()
        advanceUntilIdle()

        val (id, body) = api.paymentUpdates.single()
        assertEquals(100, id)
        val row = body.payments?.single()
        assertEquals(1, row?.paymentMethodId)
        assertEquals(LocalDate.now().toString(), row?.date)
        assertNull(body.note)
        assertNull(viewModel.state.value.errorRes)
    }

    @Test
    fun `un cobro completo no permite registrar cuotas`() = runTest {
        api.paymentResult = register(fullyPaid = true, payments = 3, installment = 3)
        val viewModel = viewModel()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.fullyPaid)
        viewModel.registerInstallment()
        advanceUntilIdle()

        assertTrue(api.paymentUpdates.isEmpty())
    }

    @Test
    fun `editar la nota la guarda en el servidor`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.onNoteChange("  pagado en caja  ")
        viewModel.saveNote()
        advanceUntilIdle()

        assertEquals("pagado en caja", api.paymentUpdates.single().second.note)
        assertTrue(viewModel.state.value.noteSaved)
        assertFalse(viewModel.state.value.saving)
    }

    @Test
    fun `un 422 PAYMENT_INVALID al sumar cuotas muestra el mensaje del contrato`() = runTest {
        api.paymentUpdateError = httpError(
            422,
            """{"detail":"Las cuotas registradas no pueden superar las cuotas del cobro.","code":"PAYMENT_INVALID"}""",
        )
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.registerInstallment()
        advanceUntilIdle()

        assertEquals(R.string.payment_error_invalid, viewModel.state.value.errorRes)
        assertFalse(viewModel.state.value.saving)
    }

    private fun viewModel(
        handle: SavedStateHandle = savedStateHandleFor(PaymentDetailRoute(paymentId = 100)),
    ): PaymentDetailViewModel = PaymentDetailViewModel(
        repository = repository,
        savedStateHandle = handle,
        emails = EmailRepository(api),
        clients = clients,
        clinicConfig = ClinicConfigRepository(api),
    )

    @Test
    fun `restaura la nota y el metodo del borrador al recrear el viewmodel`() = runTest {
        api.paymentMethodsList = listOf(
            PaymentMethodDto(1, "Efectivo"),
            PaymentMethodDto(2, "Tarjeta"),
        )
        val handle = savedStateHandleFor(PaymentDetailRoute(paymentId = 100)).apply {
            set("draft_payment_detail_note", "borrador local")
            set("draft_payment_detail_method_id", 2)
        }

        val viewModel = viewModel(handle)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("borrador local", state.note)
        assertEquals(2, state.selectedMethodId ?: 0)
        assertEquals("nota original", state.payment?.note)
    }

    @Test
    fun `la nota y el metodo del detalle se persisten y guardar la nota limpia el borrador`() = runTest {
        api.paymentMethodsList = listOf(
            PaymentMethodDto(1, "Efectivo"),
            PaymentMethodDto(2, "Tarjeta"),
        )
        val handle = savedStateHandleFor(PaymentDetailRoute(paymentId = 100))
        val viewModel = viewModel(handle)
        advanceUntilIdle()

        viewModel.onNoteChange("borrador local")
        viewModel.selectMethod(2)

        assertEquals("borrador local", handle.get<String>("draft_payment_detail_note"))
        assertEquals(2, handle.get<Int>("draft_payment_detail_method_id"))

        viewModel.saveNote()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.noteSaved)
        assertFalse(handle.contains("draft_payment_detail_note"))
        assertEquals(2, handle.get<Int>("draft_payment_detail_method_id"))
    }

    @Test
    fun `mientras el refresh de red sigue en vuelo el detalle sigue cargando`() = runTest {
        val gate = CompletableDeferred<Unit>()
        api.paymentGate = gate

        val viewModel = viewModel()
        advanceUntilIdle()

        assertNull(viewModel.state.value.payment)
        assertTrue(
            "con la red en vuelo no debe mostrar 'no encontrado'",
            viewModel.state.value.loading,
        )

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(100, viewModel.state.value.payment?.id)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun `si el refresh falla sin cache el detalle sale de carga con el error`() = runTest {
        api.paymentError = IOException("sin red")

        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertNull(state.payment)
        assertFalse(state.loading)
        assertEquals(R.string.payment_error_offline, state.errorRes)
    }

    @Test
    fun `la nota sigue al servidor mientras no haya edicion del usuario`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        api.paymentResult = api.paymentResult.copy(note = "nota refrescada")
        repository.refreshPayment(100)
        advanceUntilIdle()

        assertEquals("nota refrescada", viewModel.state.value.note)
    }

    @Test
    fun `una nota editada no la pisa una emision posterior`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.onNoteChange("borrador local")
        api.paymentResult = api.paymentResult.copy(note = "nota del servidor")
        repository.refreshPayment(100)
        advanceUntilIdle()

        assertEquals("borrador local", viewModel.state.value.note)
    }

    @Test
    fun `una edicion durante el save no se pisa ni marca la nota como guardada`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        api.paymentResult = api.paymentResult.copy(note = "nota A")
        viewModel.onNoteChange("nota A")
        viewModel.saveNote()
        // el usuario sigue escribiendo mientras el save de A esta en vuelo
        viewModel.onNoteChange("nota B")
        advanceUntilIdle()

        // el servidor recibio el texto enviado, no el borrador nuevo
        assertEquals("nota A", api.paymentUpdates.single().second.note)
        assertEquals("nota B", viewModel.state.value.note)
        assertFalse("hubo edicion: no debe quedar como guardada", viewModel.state.value.noteSaved)
        assertFalse(viewModel.state.value.saving)

        // una emision posterior del pago tampoco puede pisar B
        api.paymentResult = api.paymentResult.copy(note = "nota del servidor")
        repository.refreshPayment(100)
        advanceUntilIdle()
        assertEquals("nota B", viewModel.state.value.note)
    }

    @Test
    fun `sin ediciones durante el save el borrador se limpia`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        api.paymentResult = api.paymentResult.copy(note = "guardada")
        viewModel.onNoteChange("guardada")
        viewModel.saveNote()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.noteSaved)

        // why: al no haber edicion pendiente, la nota vuelve a seguir al servidor — #14
        api.paymentResult = api.paymentResult.copy(note = "nota refrescada")
        repository.refreshPayment(100)
        advanceUntilIdle()
        assertEquals("nota refrescada", viewModel.state.value.note)
    }

    private fun register(
        fullyPaid: Boolean,
        payments: Int,
        installment: Int,
    ): PaymentRegisterDto {
        val rows = (1..payments).map { index ->
            PaymentRowDto(
                id = index,
                paymentMethodId = 1,
                paymentMethodName = "Efectivo",
                date = "2026-12-1$index",
            )
        }
        return FakeMedVetApi.defaultPaymentRegister().copy(
            installment = installment,
            total = "95000.00",
            installmentValue = "31666.67",
            installmentValues = listOf("31666.67", "31666.67", "31666.66"),
            fullyPaid = fullyPaid,
            note = "nota original",
            payments = rows,
            invoice = null,
            invoicePendingTimbrado = true,
        )
    }
}
