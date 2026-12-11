package com.medvet.android.feature.stock

import com.medvet.android.R
import com.medvet.android.data.repository.MovementProblem
import com.medvet.android.data.repository.MovementRules
import com.medvet.android.data.repository.MovementType
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Validacion de signo espejo de `validar_movimiento` del servidor: entrada positiva, salida
 * negativa y ajuste distinto de cero — #16
 */
class StockMovementRulesTest {
    @Test
    fun `una entrada de cero o negativa es invalida`() {
        assertEquals(
            MovementProblem.ENTRY_NOT_POSITIVE,
            MovementRules.problem(MovementType.ENTRY, BigDecimal("0.00")),
        )
        assertEquals(
            MovementProblem.ENTRY_NOT_POSITIVE,
            MovementRules.problem(MovementType.ENTRY, BigDecimal("-1.00")),
        )
        assertNull(MovementRules.problem(MovementType.ENTRY, BigDecimal("0.01")))
    }

    @Test
    fun `una venta o perdida positiva es invalida`() {
        assertEquals(
            MovementProblem.EXIT_NOT_NEGATIVE,
            MovementRules.problem(MovementType.SALE, BigDecimal("2.00")),
        )
        assertEquals(
            MovementProblem.EXIT_NOT_NEGATIVE,
            MovementRules.problem(MovementType.LOSS, BigDecimal("0.00")),
        )
        assertNull(MovementRules.problem(MovementType.SALE, BigDecimal("-2.00")))
        assertNull(MovementRules.problem(MovementType.LOSS, BigDecimal("-2.00")))
    }

    @Test
    fun `un ajuste no puede ser cero pero acepta los dos signos`() {
        assertEquals(
            MovementProblem.ADJUSTMENT_ZERO,
            MovementRules.problem(MovementType.ADJUSTMENT, BigDecimal("0.00")),
        )
        assertNull(MovementRules.problem(MovementType.ADJUSTMENT, BigDecimal("1.50")))
        assertNull(MovementRules.problem(MovementType.ADJUSTMENT, BigDecimal("-1.50")))
    }

    @Test
    fun `la salida se firma negativa aunque el formulario pida cantidad en positivo`() {
        assertEquals(
            BigDecimal("-4.00"),
            MovementRules.signedQuantity(MovementType.SALE, BigDecimal("4")),
        )
        assertEquals(
            BigDecimal("-4.00"),
            MovementRules.signedQuantity(MovementType.LOSS, BigDecimal("4")),
        )
        // why: si el usuario ya escribio el signo, se normaliza igual para no inflar el stock — #16
        assertEquals(
            BigDecimal("-4.00"),
            MovementRules.signedQuantity(MovementType.SALE, BigDecimal("-4")),
        )
    }

    @Test
    fun `la entrada y el ajuste conservan el signo escrito`() {
        assertEquals(
            BigDecimal("4.00"),
            MovementRules.signedQuantity(MovementType.ENTRY, BigDecimal("4")),
        )
        assertEquals(
            BigDecimal("-1.25"),
            MovementRules.signedQuantity(MovementType.ADJUSTMENT, BigDecimal("-1.25")),
        )
    }

    @Test
    fun `la cantidad acepta coma decimal y rechaza texto`() {
        assertEquals(BigDecimal("2.50"), MovementRules.parseQuantity(" 2,5 "))
        assertNull(MovementRules.parseQuantity(""))
        assertNull(MovementRules.parseQuantity("dos"))
    }

    @Test
    fun `cada problema de signo tiene su mensaje`() {
        assertEquals(
            R.string.stock_error_entry_sign,
            movementProblemRes(MovementProblem.ENTRY_NOT_POSITIVE),
        )
        assertEquals(
            R.string.stock_error_exit_sign,
            movementProblemRes(MovementProblem.EXIT_NOT_NEGATIVE),
        )
        assertEquals(
            R.string.stock_error_adjustment_zero,
            movementProblemRes(MovementProblem.ADJUSTMENT_ZERO),
        )
        assertEquals(
            R.string.stock_error_quantity_invalid,
            movementProblemRes(MovementProblem.INVALID_NUMBER),
        )
    }
}
