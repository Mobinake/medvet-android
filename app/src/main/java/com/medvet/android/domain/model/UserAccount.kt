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
}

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
