package com.medvet.android.feature.animals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgeLabelTest {
    @Test
    fun `sin fecha devuelve null`() {
        assertNull(ageLabel(null))
    }

    @Test
    fun `fecha invalida no explota`() {
        assertNull(ageLabel("no-es-fecha"))
    }

    @Test
    fun `calcula anios y meses`() {
        val haceDosAnios = java.time.LocalDate.now().minusYears(2).minusMonths(3).toString()
        val label = ageLabel(haceDosAnios)
        assertEquals("2a 3m", label)
    }
}
