package com.medvet.android.feature.onboarding

import com.medvet.android.R
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class OnboardingContentTest {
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
    fun `admin sin permisos explicitos ve todas las capacidades`() {
        assertEquals(
            RoleCapability.entries.toList(),
            capabilitiesFor(user(UserRole.ADMIN, emptySet())),
        )
    }

    @Test
    fun `recepcion solo ve las capacidades de sus permisos`() {
        val capabilities = capabilitiesFor(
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
            listOf(RoleCapability.APPOINTMENTS, RoleCapability.CLIENTS, RoleCapability.ANIMALS),
            capabilities,
        )
    }

    @Test
    fun `veterinario con permiso clinico suma historia clinica`() {
        val capabilities = capabilitiesFor(
            user(
                UserRole.VETERINARIO,
                setOf(Permissions.ANIMAL_VIEW, Permissions.CONSULTATION_VIEW),
            ),
        )

        assertEquals(
            listOf(RoleCapability.ANIMALS, RoleCapability.CLINICAL_HISTORY),
            capabilities,
        )
    }

    @Test
    fun `administracion ve cobros y usuarios segun permisos`() {
        val capabilities = capabilitiesFor(
            user(UserRole.ADMINISTRACION, setOf(Permissions.PAYMENT_VIEW, Permissions.USER_VIEW)),
        )

        assertEquals(listOf(RoleCapability.PAYMENTS, RoleCapability.USERS), capabilities)
    }

    @Test
    fun `cada rol tiene un resumen distinto`() {
        val summaries = UserRole.entries.map { roleSummaryRes(it) }
        assertEquals(UserRole.entries.size, summaries.distinct().size)
        assertNotEquals(roleSummaryRes(UserRole.ADMIN), roleSummaryRes(null))
        assertEquals(R.string.onboarding_role_default_summary, roleSummaryRes(null))
    }
}
