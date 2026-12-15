package com.medvet.android

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import dagger.hilt.android.testing.HiltTestApplication

/**
 * Runner de los tests instrumentados: fuerza [HiltTestApplication] como Application del proceso.
 *
 * why: sin esto el proceso arranca MedVetApp y Hilt no puede inyectar módulos de test — #18
 */
class HiltTestRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader?, className: String?, context: Context?): Application =
        super.newApplication(cl, HiltTestApplication::class.java.name, context)
}
