package com.medvet.android.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.medvet.android.R
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.ui.label

@Composable
fun ProfileScreen(user: UserAccount, onLogout: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = user.fullName.ifBlank { user.username }, style = MaterialTheme.typography.headlineSmall)
        Text(text = "@${user.username}", style = MaterialTheme.typography.bodyMedium)
        user.email?.let { Text(text = it, style = MaterialTheme.typography.bodyMedium) }
        Text(
            text = "${stringResource(R.string.profile_role)}: ${user.role.label()}",
            style = MaterialTheme.typography.bodyMedium,
        )

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        Button(
            onClick = onLogout,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.profile_logout))
        }
    }
}
