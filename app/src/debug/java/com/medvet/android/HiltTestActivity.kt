package com.medvet.android

import androidx.activity.ComponentActivity
import dagger.hilt.android.AndroidEntryPoint

/**
 * Activity vacía que sirve de host de los tests de Compose con Hilt.
 *
 * why: ActivityScenario sólo puede lanzar actividades declaradas en el APK bajo test (mismo
 * proceso), así que el host vive en el source set debug y no en el APK de test — #18
 */
@AndroidEntryPoint
class HiltTestActivity : ComponentActivity()
