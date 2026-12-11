package com.medvet.android.domain

import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.domain.navigation.NavSection
import com.medvet.android.domain.navigation.visibleSections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavSectionTest {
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
    fun `recepcion no ve el modulo de usuarios`() {
        val sections = visibleSections(
            user(
                UserRole.RECEPCION,
                setOf("client.view_client", "animal.view_animal", "payment.view_payment"),
            ),
        )
        assertFalse(sections.contains(NavSection.USERS))
        assertTrue(sections.contains(NavSection.HOME))
        assertTrue(sections.contains(NavSection.SETTINGS))
        assertTrue(sections.contains(NavSection.CLIENTS))
        assertTrue(sections.contains(NavSection.ANIMALS))
    }

    @Test
    fun `veterinario ve animales pero no clientes`() {
        val sections = visibleSections(user(UserRole.VETERINARIO, setOf("animal.view_animal")))
        assertTrue(sections.contains(NavSection.ANIMALS))
        assertFalse(sections.contains(NavSection.CLIENTS))
    }

    @Test
    fun `administracion ve usuarios por permisos de custom_user`() {
        val sections = visibleSections(user(UserRole.ADMINISTRACION, setOf(Permissions.USER_VIEW)))
        assertTrue(sections.contains(NavSection.USERS))
    }

    @Test
    fun `admin ve todas las secciones`() {
        val sections = visibleSections(user(UserRole.ADMIN, emptySet()))
        assertEquals(NavSection.entries.toList(), sections)
    }

    @Test
    fun `sin sesion no hay secciones`() {
        assertTrue(visibleSections(null).isEmpty())
    }

    @Test
    fun `facturacion y reportes no existen en el menu`() {
        val labels = NavSection.entries.map { it.name }
        assertFalse(labels.contains("INVOICING"))
        assertFalse(labels.contains("REPORTS"))
    }

    @Test
    fun `cobros aparece solo con el permiso del registro de cobros`() {
        assertTrue(
            NavSection.PAYMENTS.isVisibleFor(
                user(UserRole.RECEPCION, setOf(Permissions.PAYMENT_VIEW)),
            ),
        )
        assertFalse(
            NavSection.PAYMENTS.isVisibleFor(
                user(UserRole.RECEPCION, setOf(Permissions.CLIENT_VIEW, Permissions.ANIMAL_VIEW)),
            ),
        )
        // why: el admin ve todas las secciones por rol, sin permisos explicitos — #14
        assertTrue(NavSection.PAYMENTS.isVisibleFor(user(UserRole.ADMIN, emptySet())))
    }

    @Test
    fun `las series de facturacion no son una seccion del menu`() {
        val labels = NavSection.entries.map { it.name }

        assertFalse(labels.contains("INVOICE_SERIES"))
        assertFalse(labels.contains("INVOICING"))
    }

    @Test
    fun `stock aparece solo con el permiso de lectura de productos`() {
        assertTrue(
            NavSection.STOCK.isVisibleFor(
                user(UserRole.RECEPCION, setOf(Permissions.INVENTORY_VIEW)),
            ),
        )
        assertFalse(
            NavSection.STOCK.isVisibleFor(
                user(UserRole.RECEPCION, setOf(Permissions.CLIENT_VIEW, Permissions.PAYMENT_VIEW)),
            ),
        )
        // why: el admin ve todas las secciones por rol, sin permisos explicitos — #16
        assertTrue(NavSection.STOCK.isVisibleFor(user(UserRole.ADMIN, emptySet())))
    }
}
