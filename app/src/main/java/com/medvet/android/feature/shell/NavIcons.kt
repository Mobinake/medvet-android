package com.medvet.android.feature.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.outlined.List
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
import androidx.compose.material.icons.outlined.AccountBox
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.ui.graphics.vector.ImageVector
import com.medvet.android.domain.navigation.NavSection

fun NavSection.icon(selected: Boolean = true): ImageVector = when (this) {
    NavSection.HOME -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
    NavSection.SEARCH -> if (selected) Icons.Filled.Search else Icons.Outlined.Search
    NavSection.CLIENTS -> if (selected) Icons.Filled.Person else Icons.Outlined.Person
    NavSection.ANIMALS -> if (selected) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder
    NavSection.AGENDA -> if (selected) Icons.Filled.DateRange else Icons.Outlined.DateRange
    NavSection.REMINDERS -> if (selected) Icons.Filled.Notifications else Icons.Outlined.Notifications
    NavSection.PAYMENTS -> if (selected) Icons.Filled.ShoppingCart else Icons.Outlined.ShoppingCart
    NavSection.DOCUMENTS -> if (selected) Icons.Filled.Description else Icons.Outlined.Description
    NavSection.FINANCE -> if (selected) Icons.Filled.BarChart else Icons.Outlined.BarChart
    NavSection.STOCK -> if (selected) Icons.AutoMirrored.Filled.List else Icons.AutoMirrored.Outlined.List
    NavSection.USERS -> if (selected) Icons.Filled.AccountBox else Icons.Outlined.AccountBox
    NavSection.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
    NavSection.HELP -> if (selected) Icons.Filled.Info else Icons.Outlined.Info
    NavSection.PROFILE -> if (selected) Icons.Filled.AccountCircle else Icons.Outlined.AccountCircle
}
