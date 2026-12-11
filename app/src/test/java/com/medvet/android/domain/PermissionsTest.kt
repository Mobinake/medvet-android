package com.medvet.android.domain

import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.domain.model.allowsPermission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * why: el server expone los permisos clinicos como `services.*` (plural); la app comparaba contra
 * `service.*` y escondia acciones validas — #48
 */
class PermissionsTest {
    private fun user(vararg permissions: String) = UserAccount(
        id = 1,
        username = "vet",
        email = null,
        fullName = "Vet",
        role = UserRole.VETERINARIO,
        isActive = true,
        permissions = permissions.toSet(),
    )

    @Test
    fun `los permisos clinicos se declaran en plural`() {
        assertEquals("services.view_consultation", Permissions.CONSULTATION_VIEW)
        assertEquals("services.add_consultation", Permissions.CONSULTATION_ADD)
        assertEquals("services.view_vaccine", Permissions.VACCINE_VIEW)
        assertEquals("services.add_vaccine", Permissions.VACCINE_ADD)
        assertEquals("services.view_exam", Permissions.EXAM_VIEW)
        assertEquals("services.add_exam", Permissions.EXAM_ADD)
    }

    @Test
    fun `el permiso plural habilita la accion`() {
        assertTrue(user("services.add_consultation").hasPermission(Permissions.CONSULTATION_ADD))
        assertTrue(user("services.view_exam").hasPermission(Permissions.EXAM_VIEW))
    }

    @Test
    fun `el permiso singular historico sigue habilitando la accion`() {
        assertTrue(user("service.add_consultation").hasPermission(Permissions.CONSULTATION_ADD))
        assertTrue(user("service.view_vaccine").hasPermission(Permissions.VACCINE_VIEW))
    }

    @Test
    fun `no inventa permisos clinicos que el usuario no tiene`() {
        assertFalse(user("client.view_client").hasPermission(Permissions.CONSULTATION_ADD))
    }

    @Test
    fun `el alias solo cambia el prefijo service`() {
        assertEquals(listOf("service.view_vaccine"), Permissions.aliasesOf("services.view_vaccine"))
        assertEquals(listOf("services.view_vaccine"), Permissions.aliasesOf("service.view_vaccine"))
        assertTrue(Permissions.aliasesOf("client.view_client").isEmpty())
        assertTrue(emptySet<String>().allowsPermission("services.view_exam").not())
    }

    @Test
    fun `el admin conserva todos los permisos`() {
        val admin = user().copy(role = UserRole.ADMIN)
        assertTrue(admin.hasPermission(Permissions.CONSULTATION_ADD))
        assertTrue(admin.hasPermission(Permissions.EXAM_VIEW))
    }

    @Test
    fun `los permisos de inventario usan los codenames del contrato 2_14`() {
        assertEquals("inventory.view_product", Permissions.INVENTORY_VIEW)
        assertEquals("inventory.add_product", Permissions.INVENTORY_ADD)
        assertEquals("inventory.change_product", Permissions.INVENTORY_CHANGE)
        assertEquals("inventory.delete_product", Permissions.INVENTORY_DELETE)
        assertEquals("inventory.add_stockmovement", Permissions.INVENTORY_MOVEMENT_ADD)
    }

    @Test
    fun `ver productos no habilita editar ni mover stock`() {
        val recepcion = user(Permissions.INVENTORY_VIEW)

        assertTrue(recepcion.hasPermission(Permissions.INVENTORY_VIEW))
        assertFalse(recepcion.hasPermission(Permissions.INVENTORY_ADD))
        assertFalse(recepcion.hasPermission(Permissions.INVENTORY_MOVEMENT_ADD))
        assertTrue(user(Permissions.INVENTORY_MOVEMENT_ADD).hasPermission(Permissions.INVENTORY_MOVEMENT_ADD))
    }
}
