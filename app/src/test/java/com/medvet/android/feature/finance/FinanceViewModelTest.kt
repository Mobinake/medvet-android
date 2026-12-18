package com.medvet.android.feature.finance

import com.medvet.android.R
import com.medvet.android.data.remote.dto.FinanceActivityDto
import com.medvet.android.data.remote.dto.FinanceMonthDto
import com.medvet.android.data.remote.dto.FinancePeriodDto
import com.medvet.android.data.remote.dto.FinanceSummaryDto
import com.medvet.android.data.remote.dto.TopDebtorDto
import com.medvet.android.data.repository.CsvExportRepository
import com.medvet.android.data.repository.FinanceRepository
import com.medvet.android.testing.FakeFinanceExportApi
import com.medvet.android.testing.FakeMedVetApi
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

/**
 * Estado del ViewModel de finanzas anuales con reloj fijo y fakes de red.
 * why: el año y el mes iniciales dependen de "hoy"; fijar el instante evita tests que cambian
 * de resultado según la fecha de la corrida — #145
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FinanceViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMedVetApi()
    private val exportApi = FakeFinanceExportApi()
    private val zone = ZoneId.of("UTC")
    private val clock = fixedClock("2026-03-15T12:00:00Z")
    private lateinit var root: File

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        root = Files.createTempDirectory("finance-exports").toFile()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        root.deleteRecursively()
    }

    private fun fixedClock(instant: String): Clock = Clock.fixed(Instant.parse(instant), zone)

    private fun viewModel(clock: Clock = this.clock) = FinanceViewModel(
        repository = FinanceRepository(api),
        exports = CsvExportRepository(exportApi, root, Dispatchers.Unconfined),
        clock = clock,
    )

    private fun debtor(
        clientId: Int = 7,
        name: String = "Ana Pérez",
        total: String = "120000.00",
        days: Int = 45,
        unpaid: Int = 2,
    ) = TopDebtorDto(
        clientId = clientId,
        clientName = name,
        totalDebt = total,
        oldestDate = "2026-01-30",
        daysOwed = days,
        unpaidCount = unpaid,
    )

    @Test
    fun `carga la actividad del año y el resumen del mes actual`() = runTest(dispatcher) {
        api.financeActivity = FinanceActivityDto(
            year = 2026,
            months = (1..12).map { month ->
                FinanceMonthDto(month = month, billed = "100.00", servicesCount = month)
            },
        )
        api.financeSummary = FinanceSummaryDto(
            period = FinancePeriodDto(2026, 3),
            billed = "150000.00",
            collected = "100000.00",
            pending = "50000.00",
            servicesCount = 4,
            topDebtors = listOf(debtor()),
        )

        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(2026, state.year)
        assertEquals(3, state.month)
        assertEquals(12, state.months.size)
        assertEquals("150000.00", state.summary?.billed)
        assertEquals("50000.00", state.summary?.pending)
        assertEquals(1, state.summary?.topDebtors?.size)
        assertEquals(7, state.summary?.topDebtors?.first()?.clientId)
        assertFalse(state.loading)
        assertNull(state.errorRes)
        assertEquals(listOf(2026), api.financeActivityYears)
        assertEquals(listOf(2026 to 3), api.financeSummaryQueries)
    }

    @Test
    fun `cambiar de año vuelve a consultar actividad y resumen`() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        api.financeSummaryQueries.clear()

        viewModel.nextYear()
        advanceUntilIdle()

        assertEquals(2027, viewModel.state.value.year)
        assertEquals(listOf(2026, 2027), api.financeActivityYears)
        assertEquals(listOf(2027 to 3), api.financeSummaryQueries)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun `no permite salir del rango de años del contrato`() = runTest(dispatcher) {
        val lower = viewModel(clock = fixedClock("2000-06-10T12:00:00Z"))
        advanceUntilIdle()
        assertFalse(lower.state.value.canPreviousYear)
        lower.previousYear()
        advanceUntilIdle()
        assertEquals(2000, lower.state.value.year)
        assertEquals(listOf(2000), api.financeActivityYears)

        val upper = viewModel(clock = fixedClock("2100-06-10T12:00:00Z"))
        advanceUntilIdle()
        assertFalse(upper.state.value.canNextYear)
        upper.nextYear()
        advanceUntilIdle()
        assertEquals(2100, upper.state.value.year)
        assertEquals(listOf(2000, 2100), api.financeActivityYears)
    }

    @Test
    fun `cambiar de mes solo vuelve a pedir el resumen`() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        api.financeSummaryQueries.clear()
        api.financeSummary = FinanceSummaryDto(
            period = FinancePeriodDto(2026, 7),
            billed = "700.00",
            servicesCount = 2,
        )

        viewModel.selectMonth(7)
        advanceUntilIdle()

        assertEquals(7, viewModel.state.value.month)
        assertEquals("700.00", viewModel.state.value.summary?.billed)
        assertEquals(listOf(2026 to 7), api.financeSummaryQueries)
        assertEquals(listOf(2026), api.financeActivityYears)
        assertTrue(viewModel.state.value.canPreviousMonth)
        assertTrue(viewModel.state.value.canNextMonth)
    }

    @Test
    fun `los botones de mes se deshabilitan en enero y diciembre`() = runTest(dispatcher) {
        val january = viewModel(clock = fixedClock("2026-01-05T12:00:00Z"))
        advanceUntilIdle()
        assertFalse(january.state.value.canPreviousMonth)
        january.previousMonth()
        advanceUntilIdle()
        assertEquals(1, january.state.value.month)

        val december = viewModel(clock = fixedClock("2026-12-05T12:00:00Z"))
        advanceUntilIdle()
        assertFalse(december.state.value.canNextMonth)
        december.nextMonth()
        advanceUntilIdle()
        assertEquals(12, december.state.value.month)
    }

    @Test
    fun `sin conexion informa el error y no deja datos`() = runTest(dispatcher) {
        api.financeActivityError = IOException("sin red")
        api.financeSummaryError = IOException("sin red")

        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(R.string.finance_error_offline, state.errorRes)
        assertFalse(state.loading)
        assertTrue(state.months.isEmpty())
        assertNull(state.summary)
    }

    @Test
    fun `un error al cambiar de mes conserva el resumen anterior`() = runTest(dispatcher) {
        api.financeSummary = FinanceSummaryDto(
            period = FinancePeriodDto(2026, 3),
            billed = "150000.00",
        )
        val viewModel = viewModel()
        advanceUntilIdle()
        api.financeSummaryError = IOException("sin red")

        viewModel.selectMonth(5)
        advanceUntilIdle()

        assertEquals(5, viewModel.state.value.month)
        assertEquals("150000.00", viewModel.state.value.summary?.billed)
        assertEquals(R.string.finance_error_offline, viewModel.state.value.errorRes)
    }

    @Test
    fun `refrescar vuelve a pedir actividad y resumen y limpia el error`() = runTest(dispatcher) {
        api.financeSummaryError = IOException("sin red")
        val viewModel = viewModel()
        advanceUntilIdle()
        assertEquals(R.string.finance_error_offline, viewModel.state.value.errorRes)
        api.financeSummaryError = null
        api.financeActivityYears.clear()
        api.financeSummaryQueries.clear()

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals(listOf(2026), api.financeActivityYears)
        assertEquals(listOf(2026 to 3), api.financeSummaryQueries)
        assertNull(viewModel.state.value.errorRes)
        assertFalse(viewModel.state.value.refreshing)
    }

    @Test
    fun `exportar genera el archivo del reporte con el año seleccionado`() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.nextYear()
        advanceUntilIdle()

        FinanceReport.entries.forEach { report ->
            viewModel.export(report)
            advanceUntilIdle()

            assertEquals("finance-${report.wire}-2027.csv", viewModel.state.value.exported?.name)
            assertNull(viewModel.state.value.exportErrorRes)
            assertFalse(viewModel.state.value.exporting)

            viewModel.consumeExport()
            assertNull(viewModel.state.value.exported)
        }

        assertEquals(
            listOf("income" to 2027, "payment-methods" to 2027, "debtors" to 2027),
            exportApi.financeCalls,
        )
    }

    @Test
    fun `un 403 al exportar informa el permiso insuficiente`() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        exportApi.response = Response.error(
            403,
            "".toResponseBody("application/json".toMediaType()),
        )

        viewModel.export(FinanceReport.DEBTORS)
        advanceUntilIdle()

        assertEquals(R.string.error_forbidden, viewModel.state.value.exportErrorRes)
        assertNull(viewModel.state.value.exported)
        assertFalse(viewModel.state.value.exporting)
    }
}
