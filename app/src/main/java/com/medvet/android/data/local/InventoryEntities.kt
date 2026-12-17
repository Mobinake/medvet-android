package com.medvet.android.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Cache de lectura del modulo de stock (#16).
 *
 * why: el catalogo se lee de Room (funciona sin red) y solo se reemplaza con la respuesta del
 * servidor; las escrituras (alta/edicion de producto y movimientos) son online-only y no pasan por
 * SyncEngine, igual que el cobro de #14.
 *
 * Los importes y cantidades viajan como string con 2 decimales (contrato 2.14): asi el cache
 * conserva exactamente lo que serializo el servidor y no hay drift de float.
 */
@Entity(tableName = "inventory_categories")
data class InventoryCategoryEntity(
    @PrimaryKey val id: Int,
    val name: String,
    val cachedAt: Long = 0L,
)

@Entity(tableName = "inventory_units")
data class InventoryUnitEntity(
    @PrimaryKey val id: Int,
    val name: String,
    val cachedAt: Long = 0L,
)

@Entity(
    tableName = "inventory_products",
    indices = [Index("categoryId"), Index("name"), Index("barcode")],
)
data class ProductEntity(
    @PrimaryKey val id: Int,
    val name: String,
    val categoryId: Int,
    val categoryName: String = "",
    val unitId: Int,
    val unitName: String = "",
    val description: String? = null,
    val costPrice: String = "0.00",
    val salePrice: String = "0.00",
    val stockQuantity: String = "0.00",
    val minStock: String = "0.00",
    val barcode: String? = null,
    val isMedication: Boolean = false,
    val active: Boolean = true,
    val createdAt: String = "",
    val updatedAt: String = "",
    val cachedAt: Long = 0L,
)

@Entity(
    tableName = "inventory_batches",
    indices = [Index("productId"), Index("expiryDate")],
    foreignKeys = [
        ForeignKey(
            entity = ProductEntity::class,
            parentColumns = ["id"],
            childColumns = ["productId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class StockBatchEntity(
    @PrimaryKey val id: Int,
    val productId: Int,
    val lotNumber: String,
    val expiryDate: String? = null,
    val quantity: String = "0.00",
    val createdAt: String = "",
    val isExpired: Boolean = false,
    val cachedAt: Long = 0L,
)

/** Ultimos 50 movimientos del detalle; el servidor ya los devuelve ordenados por fecha desc. */
@Entity(
    tableName = "inventory_movements",
    indices = [Index("productId"), Index("date")],
    foreignKeys = [
        ForeignKey(
            entity = ProductEntity::class,
            parentColumns = ["id"],
            childColumns = ["productId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class StockMovementEntity(
    @PrimaryKey val id: Int,
    val productId: Int,
    val quantity: String,
    val movementType: String,
    val reference: String? = null,
    val note: String? = null,
    val date: String = "",
    val userId: Int? = null,
    val stockAfter: String? = null,
    val cachedAt: Long = 0L,
)

/** Fila de la pantalla de alertas: lote por vencer (o vencido) con el nombre del producto. */
data class ExpiringBatchRow(
    val batchId: Int,
    val productId: Int,
    val productName: String,
    val lotNumber: String,
    val expiryDate: String,
    val quantity: String,
)

/**
 * Reglas de stock compartidas por repositorio, ViewModels y pantallas.
 *
 * why: el badge de bajo minimo y el vencimiento a 30 dias tienen que coincidir con
 * `/inventory/alerts`; tenerlas en un solo lugar evita que la UI y el refresco discrepen — #16
 */
object StockRules {
    const val EXPIRING_DAYS = 30L
    const val DETAIL_MOVEMENTS = 50

    fun parseQuantity(value: String?): java.math.BigDecimal =
        value?.trim()?.replace(',', '.')?.toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO

    fun formatQuantity(value: java.math.BigDecimal): String =
        value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()

    /** Bajo minimo = stock estrictamente menor al minimo, con el producto activo (server). */
    fun isLowStock(stockQuantity: String?, minStock: String?, active: Boolean = true): Boolean {
        if (!active) return false
        return parseQuantity(stockQuantity) < parseQuantity(minStock)
    }

    /** Dias hasta el vencimiento; negativo si ya vencio (mismo criterio que `days_remaining`). */
    fun daysUntilExpiry(expiryDate: String, today: java.time.LocalDate = java.time.LocalDate.now()): Long =
        runCatching { java.time.LocalDate.parse(expiryDate) }
            .map { java.time.temporal.ChronoUnit.DAYS.between(today, it) }
            .getOrDefault(Long.MAX_VALUE)

    fun isExpiring(expiryDate: String?, today: java.time.LocalDate = java.time.LocalDate.now()): Boolean {
        val date = expiryDate?.takeIf { it.isNotBlank() } ?: return false
        return daysUntilExpiry(date, today) < EXPIRING_DAYS
    }

    const val INICIAL_LOT = "INICIAL-SIN-LOTE"

    /** Orden FIFO del servidor: primero lotes reales, vencimiento mas cercano y mas viejo antes. */
    fun fifoFirst(batches: List<StockBatchEntity>): StockBatchEntity? = batches.minWithOrNull(
        compareBy<StockBatchEntity>(
            { it.lotNumber == INICIAL_LOT },
            { it.expiryDate.isNullOrBlank() },
            { it.expiryDate.orEmpty() },
            { it.createdAt },
            { it.id },
        ),
    )
}
