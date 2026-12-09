package com.medvet.android.core.session

import com.medvet.android.data.remote.dto.MeDto
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionStateMappingTest {
    @Test
    fun `me con permisos produce cuenta con rol y permisos`() {
        val account = MeDto(
            id = 7,
            username = "oficina",
            email = "oficina@medvet.local",
            fullName = "Oficina",
            role = "administracion",
            isActive = true,
            permissions = listOf(Permissions.USER_VIEW, "client.view_client"),
        ).toAccount()

        assertEquals(UserRole.ADMINISTRACION, account.role)
        assertTrue(account.hasPermission(Permissions.USER_VIEW))
        assertFalse(account.hasPermission(Permissions.CONFIG_CLINIC_CHANGE))
    }

    @Test
    fun `admin hereda todos los permisos aunque la lista venga vacia`() {
        val account = MeDto(
            id = 1,
            username = "root",
            role = "admin",
            permissions = emptyList(),
        ).toAccount()

        assertTrue(account.hasPermission(Permissions.USER_VIEW))
        assertTrue(account.hasPermission(Permissions.CONFIG_CLINIC_CHANGE))
    }
}
