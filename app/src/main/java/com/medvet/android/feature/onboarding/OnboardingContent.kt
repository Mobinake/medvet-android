package com.medvet.android.feature.onboarding

import androidx.annotation.StringRes
import com.medvet.android.R
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole

enum class RoleCapability(@StringRes val labelRes: Int) {
    APPOINTMENTS(R.string.onboarding_capability_appointments),
    CLIENTS(R.string.onboarding_capability_clients),
    ANIMALS(R.string.onboarding_capability_animals),
    CLINICAL_HISTORY(R.string.onboarding_capability_clinical),
    PAYMENTS(R.string.onboarding_capability_payments),
    STOCK(R.string.onboarding_capability_stock),
    USERS(R.string.onboarding_capability_users),
}

fun capabilitiesFor(user: UserAccount): List<RoleCapability> = buildList {
    if (user.hasPermission(Permissions.APPOINTMENT_VIEW)) add(RoleCapability.APPOINTMENTS)
    if (user.hasPermission(Permissions.CLIENT_VIEW)) add(RoleCapability.CLIENTS)
    if (user.hasPermission(Permissions.ANIMAL_VIEW)) add(RoleCapability.ANIMALS)
    if (Permissions.CLINICAL_VIEW.any { user.hasPermission(it) }) add(RoleCapability.CLINICAL_HISTORY)
    if (user.hasPermission(Permissions.PAYMENT_VIEW)) add(RoleCapability.PAYMENTS)
    if (user.hasPermission(Permissions.INVENTORY_VIEW)) add(RoleCapability.STOCK)
    if (user.hasPermission(Permissions.USER_VIEW)) add(RoleCapability.USERS)
}

@StringRes
fun roleSummaryRes(role: UserRole?): Int = when (role) {
    UserRole.ADMIN -> R.string.onboarding_role_admin_summary
    UserRole.ADMINISTRACION -> R.string.onboarding_role_administracion_summary
    UserRole.VETERINARIO -> R.string.onboarding_role_veterinario_summary
    UserRole.RECEPCION -> R.string.onboarding_role_recepcion_summary
    null -> R.string.onboarding_role_default_summary
}
