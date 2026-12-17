package com.medvet.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormUiTest {
    @Test
    fun `convierte millis del date picker a fecha iso y vuelve`() {
        val millis = isoDateToEpochMillis("2026-12-09")
        assertEquals(1796774400000L, millis)
        assertEquals("2026-12-09", epochMillisToIsoDate(millis!!))
    }

    @Test
    fun `fecha invalida no produce millis`() {
        assertNull(isoDateToEpochMillis("09/12/2026"))
        assertNull(isoDateToEpochMillis(""))
    }

    @Test
    fun `presets de duracion suman minutos a la hora de inicio`() {
        assertEquals("09:15", addMinutesToTime("09:00", 15))
        assertEquals("09:30", addMinutesToTime("09:00", 30))
        assertEquals("10:00", addMinutesToTime("09:00", 60))
        assertEquals("10:30", addMinutesToTime("09:45", 45))
    }

    @Test
    fun `un preset que cruza la medianoche se rechaza`() {
        assertNull(addMinutesToTime("23:30", 60))
        assertNull(addMinutesToTime("horario-invalido", 15))
    }
}
