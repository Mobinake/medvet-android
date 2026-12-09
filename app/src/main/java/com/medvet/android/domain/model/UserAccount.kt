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
        return permission in permissions
    }
}

object Permissions {
    const val USER_VIEW = "custom_user.view_user"
    const val USER_ADD = "custom_user.add_user"
    const val USER_CHANGE = "custom_user.change_user"
    const val CONFIG_CLINIC_CHANGE = "configuration.change_page"
}
