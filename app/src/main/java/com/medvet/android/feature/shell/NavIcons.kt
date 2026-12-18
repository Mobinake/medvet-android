package com.medvet.android.feature.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.ui.graphics.vector.ImageVector
import com.medvet.android.domain.navigation.NavSection

fun NavSection.icon(): ImageVector = when (this) {
    NavSection.HOME -> Icons.Filled.Home
    NavSection.SEARCH -> Icons.Filled.Search
    NavSection.CLIENTS -> Icons.Filled.Person
    NavSection.ANIMALS -> Icons.Filled.Favorite
    NavSection.AGENDA -> Icons.Filled.DateRange
    NavSection.REMINDERS -> Icons.Filled.Notifications
    NavSection.PAYMENTS -> Icons.Filled.ShoppingCart
    NavSection.DOCUMENTS -> Icons.Filled.Description
    NavSection.FINANCE -> Icons.Filled.BarChart
    NavSection.STOCK -> Icons.AutoMirrored.Filled.List
    NavSection.USERS -> Icons.Filled.AccountBox
    NavSection.SETTINGS -> Icons.Filled.Settings
    NavSection.HELP -> Icons.Filled.Info
    NavSection.PROFILE -> Icons.Filled.AccountCircle
}
