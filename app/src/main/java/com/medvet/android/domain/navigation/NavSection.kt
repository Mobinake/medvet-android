package com.medvet.android.domain.navigation

import androidx.annotation.StringRes
import com.medvet.android.R
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole

private val SEARCH_PERMISSIONS: Set<String> = setOf(
    Permissions.CLIENT_VIEW,
    Permissions.ANIMAL_VIEW,
    Permissions.APPOINTMENT_VIEW,
)

enum class NavSection(
    @StringRes val labelRes: Int,
    val permissions: Set<String> = emptySet(),
    val excludedRoles: Set<UserRole> = emptySet(),
) {
    HOME(R.string.nav_home),
    SEARCH(R.string.nav_search, SEARCH_PERMISSIONS),
    CLIENTS(R.string.nav_clients, setOf(Permissions.CLIENT_VIEW)),
    ANIMALS(R.string.nav_animals, setOf(Permissions.ANIMAL_VIEW)),
    AGENDA(R.string.nav_agenda, setOf(Permissions.APPOINTMENT_VIEW)),
    // why: el backend permite /reminders/whatsapp a cualquier rol con client.view_client y
    // filtra refuerzos e impagos segun los permisos del rol — #113
    REMINDERS(R.string.nav_reminders, setOf(Permissions.CLIENT_VIEW)),
    // why: el cobro es online-only y lo habilita el permiso del registro de cobros; facturacion y
    // reportes no son secciones del menu, las series se gestionan desde Ajustes — #14
    PAYMENTS(R.string.nav_payments, setOf(Permissions.PAYMENT_VIEW)),
    // why: el catalogo de stock es de lectura offline (Room) pero las escrituras son online-only;
    // la seccion se gatea con el permiso de lectura de productos — #16
    STOCK(R.string.nav_stock, setOf(Permissions.INVENTORY_VIEW)),
    USERS(R.string.nav_users, setOf(Permissions.USER_VIEW)),
    SETTINGS(R.string.nav_settings),
    HELP(R.string.nav_help),
    PROFILE(R.string.nav_profile),
    ;

    fun isVisibleFor(user: UserAccount): Boolean {
        if (user.role in excludedRoles) return false
        return permissions.isEmpty() || permissions.any { user.hasPermission(it) }
    }
}

fun visibleSections(user: UserAccount?): List<NavSection> {
    if (user == null) return emptyList()
    return NavSection.entries.filter { it.isVisibleFor(user) }
}
