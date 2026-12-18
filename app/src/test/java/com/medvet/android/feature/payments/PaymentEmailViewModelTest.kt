package com.medvet.android.feature.payments

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.R
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.data.repository.ClinicConfigRepository
import com.medvet.android.data.repository.EmailRepository
import com.medvet.android.data.repository.PaymentRepository
import com.medvet.android.feature.shell.PaymentDetailRoute
import com.medvet.android.testing.FakeClientDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePaymentDao
import com.medvet.android.testing.savedStateHandleFor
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class PaymentEmailViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMedVetApi()
    private val dao = FakePaymentDao()
    private val clients = FakeClientDao()
    private lateinit var repository: PaymentRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = PaymentRepository(api, dao, Dispatchers.Unconfined)
        api.clinicConfig = ClinicConfigDto(
            currencySymbol = "₲",
            pagination = 10,
            documentFooter = "Pie",
            smtpHost = "smtp.medvet.local",
            smtpPort = 587,
            smtpEncryption = "starttls",
            smtpFromEmail = "clinica@medvet.local",
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        handle: SavedStateHandle = savedStateHandleFor(PaymentDetailRoute(paymentId = 100)),
    ) = PaymentDetailViewModel(
        repository = repository,
        savedStateHandle = handle,
        emails = EmailRepository(api),
        clients = clients,
        clinicConfig = ClinicConfigRepository(api),
        clock = Clock.fixed(Instant.parse("2026-12-18T12:00:00Z"), ZoneOffset.UTC),
    )

    private suspend fun seedClient(email: String?) {
        clients.upsert(
            ClientEntity(
                localId = "c-1",
                serverId = 3,
                name = "Ana Vera",
                email = email,
            ),
        )
    }

    @Test
    fun `muestra la accion de correo solo con cliente con email y SMTP configurado`() = runTest {
        seedClient("ana@medvet.local")

        val viewModel = viewModel()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.emailReady)
    }

    @Test
    fun `sin email del cliente la accion de correo no aparece`() = runTest {
        seedClient(null)

        val viewModel = viewModel()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.emailReady)
    }

    @Test
    fun `sin SMTP configurado la accion de correo no aparece`() = runTest {
        api.clinicConfig = api.clinicConfig.copy(smtpHost = null, smtpFromEmail = null)
        seedClient("ana@medvet.local")

        val viewModel = viewModel()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.emailReady)
    }

    @Test
    fun `enviar comprobante usa el email del cliente y el cuerpo recibido`() = runTest {
        seedClient("ana@medvet.local")
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.sendReceiptByEmail("Comprobante", "Total: 100.000")
        advanceUntilIdle()

        val call = api.emailSendCalls.single()
        assertEquals("ana@medvet.local", call.toEmail)
        assertEquals("Comprobante", call.subject)
        assertEquals("Total: 100.000", call.body)
        assertEquals("notice", call.kind)
        assertFalse(call.hasAttachment)
        val state = viewModel.state.value
        assertTrue(state.emailSent)
        assertFalse(state.emailSending)
        assertNull(state.emailErrorRes)
    }

    @Test
    fun `un log fallido del servidor no marca el correo como enviado`() = runTest {
        seedClient("ana@medvet.local")
        api.emailSendResult = FakeMedVetApi.defaultEmailLog(status = "failed", error = "SMTP 550")
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.sendReceiptByEmail("Comprobante", "Total")
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.emailSent)
        assertEquals(R.string.email_send_failed, state.emailErrorRes)
    }
}
