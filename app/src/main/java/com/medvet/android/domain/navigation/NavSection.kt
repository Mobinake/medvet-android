package com.medvet.android.domain.navigation

import androidx.annotation.StringRes
import com.medvet.android.R
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount

enum class NavSection(@StringRes val labelRes: Int, val permission: String?) {
    HOME(R.string.nav_home, null),
    USERS(R.string.nav_users, Permissions.USER_VIEW),
    SETTINGS(R.string.nav_settings, null),
    PROFILE(R.string.nav_profile, null),
}

fun visibleSections(user: UserAccount?): List<NavSection> {
    if (user == null) return emptyList()
    return NavSection.entries.filter { user.hasPermission(it.permission) }
}
