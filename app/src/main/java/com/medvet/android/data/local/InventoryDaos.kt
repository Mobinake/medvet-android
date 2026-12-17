package com.medvet.android.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface InventoryDao {
    @Query("SELECT * FROM inventory_categories ORDER BY name")
    fun observeCategories(): Flow<List<InventoryCategoryEntity>>

    @Upsert
    suspend fun upsertCategories(items: List<InventoryCategoryEntity>)

    @Query("DELETE FROM inventory_categories")
    suspend fun clearCategories()

    @Transaction
    suspend fun replaceCategories(items: List<InventoryCategoryEntity>) {
        clearCategories()
        upsertCategories(items)
    }

    @Query("SELECT * FROM inventory_units ORDER BY name")
    fun observeUnits(): Flow<List<InventoryUnitEntity>>

    @Upsert
    suspend fun upsertUnits(items: List<InventoryUnitEntity>)

    @Query("DELETE FROM inventory_units")
    suspend fun clearUnits()

    @Transaction
    suspend fun replaceUnits(items: List<InventoryUnitEntity>) {
        clearUnits()
        upsertUnits(items)
    }

    /**
     * Busqueda del catalogo: nombre o categoria, insensible a mayusculas (LIKE de SQLite lo es
     * para ASCII). Solo productos activos, igual que el default del servidor.
     */
    @Query(
        """
        SELECT * FROM inventory_products
        WHERE active = 1
            AND (:query = '' OR name LIKE '%' || :query || '%' OR categoryName LIKE '%' || :query || '%'
                OR barcode LIKE '%' || :query || '%')
            AND (:categoryId IS NULL OR categoryId = :categoryId)
        ORDER BY name
        """,
    )
    fun observeProducts(query: String, categoryId: Int?): Flow<List<ProductEntity>>

    @Query("SELECT * FROM inventory_products WHERE id = :id")
    fun observeProduct(id: Int): Flow<ProductEntity?>

    @Query("SELECT * FROM inventory_products WHERE id = :id")
    suspend fun product(id: Int): ProductEntity?

    @Query("SELECT * FROM inventory_products WHERE id IN (:ids)")
    suspend fun productsByIds(ids: List<Int>): List<ProductEntity>

    @Upsert
    suspend fun upsertProducts(items: List<ProductEntity>)

    @Query("DELETE FROM inventory_products WHERE id IN (:ids)")
    suspend fun deleteProducts(ids: List<Int>)

    /** Solo se cachean las alertas de stock bajo; la fila completa llega con el catalogo. */
    @Query("UPDATE inventory_products SET stockQuantity = :stockQuantity, minStock = :minStock WHERE id = :id")
    suspend fun updateStockSnapshot(id: Int, stockQuantity: String, minStock: String)

    @Query("UPDATE inventory_products SET stockQuantity = :stockQuantity WHERE id = :id")
    suspend fun updateStock(id: Int, stockQuantity: String)

    /**
     * why: el listado del servidor es siempre `active=true`; marcar todo como inactivo antes de
     * upsertear hace que un producto dado de baja en otro dispositivo desaparezca del catalogo sin
     * borrar la fila (y sin arrastrar lotes/movimientos por CASCADE) — #16
     */
    @Query("UPDATE inventory_products SET active = 0")
    suspend fun markAllInactive()

    /**
     * why: marcar inactivo y reactivar lo que devolvio el servidor tiene que ser atomico; si no,
     * un observador puede ver el catalogo vacio a mitad del refresco — #16
     */
    @Transaction
    suspend fun replaceActiveCatalog(items: List<ProductEntity>) {
        markAllInactive()
        if (items.isNotEmpty()) upsertProducts(items)
    }

    @Query(
        """
        SELECT * FROM inventory_batches
        WHERE productId = :productId AND CAST(quantity AS REAL) > 0
        ORDER BY CASE WHEN expiryDate IS NULL THEN 1 ELSE 0 END, expiryDate, createdAt, id
        """,
    )
    fun observeBatches(productId: Int): Flow<List<StockBatchEntity>>

    @Upsert
    suspend fun upsertBatches(items: List<StockBatchEntity>)

    /** Actualiza el snapshot de un lote existente sin pisar `createdAt`; 0 filas = no cacheado. */
    @Query(
        "UPDATE inventory_batches SET quantity = :quantity, expiryDate = :expiryDate, " +
            "isExpired = :isExpired WHERE id = :id",
    )
    suspend fun updateBatchSnapshot(
        id: Int,
        quantity: String,
        expiryDate: String?,
        isExpired: Boolean,
    ): Int

    @Query("DELETE FROM inventory_batches WHERE productId = :productId")
    suspend fun clearBatches(productId: Int)

    /**
     * why: `/inventory/alerts` es el snapshot completo de lotes por vencer con stock; un lote
     * cacheado que ya no viene ahi esta agotado o se elimino en otro dispositivo y seguiria
     * apareciendo en "Vencen en menos de 30 dias" — #76
     */
    @Query("DELETE FROM inventory_batches WHERE expiryDate IS NOT NULL AND expiryDate < :limit")
    suspend fun deleteExpiringBatches(limit: String)

    /** Igual que [deleteExpiringBatches] conservando los lotes que si devolvio el snapshot. */
    @Query(
        "DELETE FROM inventory_batches WHERE expiryDate IS NOT NULL AND expiryDate < :limit " +
            "AND id NOT IN (:keepIds)",
    )
    suspend fun deleteExpiringBatchesNotIn(limit: String, keepIds: List<Int>)

    /** why: la alerta de bajo minimo se deriva del stock cacheado; ver [refreshAlerts] — #76 */
    @Query(
        "SELECT id FROM inventory_products " +
            "WHERE active = 1 AND CAST(stockQuantity AS REAL) < CAST(minStock AS REAL)",
    )
    suspend fun lowStockProductIds(): List<Int>

    @Query(
        """
        SELECT * FROM inventory_movements
        WHERE productId = :productId
        ORDER BY date DESC, id DESC
        LIMIT 50
        """,
    )
    fun observeMovements(productId: Int): Flow<List<StockMovementEntity>>

    @Upsert
    suspend fun upsertMovements(items: List<StockMovementEntity>)

    @Query("DELETE FROM inventory_movements WHERE productId = :productId")
    suspend fun clearMovements(productId: Int)

    @Query(
        """
        SELECT * FROM inventory_products
        WHERE active = 1 AND CAST(stockQuantity AS REAL) < CAST(minStock AS REAL)
        ORDER BY name
        """,
    )
    fun observeLowStock(): Flow<List<ProductEntity>>

    @Query(
        """
        SELECT b.id AS batchId, b.productId AS productId, p.name AS productName,
               b.lotNumber AS lotNumber, b.expiryDate AS expiryDate, b.quantity AS quantity
        FROM inventory_batches b
        JOIN inventory_products p ON p.id = b.productId
        WHERE p.active = 1
            AND CAST(b.quantity AS REAL) > 0
            AND b.expiryDate IS NOT NULL
            AND b.expiryDate < :limit
        ORDER BY b.expiryDate, b.createdAt
        """,
    )
    fun observeExpiringBatches(limit: String): Flow<List<ExpiringBatchRow>>

    /**
     * why: el detalle se arma con tres tablas; sin transaccion Room puede mostrar lotes nuevos con
     * movimientos viejos o dejar filas huerfanas si el proceso muere a mitad — #16
     */
    @Transaction
    suspend fun saveDetail(
        product: ProductEntity,
        batches: List<StockBatchEntity>,
        movements: List<StockMovementEntity>,
    ) {
        upsertProducts(listOf(product))
        clearBatches(product.id)
        if (batches.isNotEmpty()) upsertBatches(batches)
        clearMovements(product.id)
        if (movements.isNotEmpty()) upsertMovements(movements)
    }

    /** Inserta el movimiento recien creado sin pedir de nuevo el detalle (refresco reactivo). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMovement(movement: StockMovementEntity)
}
