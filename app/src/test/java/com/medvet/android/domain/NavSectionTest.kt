package com.medvet.android.domain

import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.domain.navigation.NavGroup
import com.medvet.android.domain.navigation.NavSection
import com.medvet.android.domain.navigation.bottomSections
import com.medvet.android.domain.navigation.groupedSections
import com.medvet.android.domain.navigation.initialSection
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

    @Test
    fun `finanzas aparece solo con el permiso de lectura de facturas`() {
        assertTrue(
            NavSection.FINANCE.isVisibleFor(
                user(UserRole.ADMINISTRACION, setOf(Permissions.INVOICING_VIEW)),
            ),
        )
        assertFalse(
            NavSection.FINANCE.isVisibleFor(
                user(UserRole.RECEPCION, setOf(Permissions.CLIENT_VIEW, Permissions.PAYMENT_VIEW)),
            ),
        )
        assertFalse(
            NavSection.FINANCE.isVisibleFor(
                user(UserRole.VETERINARIO, setOf(Permissions.ANIMAL_VIEW, Permissions.CONSULTATION_VIEW)),
            ),
        )
        // why: el admin ve todas las secciones por rol, sin permisos explicitos — #145
        assertTrue(NavSection.FINANCE.isVisibleFor(user(UserRole.ADMIN, emptySet())))
    }

    @Test
    fun `el drawer agrupa las secciones visibles por bloque`() {
        val groups = groupedSections(user(UserRole.ADMIN, emptySet()))

        assertEquals(
            listOf(
                NavGroup.CLINICAL to listOf(
                    NavSection.HOME,
                    NavSection.SEARCH,
                    NavSection.CLIENTS,
                    NavSection.ANIMALS,
                    NavSection.AGENDA,
                    NavSection.REMINDERS,
                ),
                NavGroup.MANAGEMENT to listOf(
                    NavSection.PAYMENTS,
                    NavSection.DOCUMENTS,
                    NavSection.FINANCE,
                    NavSection.STOCK,
                    NavSection.USERS,
                ),
                NavGroup.ACCOUNT to listOf(
                    NavSection.SETTINGS,
                    NavSection.HELP,
                    NavSection.PROFILE,
                ),
            ),
            groups.map { it.group to it.sections },
        )
    }

    @Test
    fun `el drawer no muestra bloques sin secciones visibles`() {
        val recepcion = user(UserRole.RECEPCION, setOf(Permissions.CLIENT_VIEW))
        val groups = groupedSections(recepcion)

        // why: el repositorio documental se gatea con client.view_client y vive en Gestion — #146
        assertEquals(listOf(NavGroup.CLINICAL, NavGroup.MANAGEMENT, NavGroup.ACCOUNT), groups.map { it.group })
        assertTrue(groups.first().sections.contains(NavSection.CLIENTS))
        assertTrue(groups[1].sections.contains(NavSection.DOCUMENTS))
    }

    @Test
    fun `cada seccion aparece en un unico bloque del drawer`() {
        val groups = groupedSections(user(UserRole.ADMIN, emptySet()))
        val sections = groups.flatMap { it.sections }

        assertEquals(groups.size, groups.map { it.group }.distinct().size)
        assertEquals(NavSection.entries.toList(), sections)
    }

    @Test
    fun `sin sesion no hay bloques ni destinos inferiores`() {
        assertTrue(groupedSections(null).isEmpty())
        assertTrue(bottomSections(null).isEmpty())
    }

    @Test
    fun `la barra inferior de admin muestra los cuatro destinos principales`() {
        assertEquals(
            listOf(NavSection.HOME, NavSection.AGENDA, NavSection.CLIENTS, NavSection.ANIMALS),
            bottomSections(user(UserRole.ADMIN, emptySet())),
        )
    }

    @Test
    fun `la barra inferior de recepcion se limita a cuatro destinos`() {
        val recepcion = user(
            UserRole.RECEPCION,
            setOf(
                Permissions.CLIENT_VIEW,
                Permissions.ANIMAL_VIEW,
                Permissions.APPOINTMENT_VIEW,
                Permissions.PAYMENT_VIEW,
            ),
        )

        assertEquals(
            listOf(NavSection.HOME, NavSection.AGENDA, NavSection.CLIENTS, NavSection.ANIMALS),
            bottomSections(recepcion),
        )
    }

    @Test
    fun `la barra inferior de administracion muestra cobros en lugar de animales`() {
        val administracion = user(
            UserRole.ADMINISTRACION,
            setOf(
                Permissions.CLIENT_VIEW,
                Permissions.APPOINTMENT_VIEW,
                Permissions.PAYMENT_VIEW,
                Permissions.USER_VIEW,
            ),
        )

        assertEquals(
            listOf(NavSection.HOME, NavSection.AGENDA, NavSection.CLIENTS, NavSection.PAYMENTS),
            bottomSections(administracion),
        )
    }

    @Test
    fun `la barra inferior de veterinario muestra solo sus destinos permitidos`() {
        val veterinario = user(
            UserRole.VETERINARIO,
            setOf(Permissions.ANIMAL_VIEW, Permissions.APPOINTMENT_VIEW),
        )

        assertEquals(
            listOf(NavSection.HOME, NavSection.AGENDA, NavSection.ANIMALS),
            bottomSections(veterinario),
        )
    }

    @Test
    fun `la barra inferior excluye secciones no permitidas por RBAC`() {
        val recepcion = user(UserRole.RECEPCION, setOf(Permissions.PAYMENT_VIEW))
        val bottom = bottomSections(recepcion)

        assertEquals(listOf(NavSection.HOME, NavSection.PAYMENTS), bottom)
        assertTrue(visibleSections(recepcion).containsAll(bottom))
    }

    @Test
    fun `la seccion inicial es el inicio cuando el rol no tiene permisos`() {
        assertEquals(NavSection.HOME, initialSection(user(UserRole.RECEPCION, emptySet())))
        assertEquals(NavSection.HOME, initialSection(user(UserRole.ADMIN, emptySet())))
        assertEquals(NavSection.HOME, initialSection(null))
    }
}
