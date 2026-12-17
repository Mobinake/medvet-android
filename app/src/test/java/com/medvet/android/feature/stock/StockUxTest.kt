package com.medvet.android.feature.stock

import com.medvet.android.data.local.StockRules
import com.medvet.android.data.repository.MovementRules
import com.medvet.android.data.repository.MovementType
import com.medvet.android.data.repository.PaymentMath
import com.medvet.android.feature.settings.isInvoiceSerieExpired
import com.medvet.android.testing.batchEntity
import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StockUxTest {
    @Test
    fun `el precio de venta se formatea en guaranies con separador de miles`() {
        assertEquals("₲ 1.500.000", PaymentMath.formatGuaranies(BigDecimal("1500000.00")))
        assertEquals("₲ 1.500.000", stockPriceLabel("1500000.00"))
        assertEquals("₲ 15.000", stockPriceLabel("15000.00"))
        assertEquals("₲ 0", stockPriceLabel(null))
    }

    @Test
    fun `el primer lote FIFO es el real con vencimiento mas cercano`() {
        val batches = listOf(
            batchEntity(id = 1, lotNumber = StockRules.INICIAL_LOT, expiryDate = null, quantity = "5.00"),
            batchEntity(id = 2, lotNumber = "L-SIN-FECHA", expiryDate = null, quantity = "5.00"),
            batchEntity(id = 3, lotNumber = "L-TARDE", expiryDate = "2027-06-01", quantity = "5.00"),
            batchEntity(id = 4, lotNumber = "L-PRONTO", expiryDate = "2027-01-15", quantity = "5.00"),
        )

        assertEquals(4, StockRules.fifoFirst(batches)?.id)
        assertNull(StockRules.fifoFirst(emptyList()))
    }

    @Test
    fun `la previsualizacion suma entradas y resta salidas`() {
        val current = BigDecimal("10.00")

        assertEquals(
            BigDecimal("12.50"),
            MovementRules.resultingStock(current, MovementType.ENTRY, BigDecimal("2.50")),
        )
        assertEquals(
            BigDecimal("6.00"),
            MovementRules.resultingStock(current, MovementType.SALE, BigDecimal("4")),
        )
        assertEquals(
            BigDecimal("7.00"),
            MovementRules.resultingStock(current, MovementType.ADJUSTMENT, BigDecimal("-3")),
        )
    }

    @Test
    fun `un lote vence dentro de los 30 dias pero otro no`() {
        val today = LocalDate.parse("2026-12-11")

        assertTrue(StockRules.isExpiring(batchEntity(expiryDate = "2027-01-05").expiryDate, today))
        assertFalse(StockRules.isExpiring(batchEntity(expiryDate = "2027-03-01").expiryDate, today))
    }

    @Test
    fun `un timbrado vencido se detecta solo si la vigencia ya paso`() {
        val today = LocalDate.parse("2026-12-17")

        assertTrue(isInvoiceSerieExpired("2026-12-16", today))
        assertFalse(isInvoiceSerieExpired("2026-12-17", today))
        assertFalse(isInvoiceSerieExpired("2026-12-18", today))
        assertFalse(isInvoiceSerieExpired("fecha-invalida", today))
    }
}
