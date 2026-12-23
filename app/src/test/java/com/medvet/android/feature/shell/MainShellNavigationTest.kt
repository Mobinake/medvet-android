package com.medvet.android.feature.shell

import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.domain.navigation.NavSection
import com.medvet.android.domain.navigation.bottomSections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MainShellNavigationTest {
    private val admin = UserAccount(
        id = 1,
        username = "admin",
        email = null,
        fullName = "Admin",
        role = UserRole.ADMIN,
        isActive = true,
        permissions = emptySet(),
    )

    @Test
    fun `bottom tab highlights only sections present in bottom bar`() {
        val bottom = bottomSections(admin)

        assertEquals(NavSection.HOME, selectedBottomSection(NavSection.HOME, bottom))
        assertEquals(NavSection.AGENDA, selectedBottomSection(NavSection.AGENDA, bottom))
        assertEquals(NavSection.CLIENTS, selectedBottomSection(NavSection.CLIENTS, bottom))
        assertEquals(NavSection.ANIMALS, selectedBottomSection(NavSection.ANIMALS, bottom))
    }

    @Test
    fun `drawer-only and unmapped sections return null instead of highlighting home`() {
        val bottom = bottomSections(admin)
        val drawerOnly = listOf(
            NavSection.STOCK,
            NavSection.REMINDERS,
            NavSection.PAYMENTS,
            NavSection.DOCUMENTS,
            NavSection.FINANCE,
            NavSection.SEARCH,
            NavSection.USERS,
            NavSection.SETTINGS,
            NavSection.HELP,
            NavSection.PROFILE,
            null,
        )

        drawerOnly.forEach { section ->
            assertNull("Expected null for $section", selectedBottomSection(section, bottom))
        }
    }

    @Test
    fun `role-specific bottom bar matches payments when visible for administracion`() {
        val administracion = UserAccount(
            id = 2,
            username = "adm",
            email = null,
            fullName = "Adm",
            role = UserRole.ADMINISTRACION,
            isActive = true,
            permissions = setOf(
                Permissions.CLIENT_VIEW,
                Permissions.APPOINTMENT_VIEW,
                Permissions.PAYMENT_VIEW,
            ),
        )
        val bottom = bottomSections(administracion)

        assertEquals(NavSection.PAYMENTS, selectedBottomSection(NavSection.PAYMENTS, bottom))
        assertNull(selectedBottomSection(NavSection.ANIMALS, bottom))
    }
}
