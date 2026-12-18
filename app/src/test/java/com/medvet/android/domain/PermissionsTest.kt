package com.medvet.android.domain

import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.domain.model.allowsPermission
import com.medvet.android.domain.model.canRetryWrite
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
        assertEquals("services.add_examname", Permissions.EXAM_NAME_ADD)
    }

    @Test
    fun `refuerzos y quick create de examenes siguen los permisos del servidor`() {
        val vet = user(Permissions.VACCINE_VIEW, Permissions.EXAM_NAME_ADD)
        val recepcion = user(Permissions.VACCINE_VIEW, Permissions.EXAM_VIEW)
        val admin = user().copy(role = UserRole.ADMIN)

        assertTrue(vet.canViewBoosters())
        assertTrue(vet.canQuickCreateExamName())
        assertTrue(recepcion.canViewBoosters())
        assertFalse(recepcion.canQuickCreateExamName())
        assertTrue(admin.canViewBoosters())
        assertTrue(admin.canQuickCreateExamName())
    }

    @Test
    fun `reintentar sync requiere permiso de alta o cambio`() {
        val soloLectura = user(Permissions.CLIENT_VIEW, Permissions.ANIMAL_VIEW)
        val soloAlta = user(Permissions.CLIENT_ADD)
        val soloCambio = user(Permissions.CLIENT_CHANGE)

        assertFalse(canRetryWrite(soloLectura.hasPermission(Permissions.CLIENT_ADD), soloLectura.hasPermission(Permissions.CLIENT_CHANGE)))
        assertTrue(canRetryWrite(soloAlta.hasPermission(Permissions.CLIENT_ADD), soloAlta.hasPermission(Permissions.CLIENT_CHANGE)))
        assertTrue(canRetryWrite(soloCambio.hasPermission(Permissions.CLIENT_ADD), soloCambio.hasPermission(Permissions.CLIENT_CHANGE)))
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
    fun `el permiso de finanzas usa el codename de facturacion del contrato 2_15`() {
        assertEquals("invoicing.view_invoice", Permissions.INVOICING_VIEW)
        assertTrue(user(Permissions.INVOICING_VIEW).hasPermission(Permissions.INVOICING_VIEW))
        assertFalse(user(Permissions.PAYMENT_VIEW).hasPermission(Permissions.INVOICING_VIEW))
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
