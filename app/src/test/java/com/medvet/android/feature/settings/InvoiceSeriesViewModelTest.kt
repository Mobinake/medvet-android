package com.medvet.android.feature.settings

import com.medvet.android.R
import com.medvet.android.data.repository.InvoiceSerieDraft
import com.medvet.android.data.repository.InvoiceSerieRepository
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.httpError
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

@OptIn(ExperimentalCoroutinesApi::class)
class InvoiceSeriesViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMedVetApi()
    private lateinit var repository: InvoiceSerieRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = InvoiceSerieRepository(api, Dispatchers.Unconfined)
        api.invoiceSeriesList = listOf(FakeMedVetApi.defaultInvoiceSerie())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `carga las series existentes`() = runTest {
        val viewModel = InvoiceSeriesViewModel(repository)
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.series.size)
        assertEquals("001", viewModel.state.value.series.single().serie)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun `crear una serie valida la manda al servidor`() = runTest {
        val viewModel = InvoiceSeriesViewModel(repository)
        advanceUntilIdle()

        viewModel.save(existingId = null, draft = draft())
        advanceUntilIdle()

        val body = api.createdInvoiceSerieBodies.single()
        assertEquals("12345678", body.timbrado)
        assertEquals("001", body.serie)
        assertEquals(1, body.startNumber)
        assertTrue(viewModel.state.value.saved)
        assertNull(viewModel.state.value.errorRes)
    }

    @Test
    fun `una serie sin timbrado no llega al servidor`() = runTest {
        val viewModel = InvoiceSeriesViewModel(repository)
        advanceUntilIdle()

        viewModel.save(existingId = null, draft = draft().copy(timbrado = "  "))
        advanceUntilIdle()

        assertEquals(R.string.invoicing_series_invalid, viewModel.state.value.errorRes)
        assertTrue(api.createdInvoiceSerieBodies.isEmpty())
    }

    @Test
    fun `una vigencia invertida se rechaza en cliente`() = runTest {
        val viewModel = InvoiceSeriesViewModel(repository)
        advanceUntilIdle()

        viewModel.save(
            existingId = null,
            draft = draft().copy(validFrom = "2026-12-31", validUntil = "2026-01-01"),
        )
        advanceUntilIdle()

        assertEquals(R.string.invoicing_series_invalid, viewModel.state.value.errorRes)
        assertTrue(api.createdInvoiceSerieBodies.isEmpty())
    }

    @Test
    fun `editar usa PATCH con el id de la serie`() = runTest {
        val viewModel = InvoiceSeriesViewModel(repository)
        advanceUntilIdle()

        viewModel.save(existingId = 7, draft = draft().copy(currentNumber = 25))
        advanceUntilIdle()

        val (id, body) = api.updatedInvoiceSeries.single()
        assertEquals(7, id)
        assertEquals(25, body.currentNumber ?: 0)
        assertTrue(api.createdInvoiceSerieBodies.isEmpty())
    }

    @Test
    fun `editar sin numero actual no manda el PATCH`() = runTest {
        val viewModel = InvoiceSeriesViewModel(repository)
        advanceUntilIdle()

        viewModel.save(existingId = 7, draft = draft().copy(currentNumber = null))
        advanceUntilIdle()

        assertEquals(R.string.invoicing_series_current_required, viewModel.state.value.errorRes)
        assertTrue(api.updatedInvoiceSeries.isEmpty())
        assertFalse(viewModel.state.value.saving)
    }

    @Test
    fun `eliminar una serie la borra en el servidor`() = runTest {
        val viewModel = InvoiceSeriesViewModel(repository)
        advanceUntilIdle()

        viewModel.delete(1)
        advanceUntilIdle()

        assertEquals(listOf(1), api.deletedInvoiceSeries)
    }

    @Test
    fun `una serie con facturas no se puede eliminar`() = runTest {
        api.deleteInvoiceSerieError = httpError(
            409,
            """{"detail":"La serie tiene facturas.","code":"INVOICING_SERIE_IN_USE"}""",
        )
        val viewModel = InvoiceSeriesViewModel(repository)
        advanceUntilIdle()

        viewModel.delete(1)
        advanceUntilIdle()

        assertEquals(R.string.invoicing_error_serie_in_use, viewModel.state.value.errorRes)
    }

    @Test
    fun `retroceder la numeracion muestra el error del contrato`() = runTest {
        api.updateInvoiceSerieError = httpError(
            422,
            """{"detail":"El numero no puede retroceder.","code":"INVOICING_NUMBER_REGRESSION"}""",
        )
        val viewModel = InvoiceSeriesViewModel(repository)
        advanceUntilIdle()

        viewModel.save(existingId = 1, draft = draft().copy(currentNumber = 5))
        advanceUntilIdle()

        assertEquals(R.string.invoicing_error_number_regression, viewModel.state.value.errorRes)
    }

    private fun draft() = InvoiceSerieDraft(
        timbrado = "12345678",
        serie = "001",
        name = "Serie principal",
        startNumber = 1,
        currentNumber = null,
        validFrom = "2026-01-01",
        validUntil = "2026-12-31",
        active = true,
    )
}
