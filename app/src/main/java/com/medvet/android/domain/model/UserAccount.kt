package com.medvet.android.domain.model

enum class UserRole(val wire: String) {
    ADMIN("admin"),
    ADMINISTRACION("administracion"),
    VETERINARIO("veterinario"),
    RECEPCION("recepcion"),
    ;

    companion object {
        fun fromWire(value: String): UserRole? = entries.firstOrNull { it.wire == value }
    }
}

data class UserAccount(
    val id: Int,
    val username: String,
    val email: String?,
    val fullName: String,
    val role: UserRole?,
    val isActive: Boolean,
    val inactiveUsername: String? = null,
    val permissions: Set<String> = emptySet(),
) {
    fun hasPermission(permission: String?): Boolean {
        if (permission == null) return true
        if (role == UserRole.ADMIN) return true
        return permissions.allowsPermission(permission)
    }

    fun canViewBoosters(): Boolean = hasPermission(Permissions.VACCINE_VIEW)

    fun canQuickCreateExamName(): Boolean = hasPermission(Permissions.EXAM_NAME_ADD)

    fun canViewDocuments(): Boolean =
        hasPermission(Permissions.ANIMAL_VIEW) || hasPermission(Permissions.CLIENT_VIEW)

    fun canManageDocuments(): Boolean =
        hasPermission(Permissions.ANIMAL_CHANGE) || hasPermission(Permissions.CLIENT_CHANGE)

    fun canViewTemplates(): Boolean =
        hasPermission(Permissions.CONFIG_VIEW_DOCUMENT) || canViewDocuments()

    fun canManageTemplates(): Boolean =
        hasPermission(Permissions.CONFIG_ADD_DOCUMENT) ||
            hasPermission(Permissions.CONFIG_CHANGE_DOCUMENT) ||
            hasPermission(Permissions.CONFIG_DELETE_DOCUMENT)
}

fun canRetryWrite(canAdd: Boolean, canChange: Boolean): Boolean = canAdd || canChange

/**
 * why: el servidor expone los permisos clinicos en plural (`services.*`) pero versiones viejas
 * mandaban singular (`service.*`); aceptar ambos evita que la UI oculte acciones validas — #48
 */
fun Set<String>.allowsPermission(permission: String): Boolean {
    if (permission in this) return true
    return Permissions.aliasesOf(permission).any { it in this }
}

object Permissions {
    const val USER_VIEW = "custom_user.view_user"
    const val USER_ADD = "custom_user.add_user"
    const val USER_CHANGE = "custom_user.change_user"
    const val CONFIG_CLINIC_CHANGE = "configuration.change_page"
    // why: plantillas documentales usan la app configuration con codenames por modelo — #146
    const val CONFIG_VIEW_DOCUMENT = "configuration.view_document"
    const val CONFIG_ADD_DOCUMENT = "configuration.add_document"
    const val CONFIG_CHANGE_DOCUMENT = "configuration.change_document"
    const val CONFIG_DELETE_DOCUMENT = "configuration.delete_document"
    const val CLIENT_VIEW = "client.view_client"
    const val CLIENT_ADD = "client.add_client"
    const val CLIENT_CHANGE = "client.change_client"
    const val CLIENT_DELETE = "client.delete_client"
    const val ANIMAL_VIEW = "animal.view_animal"
    const val ANIMAL_ADD = "animal.add_animal"
    const val ANIMAL_CHANGE = "animal.change_animal"
    const val ANIMAL_DELETE = "animal.delete_animal"
    const val APPOINTMENT_VIEW = "appointment.view_appointment"
    const val APPOINTMENT_ADD = "appointment.add_appointment"
    const val APPOINTMENT_CHANGE = "appointment.change_appointment"
    const val APPOINTMENT_DELETE = "appointment.delete_appointment"
    const val CONSULTATION_VIEW = "services.view_consultation"
    const val CONSULTATION_ADD = "services.add_consultation"
    const val VACCINE_VIEW = "services.view_vaccine"
    const val VACCINE_ADD = "services.add_vaccine"
    const val EXAM_VIEW = "services.view_exam"
    const val EXAM_ADD = "services.add_exam"
    const val EXAM_NAME_ADD = "services.add_examname"

    // why: cobros y series de facturacion viven en apps del servidor distintas a `services`;
    // el nombre del codename incluye el modelo (`paymentregister`, `invoiceserie`) — #14
    const val PAYMENT_VIEW = "payment.view_paymentregister"
    const val PAYMENT_ADD = "payment.add_paymentregister"
    const val PAYMENT_CHANGE = "payment.change_paymentregister"
    const val PAYMENT_METHOD_VIEW = "payment.view_paymentmethod"
    const val PAYMENT_METHOD_ADD = "payment.add_paymentmethod"
    // why: finanzas anuales exige el permiso de lectura de facturas; en la matriz RBAC solo lo
    // tienen admin y administracion — #145
    const val INVOICING_VIEW = "invoicing.view_invoice"
    const val INVOICE_SERIE_VIEW = "invoicing.view_invoiceserie"
    const val INVOICE_SERIE_ADD = "invoicing.add_invoiceserie"
    const val INVOICE_SERIE_CHANGE = "invoicing.change_invoiceserie"
    const val INVOICE_SERIE_DELETE = "invoicing.delete_invoiceserie"

    // why: el inventario vive en su propia app del servidor (`inventory`), con codenames por
    // modelo (`product`, `stockmovement`) — contrato 2.14, #16
    const val INVENTORY_VIEW = "inventory.view_product"
    const val INVENTORY_ADD = "inventory.add_product"
    const val INVENTORY_CHANGE = "inventory.change_product"
    const val INVENTORY_DELETE = "inventory.delete_product"
    const val INVENTORY_MOVEMENT_ADD = "inventory.add_stockmovement"

    /** Permisos clinicos de lectura: el pull clinico se habilita si el usuario tiene alguno. */
    val CLINICAL_VIEW = setOf(CONSULTATION_VIEW, VACCINE_VIEW, EXAM_VIEW)

    /** Variante historica del mismo permiso (`services.` <-> `service.`). */
    fun aliasesOf(permission: String): List<String> = when {
        permission.startsWith(PREFIX_PLURAL) -> listOf(PREFIX_SINGULAR + permission.removePrefix(PREFIX_PLURAL))
        permission.startsWith(PREFIX_SINGULAR) -> listOf(PREFIX_PLURAL + permission.removePrefix(PREFIX_SINGULAR))
        else -> emptyList()
    }

    private const val PREFIX_PLURAL = "services."
    private const val PREFIX_SINGULAR = "service."
}
