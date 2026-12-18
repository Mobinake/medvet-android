package com.medvet.android.feature.reminders

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.data.remote.dto.WhatsAppReminderDto
import com.medvet.android.data.remote.dto.WhatsAppRemindersDto
import com.medvet.android.data.repository.ClinicConfigRepository
import com.medvet.android.data.repository.EmailRepository
import com.medvet.android.testing.FakeClientDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakeSyncTrigger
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
class RemindersEmailTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMedVetApi()
    private val clients = FakeClientDao()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        api.remindersResult = WhatsAppRemindersDto(
            items = listOf(
                WhatsAppReminderDto(
                    ownerId = 7,
                    ownerName = "Ana",
                    phone = "595981111111",
                    link = "https://wa.me/595981111111?text=Hola",
                    message = "Refuerzo pendiente",
                    lines = listOf("Refuerzo"),
                    boosters = 1,
                    unpaid = 0,
                    total = 1,
                ),
            ),
            clients = 1,
        )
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

    private fun viewModel() = RemindersViewModel(
        api = api,
        savedStateHandle = SavedStateHandle(),
        sync = FakeSyncTrigger(),
        emails = EmailRepository(api),
        clients = clients,
        clinicConfig = ClinicConfigRepository(api),
    )

    private suspend fun seedClient(email: String?) {
        clients.upsert(ClientEntity(localId = "c-7", serverId = 7, name = "Ana", email = email))
    }

    @Test
    fun `habilita correo para el cliente con email cuando SMTP esta configurado`() = runTest {
        seedClient("ana@medvet.local")

        val viewModel = viewModel()
        advanceUntilIdle()

        assertTrue(7 in viewModel.state.value.emailReadyOwnerIds)
    }

    @Test
    fun `sin SMTP configurado ningun recordatorio ofrece correo`() = runTest {
        api.clinicConfig = api.clinicConfig.copy(smtpHost = null, smtpFromEmail = null)
        seedClient("ana@medvet.local")

        val viewModel = viewModel()
        advanceUntilIdle()

        assertFalse(7 in viewModel.state.value.emailReadyOwnerIds)
    }

    @Test
    fun `enviar recordatorio por correo usa el email del cliente`() = runTest {
        seedClient("ana@medvet.local")
        val viewModel = viewModel()
        advanceUntilIdle()
        val reminder = viewModel.state.value.bundle.reminders.single()

        viewModel.sendReminderEmail(reminder, "Recordatorio", "Refuerzo pendiente")
        advanceUntilIdle()

        val call = api.emailSendCalls.single()
        assertEquals("ana@medvet.local", call.toEmail)
        assertEquals("Recordatorio", call.subject)
        assertEquals("Refuerzo pendiente", call.body)
        assertEquals("notice", call.kind)
        assertEquals(7, viewModel.state.value.emailSentOwnerId)
    }

    @Test
    fun `un recordatorio sin email registrado no llama al backend`() = runTest {
        seedClient(null)
        val viewModel = viewModel()
        advanceUntilIdle()
        val reminder = viewModel.state.value.bundle.reminders.single()

        viewModel.sendReminderEmail(reminder, "Recordatorio", "Hola")
        advanceUntilIdle()

        assertTrue(api.emailSendCalls.isEmpty())
    }
}
