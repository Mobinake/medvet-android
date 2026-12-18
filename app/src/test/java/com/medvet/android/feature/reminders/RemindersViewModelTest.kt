package com.medvet.android.feature.reminders

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.data.remote.dto.WhatsAppReminderDto
import com.medvet.android.data.remote.dto.WhatsAppRemindersDto
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.domain.navigation.NavSection
import com.medvet.android.domain.navigation.visibleSections
import com.medvet.android.data.repository.ClinicConfigRepository
import com.medvet.android.data.repository.EmailRepository
import com.medvet.android.testing.FakeClientDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakeSyncTrigger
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
class RemindersViewModelTest {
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

    private fun viewModel(
        handle: SavedStateHandle,
        clients: FakeClientDao = FakeClientDao(),
    ) = RemindersViewModel(
        api = api,
        savedStateHandle = handle,
        sync = FakeSyncTrigger(),
        emails = EmailRepository(api),
        clients = clients,
        clinicConfig = ClinicConfigRepository(api),
    )

    @Test
    fun `carga inicial usa los filtros por defecto del backend`() = runTest {
        api.remindersResult = dto()
        val viewModel = viewModel(SavedStateHandle())
        advanceUntilIdle()

        assertEquals(listOf(0 to 30), api.reminderFilters)
        assertEquals(1, viewModel.state.value.bundle.reminders.size)
        assertTrue(viewModel.state.value.bundle.reminders.first().hasPhone)
    }

    @Test
    fun `los filtros invalidos no llegan al backend`() = runTest {
        api.remindersResult = dto()
        val viewModel = viewModel(SavedStateHandle())
        advanceUntilIdle()
        api.reminderFilters.clear()

        viewModel.onBoosterDaysChange("")
        viewModel.apply()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.invalidDays)
        assertTrue(api.reminderFilters.isEmpty())
    }

    @Test
    fun `los dias fuera de rango se rechazan`() = runTest {
        val viewModel = viewModel(SavedStateHandle())
        advanceUntilIdle()

        viewModel.onUnpaidDaysChange("99999")
        viewModel.apply()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.invalidDays)
    }

    @Test
    fun `sin telefono el recordatorio no arma enlace`() = runTest {
        api.remindersResult = dto(link = "", phone = "")
        val viewModel = viewModel(SavedStateHandle())
        advanceUntilIdle()

        val reminder = viewModel.state.value.bundle.reminders.first()
        assertFalse(reminder.hasPhone)
        assertEquals(1, viewModel.state.value.bundle.withoutPhone)
    }

    @Test
    fun `un fallo de red deja el mensaje visible`() = runTest {
        api.remindersError = IOException("sin red")
        val viewModel = viewModel(SavedStateHandle())
        advanceUntilIdle()

        assertEquals(com.medvet.android.R.string.error_network, viewModel.state.value.errorRes)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun `los filtros guardados se restauran al recrear el view model`() = runTest {
        api.remindersResult = dto()
        val handle = SavedStateHandle(
            mapOf(
                "reminders_booster_days" to "7",
                "reminders_unpaid_days" to "45",
            ),
        )

        val viewModel = viewModel(handle)
        advanceUntilIdle()

        assertEquals("7", viewModel.state.value.boosterDays)
        assertEquals("45", viewModel.state.value.unpaidDays)
        assertEquals(listOf(7 to 45), api.reminderFilters)
    }

    @Test
    fun `cambiar un filtro lo persiste en el saved state`() = runTest {
        val handle = SavedStateHandle()
        val viewModel = viewModel(handle)
        advanceUntilIdle()

        viewModel.onBoosterDaysChange("12")
        viewModel.onUnpaidDaysChange("60")

        assertEquals("12", handle.get<String>("reminders_booster_days"))
        assertEquals("60", handle.get<String>("reminders_unpaid_days"))
    }

    @Test
    fun `un recordatorio sin enlace no habilita abrir whatsapp`() {
        listOf("", "   ").forEach { link ->
            val reminder = WhatsAppReminder.from(reminderDto(link = link, phone = ""))

            assertFalse(reminder.hasPhone)
        }
    }

    @Test
    fun `el enlace wa me se conserva tal cual para el intent`() {
        val link = "https://wa.me/595981111111?text=Hola%20Ana"

        val reminder = WhatsAppReminder.from(reminderDto(link = link, phone = "595981111111"))

        assertTrue(reminder.hasPhone)
        assertEquals(link, reminder.waUrl)
    }

    @Test
    fun `el mensaje con la firma de la clinica llega intacto al estado`() = runTest {
        val signed = "Hola Ana\n\nMedVet Centro\nTel: +595 21 123 456 · WhatsApp: +595 981 111 222"
        val base = dto()
        api.remindersResult = base.copy(
            items = listOf(base.items.first().copy(message = signed)),
        )

        val viewModel = viewModel(SavedStateHandle())
        advanceUntilIdle()

        assertEquals(signed, viewModel.state.value.bundle.reminders.first().message)
    }

    private fun reminderDto(link: String, phone: String) = WhatsAppReminderDto(
        ownerId = 1,
        ownerName = "Ana",
        phone = phone,
        link = link,
        message = "Hola",
        lines = listOf("Refuerzo de vacuna"),
        boosters = 1,
        unpaid = 0,
        total = 1,
    )

    @Test
    fun `el veterinario con client view client ve la seccion de recordatorios`() {
        val vet = user(UserRole.VETERINARIO, setOf(Permissions.CLIENT_VIEW, Permissions.ANIMAL_VIEW))
        val vetSinPermiso = user(UserRole.VETERINARIO, setOf(Permissions.ANIMAL_VIEW))
        val recepcion = user(UserRole.RECEPCION, setOf(Permissions.CLIENT_VIEW))

        assertTrue(NavSection.REMINDERS.isVisibleFor(vet))
        assertTrue(visibleSections(vet).contains(NavSection.REMINDERS))
        assertFalse(NavSection.REMINDERS.isVisibleFor(vetSinPermiso))
        assertTrue(NavSection.REMINDERS.isVisibleFor(recepcion))
        assertFalse(NavSection.REMINDERS.isVisibleFor(user(UserRole.RECEPCION, setOf(Permissions.ANIMAL_VIEW))))
    }

    @Test
    fun `la busqueda se habilita con cualquiera de los tres permisos`() {
        assertTrue(NavSection.SEARCH.isVisibleFor(user(UserRole.VETERINARIO, setOf(Permissions.ANIMAL_VIEW))))
        assertFalse(NavSection.SEARCH.isVisibleFor(user(UserRole.RECEPCION, setOf(Permissions.USER_VIEW))))
    }

    private fun user(role: UserRole, permissions: Set<String>) = UserAccount(
        id = 1,
        username = "user",
        email = null,
        fullName = "User",
        role = role,
        isActive = true,
        permissions = permissions,
    )

    private fun dto(link: String = "https://wa.me/595981111111?text=hola", phone: String = "595981111111") =
        WhatsAppRemindersDto(
            boosterDays = 0,
            unpaidDays = 30,
            items = listOf(
                WhatsAppReminderDto(
                    ownerId = 1,
                    ownerName = "Ana",
                    phone = phone,
                    link = link,
                    message = "Hola",
                    lines = listOf("Refuerzo de vacuna"),
                    boosters = 1,
                    unpaid = 0,
                    total = 1,
                ),
            ),
            boosters = 1,
            unpaid = 0,
            clients = 1,
            withPhone = if (link.isBlank()) 0 else 1,
            withoutPhone = if (link.isBlank()) 1 else 0,
        )
}