package com.medvet.android.feature.settings

import com.medvet.android.R
import com.medvet.android.data.remote.dto.EmailLogDto
import com.medvet.android.data.remote.dto.EmailLogPageDto
import com.medvet.android.data.repository.EmailRepository
import com.medvet.android.testing.FakeMedVetApi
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EmailHistoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMedVetApi()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = EmailHistoryViewModel(EmailRepository(api))

    @Test
    fun `carga el historial con estado y fecha`() = runTest {
        api.emailLogsPage = EmailLogPageDto(
            items = listOf(
                EmailLogDto(
                    id = 2,
                    toEmail = "ana@medvet.local",
                    subject = "Receta",
                    status = "sent",
                    sentAt = "2026-12-18T10:00:00Z",
                    createdAt = "2026-12-18T09:59:00Z",
                ),
                EmailLogDto(
                    id = 1,
                    toEmail = "luis@medvet.local",
                    subject = "Aviso",
                    status = "failed",
                    error = "SMTP 550",
                    createdAt = "2026-12-17T10:00:00Z",
                ),
            ),
            total = 2,
        )

        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.loading)
        assertTrue(state.loaded)
        assertEquals(2, state.total)
        assertEquals(2, state.items.size)
        assertEquals("sent", state.items[0].status)
        assertEquals("2026-12-18T10:00:00Z", state.items[0].sentAt)
        assertEquals("failed", state.items[1].status)
        assertEquals(50, api.emailQueries.single().limit)
    }

    @Test
    fun `el filtro por estado vuelve a consultar al backend`() = runTest {
        api.emailLogsPage = EmailLogPageDto(
            items = listOf(FakeMedVetApi.defaultEmailLog(id = 5, status = "failed", error = "rebote")),
            total = 1,
        )
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.setStatusFilter("failed")
        advanceUntilIdle()

        assertEquals(listOf(null, "failed"), api.emailQueries.map { it.status })
        assertEquals("failed", viewModel.state.value.items.single().status)
    }

    @Test
    fun `un fallo de red deja el mensaje de error`() = runTest {
        api.emailLogsError = IOException("sin red")

        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.loading)
        assertEquals(R.string.error_network, state.errorRes)
        assertTrue(state.items.isEmpty())
    }
}
