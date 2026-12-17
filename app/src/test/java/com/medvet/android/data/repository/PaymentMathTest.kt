package com.medvet.android.data.repository

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Aritmetica pura del cobro: cuotas 1..6 y limites de descuento/recargo (#14). */
class PaymentMathTest {
    @Test
    fun `una cuota devuelve el total exacto`() {
        assertEquals(listOf("100000.00"), PaymentMath.installmentValues(BigDecimal("100000"), 1))
    }

    @Test
    fun `tres cuotas de cien ponen el residuo en la ultima`() {
        val values = PaymentMath.installmentValues(BigDecimal("100.00"), 3)

        assertEquals(listOf("33.33", "33.33", "33.34"), values)
        assertEquals(BigDecimal("100.00"), values.sumOf { BigDecimal(it) })
    }

    @Test
    fun `seis cuotas suman exactamente el total aunque no sea divisible`() {
        val values = PaymentMath.installmentValues(BigDecimal("1000.00"), 6)

        assertEquals(6, values.size)
        assertEquals(listOf("166.67", "166.67", "166.67", "166.67", "166.67", "166.65"), values)
        assertEquals(BigDecimal("1000.00"), values.sumOf { BigDecimal(it) })
    }

    @Test
    fun `centavos chicos tambien cierran contra el total`() {
        val values = PaymentMath.installmentValues(BigDecimal("0.10"), 4)

        assertEquals(listOf("0.03", "0.03", "0.03", "0.01"), values)
        assertEquals(BigDecimal("0.10"), values.sumOf { BigDecimal(it) })
    }

    @Test
    fun `una cuota regular que no deja lugar a las restantes se trunca`() {
        // 0.03 / 6 = 0.005: con HALF_UP la cuota seria 0.01 y la ultima quedaria en -0.02
        val values = PaymentMath.installmentValues(BigDecimal("0.03"), 6)

        assertEquals(listOf("0.00", "0.00", "0.00", "0.00", "0.00", "0.03"), values)
        assertEquals(BigDecimal("0.03"), values.sumOf { BigDecimal(it) })
    }

    @Test
    fun `el truncado de la cuota regular deja el residuo en la ultima`() {
        // mismo fallback que `installment_value` de billing.py: 0.09 / 6 = 0.015 -> 0.01 truncado
        val values = PaymentMath.installmentValues(BigDecimal("0.09"), 6)

        assertEquals(listOf("0.01", "0.01", "0.01", "0.01", "0.01", "0.04"), values)
        assertEquals(BigDecimal("0.09"), values.sumOf { BigDecimal(it) })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `siete cuotas no es un valor valido`() {
        PaymentMath.installmentValues(BigDecimal("100.00"), 7)
    }

    @Test
    fun `el ajuste nulo no cambia el total`() {
        val total = BigDecimal("100.00")

        assertNull(PaymentMath.adjustmentProblem(total, null))
        assertEquals(BigDecimal("100.00"), PaymentMath.totalFinal(total, null))
    }

    @Test
    fun `el descuento igual al total es valido y deja cero`() {
        val total = BigDecimal("100.00")

        assertNull(PaymentMath.adjustmentProblem(total, BigDecimal("-100.00")))
        assertEquals(BigDecimal("0.00"), PaymentMath.totalFinal(total, BigDecimal("-100.00")))
    }

    @Test
    fun `el descuento mayor al total se rechaza`() {
        val problem = PaymentMath.adjustmentProblem(BigDecimal("100.00"), BigDecimal("-100.01"))

        assertEquals(AdjustmentProblem.EXCEEDS_TOTAL, problem)
    }

    @Test
    fun `el recargo mayor al total tambien se rechaza`() {
        val problem = PaymentMath.adjustmentProblem(BigDecimal("100.00"), BigDecimal("100.01"))

        assertEquals(AdjustmentProblem.EXCEEDS_TOTAL, problem)
    }

    @Test
    fun `un total negativo se rechaza como problema propio`() {
        // why: el server valida |ajuste| <= total y total_final >= 0; con total 0 un ajuste
        // negativo choca primero con el limite absoluto — #14
        assertEquals(
            AdjustmentProblem.EXCEEDS_TOTAL,
            PaymentMath.adjustmentProblem(BigDecimal("0.00"), BigDecimal("-0.01")),
        )
    }

    @Test
    fun `el recargo suma al total final`() {
        assertEquals(
            BigDecimal("150.50"),
            PaymentMath.totalFinal(BigDecimal("100.00"), BigDecimal("50.50")),
        )
    }

    @Test
    fun `los montos de pantalla se formatean en guaranies con punto de miles`() {
        assertEquals("₲ 1.500.000", PaymentMath.formatGs(BigDecimal("1500000.00")))
        assertEquals("₲ 0", PaymentMath.formatGs(BigDecimal("0")))
        assertEquals("₲ 950", PaymentMath.formatGs(BigDecimal("950.00")))
        assertEquals("₲ 50.000", PaymentMath.formatGs("50000.00"))
    }

    @Test
    fun `los decimales reales se muestran con coma y los centavos en cero se omiten`() {
        assertEquals("₲ 1.500.000,50", PaymentMath.formatGs(BigDecimal("1500000.50")))
        assertEquals("₲ 1.234.567,89", PaymentMath.formatGs(BigDecimal("1234567.89")))
    }

    @Test
    fun `el signo negativo va despues del simbolo`() {
        assertEquals("₲ -5.000", PaymentMath.formatGs(BigDecimal("-5000.00")))
    }

    @Test
    fun `el ajuste escrito a mano acepta coma y dos decimales`() {
        assertEquals(BigDecimal("-15.50"), PaymentMath.parseAdjustment("-15,5"))
        assertEquals(BigDecimal("1000.00"), PaymentMath.parseAdjustment(" 1000 "))
        assertEquals(BigDecimal("1.23"), PaymentMath.parseAdjustment("1.234"))
        assertNull(PaymentMath.parseAdjustment(""))
        assertNull(PaymentMath.parseAdjustment("abc"))
    }
}
