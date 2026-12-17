package com.medvet.android.feature.clinical

import com.medvet.android.data.local.ExamNameEntity
import com.medvet.android.data.repository.EXAM_TYPE_ANNEX
import com.medvet.android.data.repository.EXAM_TYPE_COLLECT
import com.medvet.android.data.repository.EXAM_TYPE_REQUEST
import com.medvet.android.data.repository.PaymentMath
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class ExamSubtotalTest {
    private val names = listOf(
        ExamNameEntity("hemograma", 11, "Hemograma", "100000.00", 1),
        ExamNameEntity("bioquimica", 12, "Bioquímica", "50000.00", 1),
        ExamNameEntity("eco", 13, "Ecografía", "0.00", 1),
    )

    @Test
    fun `la toma suma solo los examenes seleccionados`() {
        val total = selectedExamTotal(names, setOf("hemograma", "bioquimica"), EXAM_TYPE_COLLECT)

        assertEquals(BigDecimal("150000.00"), total)
    }

    @Test
    fun `un examen sin precio no cambia el subtotal`() {
        val total = selectedExamTotal(names, setOf("hemograma", "eco"), EXAM_TYPE_COLLECT)

        assertEquals(BigDecimal("100000.00"), total)
    }

    @Test
    fun `sin seleccion el subtotal es cero`() {
        val total = selectedExamTotal(names, emptySet(), EXAM_TYPE_COLLECT)

        assertEquals(BigDecimal("0.00"), total)
    }

    @Test
    fun `pedido y anexo no cobran`() {
        assertEquals(
            BigDecimal("0.00"),
            selectedExamTotal(names, setOf("hemograma", "bioquimica"), EXAM_TYPE_REQUEST),
        )
        assertEquals(
            BigDecimal("0.00"),
            selectedExamTotal(names, setOf("hemograma", "bioquimica"), EXAM_TYPE_ANNEX),
        )
    }

    @Test
    fun `el subtotal se muestra en guaranies con separador de miles`() {
        val total = selectedExamTotal(names, setOf("hemograma", "bioquimica"), EXAM_TYPE_COLLECT)

        assertEquals("₲ 150.000", PaymentMath.formatGs(total))
    }
}
