package com.medvet.android

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.core.platform.withAppLanguage
import com.medvet.android.core.session.SessionState
import com.medvet.android.feature.auth.LoginScreen
import com.medvet.android.feature.shell.MainShell
import com.medvet.android.ui.SessionViewModel
import com.medvet.android.ui.theme.MedVetTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.withAppLanguage())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MedVetTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MedVetRoot()
                }
            }
        }
    }
}

@Composable
private fun MedVetRoot(viewModel: SessionViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    when (val session = state) {
        is SessionState.Loading -> LoadingScreen()
        is SessionState.LoggedOut -> LoginScreen()
        is SessionState.LoggedIn -> MainShell(user = session.user)
    }
}

@Composable
private fun LoadingScreen() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}
