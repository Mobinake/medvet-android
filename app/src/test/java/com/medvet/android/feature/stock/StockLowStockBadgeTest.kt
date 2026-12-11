package com.medvet.android.feature.stock

import com.medvet.android.data.local.StockRules
import com.medvet.android.testing.productEntity
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Badge de bajo minimo y vencimiento a 30 dias: mismos criterios que `/inventory/alerts` para que
 * el catalogo y la pantalla de alertas no discrepen — #16
 */
class StockLowStockBadgeTest {
    @Test
    fun `el badge aparece solo si el stock es estrictamente menor al minimo`() {
        assertTrue(StockRules.isLowStock("2.99", "3.00"))
        assertFalse("stock igual al minimo no es alerta", StockRules.isLowStock("3.00", "3.00"))
        assertFalse(StockRules.isLowStock("10.00", "3.00"))
    }

    @Test
    fun `un producto inactivo nunca lleva badge`() {
        assertFalse(StockRules.isLowStock("0.00", "5.00", active = false))
    }

    @Test
    fun `cantidades vacias o invalidas cuentan como cero`() {
        assertTrue(StockRules.isLowStock(null, "1.00"))
        assertTrue(StockRules.isLowStock("", "1.00"))
        assertFalse(StockRules.isLowStock("basura", "0.00"))
    }

    @Test
    fun `el contador del catalogo suma solo los productos bajo minimo`() {
        val state = StockCatalogUiState(
            products = listOf(
                productEntity(id = 1, stockQuantity = "1.00", minStock = "3.00"),
                productEntity(id = 2, stockQuantity = "8.00", minStock = "3.00"),
                productEntity(id = 3, stockQuantity = "0.00", minStock = "0.50"),
                productEntity(id = 4, stockQuantity = "0.00", minStock = "1.00", active = false),
            ),
        )

        assertEquals(2, state.lowStockCount)
    }

    @Test
    fun `un lote vence dentro de los proximos 30 dias`() {
        val today = LocalDate.parse("2026-12-11")
        assertEquals(9L, StockRules.daysUntilExpiry("2026-12-20", today))
        assertTrue(StockRules.isExpiring("2026-12-20", today))
        assertTrue("vencido tambien alerta", StockRules.isExpiring("2026-12-01", today))
        assertFalse(StockRules.isExpiring("2027-02-01", today))
        assertFalse("sin fecha nunca vence", StockRules.isExpiring(null, today))
    }

    @Test
    fun `una fecha invalida no rompe el calculo de dias`() {
        assertEquals(Long.MAX_VALUE, StockRules.daysUntilExpiry("no-es-fecha", LocalDate.parse("2026-12-11")))
        assertFalse(StockRules.isExpiring("no-es-fecha", LocalDate.parse("2026-12-11")))
    }
}
