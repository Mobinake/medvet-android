package com.medvet.android.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.compositionLocalOf

/**
 * Provides the root [SnackbarHostState] owned by `MainShell`'s `Scaffold`.
 *
 * Defaults to `null` so previews and isolated tests render safely without requiring a shell.
 */
val LocalSnackbarHostState = compositionLocalOf<SnackbarHostState?> { null }
