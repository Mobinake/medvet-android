package com.medvet.android.core.sync

import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ventana de sincronizacion de la agenda.
 *
 * why: el pull de citas se limitaba a la semana de `LocalDate.now()`; si el usuario mira otra
 * semana (o vuelve del fin de semana) la agenda quedaba vacia hasta navegar otra vez — #48.
 * La UI informa la fecha visible y el margen que quiere mantener sincronizado.
 */
@Singleton
class SyncWindow @Inject constructor() {
    @Volatile
    var visibleDate: LocalDate? = null
        private set

    /** Dias extra antes/despues de la semana visible que tambien se sincronizan. */
    @Volatile
    var marginDays: Long = DEFAULT_MARGIN_DAYS

    fun setVisibleDate(date: LocalDate) {
        visibleDate = date
    }

    fun setMargin(days: Long) {
        marginDays = days.coerceIn(0L, MAX_MARGIN_DAYS)
    }

    companion object {
        const val DEFAULT_MARGIN_DAYS = 7L
        const val MAX_MARGIN_DAYS = 56L
    }
}
