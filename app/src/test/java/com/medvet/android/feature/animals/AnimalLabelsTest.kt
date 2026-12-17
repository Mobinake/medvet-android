package com.medvet.android.feature.animals

import com.medvet.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnimalLabelsTest {
    @Test
    fun `sexo del contrato se mapea a recurso localizado`() {
        assertEquals(R.string.sex_male, sexLabelRes("male"))
        assertEquals(R.string.sex_female, sexLabelRes("female"))
        assertEquals(R.string.sex_female, sexLabelRes(" F "))
    }

    @Test
    fun `pelaje del contrato se mapea a recurso localizado`() {
        assertEquals(R.string.fur_short, furLabelRes("short"))
        assertEquals(R.string.fur_long, furLabelRes("long"))
    }

    @Test
    fun `valores desconocidos o vacios no muestran claves crudas`() {
        assertNull(sexLabelRes(null))
        assertNull(sexLabelRes("otro"))
        assertNull(furLabelRes(null))
        assertNull(furLabelRes("rizado"))
    }
}
