package com.medvet.android

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.core.notifications.LocalNotifier
import com.medvet.android.core.platform.withAppLanguage
import com.medvet.android.core.session.SessionState
import com.medvet.android.feature.auth.LoginScreen
import com.medvet.android.feature.auth.SignupScreen
import com.medvet.android.feature.shell.MainShell
import com.medvet.android.ui.SessionViewModel
import com.medvet.android.ui.theme.MedVetTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private var destination by mutableStateOf<String?>(null)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.withAppLanguage())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        destination = intent?.getStringExtra(LocalNotifier.EXTRA_DESTINATION)
        enableEdgeToEdge()
        setContent {
            val darkTheme = isSystemInDarkTheme()
            // why: actualiza iconos y scrim de barras del sistema de forma reactiva al tema claro/oscuro — #226
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(DARK_SCRIM)
                    } else {
                        SystemBarStyle.light(LIGHT_SCRIM, DARK_SCRIM)
                    },
                )
                onDispose {}
            }
            MedVetTheme(darkTheme = darkTheme) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MedVetRoot(
                        destination = destination,
                        onDestinationConsumed = { destination = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        destination = intent.getStringExtra(LocalNotifier.EXTRA_DESTINATION)
    }
}

@Composable
private fun MedVetRoot(
    destination: String?,
    onDestinationConsumed: () -> Unit,
    viewModel: SessionViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showSignup by rememberSaveable { mutableStateOf(false) }
    when (val session = state) {
        is SessionState.Loading -> LoadingScreen()
        is SessionState.LoggedOut -> if (showSignup) {
            SignupScreen(onBack = { showSignup = false })
        } else {
            LoginScreen(onSignupClick = { showSignup = true })
        }
        is SessionState.LoggedIn -> MainShell(
            user = session.user,
            initialDestination = destination,
            onDestinationConsumed = onDestinationConsumed,
        )
    }
}

@Composable
private fun LoadingScreen() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

private val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
