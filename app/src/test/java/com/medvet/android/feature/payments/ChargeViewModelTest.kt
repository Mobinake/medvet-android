package com.medvet.android.feature.payments

import com.medvet.android.R
import com.medvet.android.data.remote.dto.PaymentMethodDto
import com.medvet.android.data.repository.PaymentRepository
import com.medvet.android.feature.shell.ChargeRoute
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePaymentDao
import com.medvet.android.testing.httpError
import com.medvet.android.testing.savedStateHandleFor
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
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
class ChargeViewModelTest {
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-18T12:00:00Z"), ZoneOffset.UTC)
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMedVetApi()
    private val dao = FakePaymentDao()
    private lateinit var repository: PaymentRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = PaymentRepository(api, dao, Dispatchers.Unconfined)
        api.paymentMethodsList = listOf(
            PaymentMethodDto(1, "Efectivo"),
            PaymentMethodDto(2, "Tarjeta"),
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `arranca con una cuota y el primer metodo de pago`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(10, 11), state.serviceIds)
        assertEquals("100000.00", state.total)
        assertEquals(3, state.clientId)
        assertEquals("Ana Vera", state.clientName)
        assertEquals(1, state.installment)
        assertEquals(listOf("100000.00"), state.installmentValues)
        assertEquals(2, state.methods.size)
        assertEquals(1, state.selectedMethodId ?: 0)
        assertNull(state.errorRes)
    }

    @Test
    fun `elegir tres cuotas muestra el desglose con el residuo al final`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.setInstallment(3)

        assertEquals(listOf("33333.33", "33333.33", "33333.34"), viewModel.state.value.installmentValues)
    }

    @Test
    fun `siete cuotas se ignoran`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.setInstallment(7)

        assertEquals(1, viewModel.state.value.installment)
    }

    @Test
    fun `las cuotas se calculan sobre el total final`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.onAdjustmentChange("-50000")
        viewModel.setInstallment(3)

        val state = viewModel.state.value
        assertEquals("50000.00", state.totalFinal)
        assertEquals(listOf("16666.67", "16666.67", "16666.66"), state.installmentValues)
    }

    @Test
    fun `cambiar el ajuste recalcula el desglose ya elegido`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.setInstallment(2)
        assertEquals(listOf("50000.00", "50000.00"), viewModel.state.value.installmentValues)

        viewModel.onAdjustmentChange("-10000")

        val state = viewModel.state.value
        assertEquals("90000.00", state.totalFinal)
        assertEquals(listOf("45000.00", "45000.00"), state.installmentValues)
    }

    @Test
    fun `un ajuste rechazado conserva el desglose del ultimo total valido`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.onAdjustmentChange("-10000")
        viewModel.setInstallment(2)

        viewModel.onAdjustmentChange("-100000.01")

        val state = viewModel.state.value
        assertEquals(R.string.payment_adjustment_exceeds, state.adjustmentErrorRes)
        assertEquals("90000.00", state.totalFinal)
        assertEquals(listOf("45000.00", "45000.00"), state.installmentValues)
    }

    @Test
    fun `un ajuste invalido mantiene el desglose en el total final vigente`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.onAdjustmentChange("-20000")

        viewModel.onAdjustmentChange("abc")
        viewModel.setInstallment(4)

        val state = viewModel.state.value
        assertEquals(R.string.payment_adjustment_invalid, state.adjustmentErrorRes)
        assertEquals("80000.00", state.totalFinal)
        assertEquals(listOf("20000.00", "20000.00", "20000.00", "20000.00"), state.installmentValues)
    }

    @Test
    fun `un descuento valido actualiza el total final`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.onAdjustmentChange("-50000")

        assertEquals("50000.00", viewModel.state.value.totalFinal)
        assertNull(viewModel.state.value.adjustmentErrorRes)
    }

    @Test
    fun `un descuento mayor al total se marca como error`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.onAdjustmentChange("-100000.01")

        assertEquals(R.string.payment_adjustment_exceeds, viewModel.state.value.adjustmentErrorRes)
    }

    @Test
    fun `un ajuste no numerico se marca como error`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.onAdjustmentChange("abc")

        assertEquals(R.string.payment_adjustment_invalid, viewModel.state.value.adjustmentErrorRes)
    }

    @Test
    fun `confirmar arma el cobro con la primera cuota y devuelve el comprobante`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.setInstallment(3)
        viewModel.onAdjustmentChange("-5000")
        viewModel.onNoteChange("control")
        viewModel.selectMethod(2)

        viewModel.confirm()
        advanceUntilIdle()

        val (key, body) = api.paymentCreates.single()
        assertTrue(key, !key.isNullOrBlank())
        assertEquals(listOf(10, 11), body.serviceIds)
        assertEquals(3, body.installment)
        assertEquals("-5000.00", body.discountOrIncrease)
        assertEquals("control", body.note)
        assertEquals(1, body.payments.size)
        assertEquals(2, body.payments.single().paymentMethodId)

        val receipt = viewModel.state.value.receipt
        assertEquals(100, receipt?.paymentId)
        assertEquals("001-0000001", receipt?.invoiceNumber)
        assertFalse(receipt?.pendingTimbrado ?: true)
        assertNull(viewModel.state.value.errorRes)
    }

    @Test
    fun `sin red el cobro se bloquea con mensaje propio y sin comprobante`() = runTest {
        api.paymentCreateError = IOException("sin red")
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.confirm()
        advanceUntilIdle()

        assertEquals(R.string.payment_error_offline, viewModel.state.value.errorRes)
        assertNull(viewModel.state.value.receipt)
        assertTrue(dao.payments.isEmpty())
        assertFalse(viewModel.state.value.submitting)
    }

    @Test
    fun `un servicio ya cobrado muestra el mensaje especifico`() = runTest {
        api.paymentCreateError = httpError(
            409,
            """{"detail":"Alguno de los servicios ya fue cobrado.","code":"PAYMENT_ALREADY_SETTLED"}""",
        )
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.confirm()
        advanceUntilIdle()

        assertEquals(R.string.payment_error_already_settled, viewModel.state.value.errorRes)
        assertNull(viewModel.state.value.receipt)
    }

    @Test
    fun `un cobro sin serie activa manda a configurar el timbrado`() = runTest {
        api.paymentCreateError = httpError(
            409,
            """{"detail":"No hay serie activa.","code":"INVOICING_NO_SERIE"}""",
        )
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.confirm()
        advanceUntilIdle()

        assertEquals(R.string.payment_error_no_serie, viewModel.state.value.errorRes)
    }

    @Test
    fun `el cobro sin timbrado real muestra el aviso de factura pendiente`() = runTest {
        api.createdPayment = FakeMedVetApi.defaultPaymentRegister().copy(
            invoice = null,
            invoicePendingTimbrado = true,
        )
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.confirm()
        advanceUntilIdle()

        val receipt = viewModel.state.value.receipt
        assertNull(receipt?.invoiceNumber)
        assertTrue(receipt?.pendingTimbrado ?: false)
    }

    @Test
    fun `sin metodo de pago no se puede confirmar`() = runTest {
        api.paymentMethodsList = emptyList()
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.confirm()
        advanceUntilIdle()

        assertEquals(R.string.payment_error_payment_method_required, viewModel.state.value.errorRes)
        assertTrue(api.paymentCreates.isEmpty())
    }

    @Test
    fun `sin servicios la pantalla arranca bloqueada`() = runTest {
        val viewModel = viewModel(serviceIds = "", total = "0.00")

        advanceUntilIdle()
        viewModel.confirm()
        advanceUntilIdle()

        assertEquals(R.string.payment_error_no_services, viewModel.state.value.errorRes)
        assertTrue(api.paymentCreates.isEmpty())
    }

    @Test
    fun `crear un metodo de pago lo deja seleccionado`() = runTest {
        api.createdPaymentMethod = PaymentMethodDto(9, "Cheque")
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.createMethod("Cheque")
        advanceUntilIdle()

        assertEquals(listOf("Cheque"), api.createdPaymentMethodNames)
        assertEquals(9, viewModel.state.value.selectedMethodId ?: 0)
    }

    @Test
    fun `restaura el borrador del cobro al recrear el viewmodel`() = runTest {
        val handle = savedStateHandleFor(ChargeRoute(
            serviceIds = "10,11",
            total = "100000.00",
            clientId = 3,
            clientName = "Ana Vera",
        )).apply {
            set("draft_charge_installment", 3)
            set("draft_charge_adjustment", "-5000")
            set("draft_charge_note", "control")
            set("draft_charge_method_id", 2)
        }

        val viewModel = ChargeViewModel(repository, handle, clock)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(3, state.installment)
        assertEquals("-5000", state.adjustment)
        assertEquals("control", state.note)
        assertEquals(2, state.selectedMethodId ?: 0)
        assertEquals("95000.00", state.totalFinal)
        assertEquals(listOf("31666.67", "31666.67", "31666.66"), state.installmentValues)
    }

    @Test
    fun `el borrador del cobro se persiste al editar y se limpia al confirmar`() = runTest {
        val handle = savedStateHandleFor(ChargeRoute(
            serviceIds = "10,11",
            total = "100000.00",
            clientId = 3,
            clientName = "Ana Vera",
        ))
        val viewModel = ChargeViewModel(repository, handle, clock)
        advanceUntilIdle()

        viewModel.setInstallment(3)
        viewModel.onAdjustmentChange("-5000")
        viewModel.onNoteChange("control")
        viewModel.selectMethod(2)

        assertEquals(3, handle.get<Int>("draft_charge_installment"))
        assertEquals("-5000", handle.get<String>("draft_charge_adjustment"))
        assertEquals("control", handle.get<String>("draft_charge_note"))
        assertEquals(2, handle.get<Int>("draft_charge_method_id"))

        viewModel.confirm()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.receipt != null)
        assertFalse(handle.contains("draft_charge_installment"))
        assertFalse(handle.contains("draft_charge_note"))
    }

    @Test
    fun `abono parcial envia monto libre y referencia con una sola cuota`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.setFreeAmountMode(true)
        viewModel.onFreeAmountChange("40000")
        viewModel.onReferenceChange(" TRF-123 ")

        viewModel.confirm()
        advanceUntilIdle()

        val (_, body) = api.paymentCreates.single()
        assertEquals(1, body.installment)
        val row = body.payments.single()
        assertEquals("40000.00", row.amount)
        assertEquals("TRF-123", row.reference)
        assertTrue(body.adjustments.isEmpty())
        assertTrue(viewModel.state.value.receipt != null)
    }

    @Test
    fun `un abono mayor al total o invalido se rechaza sin llamar a la api`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.setFreeAmountMode(true)

        viewModel.onFreeAmountChange("100000.01")
        assertEquals(R.string.payment_partial_exceeds, viewModel.state.value.freeAmountErrorRes)
        viewModel.confirm()
        advanceUntilIdle()
        assertEquals(R.string.payment_partial_exceeds, viewModel.state.value.errorRes)

        viewModel.onFreeAmountChange("abc")
        assertEquals(R.string.payment_partial_invalid, viewModel.state.value.freeAmountErrorRes)
        viewModel.confirm()
        advanceUntilIdle()
        assertEquals(R.string.payment_partial_invalid, viewModel.state.value.errorRes)
        assertTrue(api.paymentCreates.isEmpty())
    }

    @Test
    fun `multiples ajustes granulares suman al total final y se envian al server`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.addAdjustment()
        val first = viewModel.state.value.adjustments.single().key
        viewModel.onAdjustmentDescriptionChange(first, "Promo lanzamiento")
        viewModel.onAdjustmentAmountChange(first, "-15000")
        viewModel.addAdjustment()
        val second = viewModel.state.value.adjustments.last().key
        viewModel.onAdjustmentDescriptionChange(second, "Recargo tarjeta")
        viewModel.onAdjustmentAmountChange(second, "5000")

        assertEquals("90000.00", viewModel.state.value.totalFinal)
        assertNull(viewModel.state.value.adjustmentErrorRes)

        viewModel.setInstallment(2)
        viewModel.confirm()
        advanceUntilIdle()

        val (_, body) = api.paymentCreates.single()
        assertEquals(2, body.installment)
        assertEquals(
            listOf(
                "Promo lanzamiento" to "-15000.00",
                "Recargo tarjeta" to "5000.00",
            ),
            body.adjustments.map { it.description to it.amount },
        )
        assertNull(body.payments.single().amount)
    }

    @Test
    fun `un ajuste sin descripcion o con monto cero se rechaza`() = runTest {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.addAdjustment()
        val key = viewModel.state.value.adjustments.single().key

        viewModel.onAdjustmentAmountChange(key, "-1000")
        assertEquals(
            R.string.payment_adjustment_description_required,
            viewModel.state.value.adjustmentErrorRes,
        )

        viewModel.onAdjustmentDescriptionChange(key, "Descuento")
        viewModel.onAdjustmentAmountChange(key, "0")
        assertEquals(R.string.payment_adjustment_zero, viewModel.state.value.adjustmentErrorRes)

        viewModel.confirm()
        advanceUntilIdle()
        assertEquals(R.string.payment_adjustment_zero, viewModel.state.value.errorRes)
        assertTrue(api.paymentCreates.isEmpty())
    }

    @Test
    fun `el borrador guarda abono, referencia y ajustes al recrear el viewmodel`() = runTest {
        val handle = savedStateHandleFor(ChargeRoute(
            serviceIds = "10,11",
            total = "100000.00",
            clientId = 3,
            clientName = "Ana Vera",
        ))
        val viewModel = ChargeViewModel(repository, handle, clock)
        advanceUntilIdle()
        viewModel.setFreeAmountMode(true)
        viewModel.onFreeAmountChange("40000")
        viewModel.onReferenceChange("TRF-123")
        viewModel.addAdjustment()
        val key = viewModel.state.value.adjustments.single().key
        viewModel.onAdjustmentDescriptionChange(key, "Promo")
        viewModel.onAdjustmentAmountChange(key, "-5000")

        val restored = ChargeViewModel(repository, handle, clock)
        advanceUntilIdle()

        val state = restored.state.value
        assertTrue(state.useFreeAmount)
        assertEquals("40000", state.freeAmount)
        assertEquals("TRF-123", state.reference)
        assertEquals("Promo", state.adjustments.single().description)
        assertEquals("-5000", state.adjustments.single().amount)
        assertEquals("95000.00", state.totalFinal)
    }

    private fun viewModel(
        serviceIds: String = "10,11",
        total: String = "100000.00",
        clientId: Int = 3,
        clientName: String = "Ana Vera",
    ): ChargeViewModel = ChargeViewModel(
        repository,
        savedStateHandleFor(
            ChargeRoute(
                serviceIds = serviceIds,
                total = total,
                clientId = clientId,
                clientName = clientName,
            ),
        ),
        clock,
    )
}
