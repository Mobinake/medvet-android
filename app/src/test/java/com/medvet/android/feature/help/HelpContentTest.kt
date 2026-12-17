package com.medvet.android.feature.help

import com.medvet.android.R
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.ui.appointmentStatusLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpContentTest {
    private fun user(role: UserRole, permissions: Set<String>) = UserAccount(
        id = 1,
        username = "user",
        email = null,
        fullName = "User",
        role = role,
        isActive = true,
        permissions = permissions,
    )

    @Test
    fun `admin sin permisos explicitos ve todos los temas de la guia`() {
        assertEquals(
            HelpTopic.entries.toList(),
            helpTopicsFor(user(UserRole.ADMIN, emptySet())),
        )
    }

    @Test
    fun `recepcion solo ve los temas de sus permisos`() {
        val topics = helpTopicsFor(
            user(
                UserRole.RECEPCION,
                setOf(
                    Permissions.APPOINTMENT_VIEW,
                    Permissions.CLIENT_VIEW,
                    Permissions.ANIMAL_VIEW,
                ),
            ),
        )

        assertEquals(
            listOf(
                HelpTopic.AGENDA,
                HelpTopic.CLIENTS,
                HelpTopic.ANIMALS,
                HelpTopic.REMINDERS,
            ),
            topics,
        )
    }

    @Test
    fun `veterinario con permiso clinico suma historia clinica`() {
        val topics = helpTopicsFor(
            user(
                UserRole.VETERINARIO,
                setOf(Permissions.ANIMAL_VIEW, Permissions.CONSULTATION_VIEW),
            ),
        )

        assertEquals(listOf(HelpTopic.ANIMALS, HelpTopic.CLINICAL), topics)
    }

    @Test
    fun `administracion ve cobros, stock y usuarios segun permisos`() {
        val topics = helpTopicsFor(
            user(
                UserRole.ADMINISTRACION,
                setOf(
                    Permissions.PAYMENT_VIEW,
                    Permissions.INVENTORY_VIEW,
                    Permissions.USER_VIEW,
                ),
            ),
        )

        assertEquals(
            listOf(HelpTopic.PAYMENTS, HelpTopic.STOCK, HelpTopic.USERS),
            topics,
        )
    }

    @Test
    fun `una cuenta sin permisos no tiene temas en la guia`() {
        assertTrue(helpTopicsFor(user(UserRole.RECEPCION, emptySet())).isEmpty())
    }

    @Test
    fun `cada rol tiene una introduccion distinta`() {
        val intros = UserRole.entries.map { roleGuideIntroRes(it) }
        assertEquals(UserRole.entries.size, intros.distinct().size)
        assertNotEquals(roleGuideIntroRes(UserRole.ADMIN), roleGuideIntroRes(null))
        assertEquals(R.string.help_role_default_intro, roleGuideIntroRes(null))
    }

    @Test
    fun `el glosario de citas cubre los seis estados reales con etiqueta y descripcion`() {
        val entries = appointmentGlossary()

        assertEquals(AppointmentStatus.ALL, entries.map { it.status })
        assertEquals(6, entries.size)
        entries.forEach { entry ->
            assertEquals(appointmentStatusLabel(entry.status), entry.labelRes)
        }
        assertEquals(6, entries.map { it.labelRes }.distinct().size)
        assertEquals(6, entries.map { it.descriptionRes }.distinct().size)
    }

    @Test
    fun `el glosario de sincronizacion cubre los cuatro estados reales`() {
        val entries = syncGlossary()

        assertEquals(SyncStatus.entries.map { it.name }, entries.map { it.status })
        assertEquals(4, entries.size)
        assertEquals(4, entries.map { it.labelRes }.distinct().size)
        assertEquals(4, entries.map { it.descriptionRes }.distinct().size)
    }

    @Test
    fun `el faq incluye offline, conflicto y whatsapp`() {
        assertEquals(3, helpFaqEntries.size)
        assertEquals(3, helpFaqEntries.map { it.questionRes }.distinct().size)
        assertEquals(3, helpFaqEntries.map { it.answerRes }.distinct().size)
        assertEquals(
            listOf(
                R.string.help_faq_offline_question,
                R.string.help_faq_conflict_question,
                R.string.help_faq_whatsapp_question,
            ),
            helpFaqEntries.map { it.questionRes },
        )
    }
}
