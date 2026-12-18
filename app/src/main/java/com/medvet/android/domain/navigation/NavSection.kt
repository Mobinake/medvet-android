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

private const val MAX_BOTTOM_DESTINATIONS = 4

enum class NavGroup(@StringRes val labelRes: Int) {
    CLINICAL(R.string.nav_group_clinical),
    MANAGEMENT(R.string.nav_group_management),
    ACCOUNT(R.string.nav_group_account),
}

enum class NavSection(
    @StringRes val labelRes: Int,
    val group: NavGroup,
    val permissions: Set<String> = emptySet(),
    val excludedRoles: Set<UserRole> = emptySet(),
    val bottomBarPriority: Int? = null,
) {
    HOME(R.string.nav_home, NavGroup.CLINICAL, bottomBarPriority = 0),
    SEARCH(R.string.nav_search, NavGroup.CLINICAL, SEARCH_PERMISSIONS),
    CLIENTS(
        R.string.nav_clients,
        NavGroup.CLINICAL,
        setOf(Permissions.CLIENT_VIEW),
        bottomBarPriority = 2,
    ),
    ANIMALS(
        R.string.nav_animals,
        NavGroup.CLINICAL,
        setOf(Permissions.ANIMAL_VIEW),
        bottomBarPriority = 3,
    ),
    AGENDA(
        R.string.nav_agenda,
        NavGroup.CLINICAL,
        setOf(Permissions.APPOINTMENT_VIEW),
        bottomBarPriority = 1,
    ),
    // why: el backend permite /reminders/whatsapp a cualquier rol con client.view_client y
    // filtra refuerzos e impagos segun los permisos del rol — #113
    REMINDERS(R.string.nav_reminders, NavGroup.CLINICAL, setOf(Permissions.CLIENT_VIEW)),
    // why: el cobro es online-only y lo habilita el permiso del registro de cobros; facturacion y
    // reportes no son secciones del menu, las series se gestionan desde Ajustes — #14
    PAYMENTS(
        R.string.nav_payments,
        NavGroup.MANAGEMENT,
        setOf(Permissions.PAYMENT_VIEW),
        bottomBarPriority = 4,
    ),
    // why: el repositorio documental es online-only y lo habilita cualquiera de los permisos de
    // lectura de documentos (animal/cliente) o de configuración documental — #146
    DOCUMENTS(
        R.string.nav_documents,
        NavGroup.MANAGEMENT,
        setOf(
            Permissions.ANIMAL_VIEW,
            Permissions.CLIENT_VIEW,
            Permissions.CONFIG_VIEW_DOCUMENT,
        ),
    ),
    // why: las finanzas anuales exigen `invoicing.view_invoice`, permiso que en la matriz RBAC
    // solo tienen admin y administracion — #145
    FINANCE(
        R.string.nav_finance,
        NavGroup.MANAGEMENT,
        setOf(Permissions.INVOICING_VIEW),
    ),
    // why: el catalogo de stock es de lectura offline (Room) pero las escrituras son online-only;
    // la seccion se gatea con el permiso de lectura de productos — #16
    STOCK(
        R.string.nav_stock,
        NavGroup.MANAGEMENT,
        setOf(Permissions.INVENTORY_VIEW),
        bottomBarPriority = 5,
    ),
    USERS(R.string.nav_users, NavGroup.MANAGEMENT, setOf(Permissions.USER_VIEW)),
    SETTINGS(R.string.nav_settings, NavGroup.ACCOUNT),
    HELP(R.string.nav_help, NavGroup.ACCOUNT),
    PROFILE(R.string.nav_profile, NavGroup.ACCOUNT),
    ;

    fun isVisibleFor(user: UserAccount): Boolean {
        if (user.role in excludedRoles) return false
        return permissions.isEmpty() || permissions.any { user.hasPermission(it) }
    }
}

data class NavGroupEntries(val group: NavGroup, val sections: List<NavSection>)

fun visibleSections(user: UserAccount?): List<NavSection> {
    if (user == null) return emptyList()
    return NavSection.entries.filter { it.isVisibleFor(user) }
}

fun groupedSections(user: UserAccount?): List<NavGroupEntries> =
    NavGroup.entries.mapNotNull { group ->
        val sections = visibleSections(user).filter { it.group == group }
        if (sections.isEmpty()) null else NavGroupEntries(group, sections)
    }

fun bottomSections(user: UserAccount?): List<NavSection> =
    visibleSections(user)
        .filter { it.bottomBarPriority != null }
        .sortedBy { it.bottomBarPriority }
        .take(MAX_BOTTOM_DESTINATIONS)

fun initialSection(user: UserAccount?): NavSection {
    val visible = visibleSections(user)
    return visible.firstOrNull { it == NavSection.HOME } ?: visible.firstOrNull() ?: NavSection.HOME
}
