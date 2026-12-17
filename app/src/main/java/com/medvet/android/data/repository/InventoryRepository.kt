package com.medvet.android.data.repository

import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.local.ExpiringBatchRow
import com.medvet.android.data.local.InventoryCategoryEntity
import com.medvet.android.data.local.InventoryDao
import com.medvet.android.data.local.InventoryUnitEntity
import com.medvet.android.data.local.ProductEntity
import com.medvet.android.data.local.StockBatchEntity
import com.medvet.android.data.local.StockMovementEntity
import com.medvet.android.data.local.StockRules
import com.medvet.android.data.remote.InventoryApi
import com.medvet.android.data.remote.dto.BatchDto
import com.medvet.android.data.remote.dto.InventoryAlertsDto
import com.medvet.android.data.remote.dto.InventoryCategoryDto
import com.medvet.android.data.remote.dto.InventoryUnitDto
import com.medvet.android.data.remote.dto.MovementDto
import com.medvet.android.data.remote.dto.MovementInDto
import com.medvet.android.data.remote.dto.ProductDetailDto
import com.medvet.android.data.remote.dto.ProductDto
import com.medvet.android.data.remote.dto.ProductInDto
import com.medvet.android.data.remote.dto.ProductPatchDto
import com.medvet.android.data.remote.dto.ProductUpdateDto
import com.medvet.android.di.IoDispatcher
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** Tipos de movimiento del contrato 2.14, con el signo que exige el servidor. */
enum class MovementType(val wire: String) {
    ENTRY("entry"),
    SALE("sale"),
    ADJUSTMENT("adjustment"),
    LOSS("loss"),
    ;

    val isEntry: Boolean get() = this == ENTRY
    val isExit: Boolean get() = this == SALE || this == LOSS

    companion object {
        fun fromWire(value: String): MovementType? = entries.firstOrNull { it.wire == value }
    }
}

/** Problemas de signo/cantidad que el servidor rechaza con `422 INVALID_STOCK_MOVEMENT`. */
enum class MovementProblem {
    ENTRY_NOT_POSITIVE,
    EXIT_NOT_NEGATIVE,
    ADJUSTMENT_ZERO,
    INVALID_NUMBER,
}

/**
 * Reglas de signo espejo de `server/app/core/inventory.py::validar_movimiento`:
 * entrada positiva, salida negativa y ajuste distinto de cero — #16
 *
 * why: validar en la app evita un viaje al servidor por un error evidente y deja el mismo mensaje
 * que el contrato; el servidor sigue siendo la autoridad final.
 */
object MovementRules {
    fun problem(type: MovementType, quantity: BigDecimal): MovementProblem? = when (type) {
        MovementType.ENTRY -> if (quantity <= BigDecimal.ZERO) MovementProblem.ENTRY_NOT_POSITIVE else null
        MovementType.SALE, MovementType.LOSS ->
            if (quantity >= BigDecimal.ZERO) MovementProblem.EXIT_NOT_NEGATIVE else null
        MovementType.ADJUSTMENT ->
            if (quantity.signum() == 0) MovementProblem.ADJUSTMENT_ZERO else null
    }

    /**
     * Convierte lo que escribe el usuario en la cantidad firmada del contrato: la salida
     * (venta/perdida) se registra negativa aunque el formulario pida la cantidad en positivo.
     */
    fun signedQuantity(type: MovementType, typed: BigDecimal): BigDecimal = when (type) {
        MovementType.SALE, MovementType.LOSS -> typed.abs().negate()
        MovementType.ENTRY, MovementType.ADJUSTMENT -> typed
    }.setScale(2, RoundingMode.HALF_UP)

    fun parseQuantity(text: String): BigDecimal? {
        val clean = text.trim().replace(',', '.')
        if (clean.isBlank()) return null
        return clean.toBigDecimalOrNull()?.setScale(2, RoundingMode.HALF_UP)
    }

    /** Stock resultante de aplicar la cantidad escrita al stock actual. */
    fun resultingStock(current: BigDecimal, type: MovementType, typed: BigDecimal): BigDecimal =
        current.setScale(2, RoundingMode.HALF_UP).add(signedQuantity(type, typed))
}

/** Alta de producto tal como la escribe el formulario (stock inicial solo en el alta). */
data class ProductDraft(
    val name: String,
    val categoryId: Int,
    val unitId: Int,
    val description: String? = null,
    val costPrice: String = "0.00",
    val salePrice: String = "0.00",
    val stockQuantity: String = "0.00",
    val minStock: String = "0.00",
    val barcode: String? = null,
    val isMedication: Boolean = false,
    val active: Boolean = true,
) {
    fun toInDto(): ProductInDto = ProductInDto(
        name = name.trim(),
        categoryId = categoryId,
        unitId = unitId,
        description = description?.trim()?.takeIf { it.isNotBlank() },
        costPrice = costPrice,
        salePrice = salePrice,
        stockQuantity = stockQuantity,
        minStock = minStock,
        barcode = barcode?.trim()?.takeIf { it.isNotBlank() },
        isMedication = isMedication,
        active = active,
    )

    /**
     * why: el PATCH no incluye `stock_quantity` nunca; el stock solo cambia por movimientos y el
     * servidor responde 422 INVALID_STOCK_MOVEMENT si se intenta — #16
     */
    fun toUpdateDto(): ProductUpdateDto = ProductUpdateDto(
        name = name.trim(),
        categoryId = categoryId,
        unitId = unitId,
        description = description?.trim()?.takeIf { it.isNotBlank() },
        costPrice = costPrice,
        salePrice = salePrice,
        minStock = minStock,
        barcode = barcode?.trim()?.takeIf { it.isNotBlank() },
        isMedication = isMedication,
    )
}

data class MovementDraft(
    val productId: Int,
    val type: MovementType,
    /** Cantidad ya firmada por [MovementRules.signedQuantity]. */
    val quantity: BigDecimal,
    val reference: String? = null,
    val note: String? = null,
    val lotNumber: String? = null,
    val expiryDate: String? = null,
    val idempotencyKey: String = UUID.randomUUID().toString(),
) {
    fun toDto(): MovementInDto = MovementInDto(
        productId = productId,
        quantity = StockRules.formatQuantity(quantity),
        movementType = type.wire,
        reference = reference?.trim()?.takeIf { it.isNotBlank() },
        note = note?.trim()?.takeIf { it.isNotBlank() },
        lotNumber = lotNumber?.trim()?.takeIf { it.isNotBlank() },
        expiryDate = expiryDate?.trim()?.takeIf { it.isNotBlank() },
    )
}

/** Resultado de asegurar en Room los productos referenciados por las alertas del servidor (#76). */
private data class AlertProducts(
    /** Productos cuyo detalle se cacheo en este refresco. */
    val refreshed: Set<Int>,
    /** Productos sin fila padre: escribir sus lotes violaria la FK de `inventory_batches`. */
    val unresolved: Set<Int>,
)

/**
 * Lectura del stock desde Room (SSOT, funciona sin red) y escrituras online-only por API.
 *
 * why: igual que el cobro de #14, el alta/edicion y los movimientos no pasan por SyncEngine ni
 * `/sync/push`. El servidor calcula FIFO, lotes y alertas; encolar un movimiento sin red daria un
 * stock local que el servidor rechazaria despues — #16
 */
@Singleton
class InventoryRepository @Inject constructor(
    private val api: InventoryApi,
    private val dao: InventoryDao,
    @IoDispatcher private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    fun observeProducts(query: String, categoryId: Int?): Flow<List<ProductEntity>> =
        dao.observeProducts(query.trim(), categoryId)

    fun observeCategories(): Flow<List<InventoryCategoryEntity>> = dao.observeCategories()

    fun observeUnits(): Flow<List<InventoryUnitEntity>> = dao.observeUnits()

    fun observeProduct(id: Int): Flow<ProductEntity?> = dao.observeProduct(id)

    fun observeBatches(productId: Int): Flow<List<StockBatchEntity>> = dao.observeBatches(productId)

    fun observeMovements(productId: Int): Flow<List<StockMovementEntity>> =
        dao.observeMovements(productId)

    fun observeLowStock(): Flow<List<ProductEntity>> = dao.observeLowStock()

    fun observeExpiringBatches(limit: String): Flow<List<ExpiringBatchRow>> =
        dao.observeExpiringBatches(limit)

    /**
     * why: el listado del servidor acepta `limit` hasta 500; 200 es el tamano de pagina que ya usaba
     * la app y con el que se recorre `offset` hasta la ultima pagina — #76
     */
    private companion object {
        const val PRODUCTS_PAGE_SIZE = 200
    }

    suspend fun refreshCategories(): Result<Int> = withContext(dispatcher) {
        // why: el fetch y la escritura en Room van dentro del mismo boundary; si `replaceCategories`
        // falla, el refresco es un failure visible y no una excepcion que escape del Result — #16
        runApi {
            val entities = api.inventoryCategories().toCategoryEntities()
            dao.replaceCategories(entities)
            entities.size
        }
    }

    suspend fun refreshUnits(): Result<Int> = withContext(dispatcher) {
        runApi {
            val entities = api.inventoryUnits().toUnitEntities()
            dao.replaceUnits(entities)
            entities.size
        }
    }

    /**
     * Refresca el catalogo activo: marca todo inactivo y reactiva lo que devuelve el servidor, asi
     * una baja hecha en otro dispositivo desaparece sin borrar filas (y sin CASCADE de lotes).
     *
     * why: el listado del servidor esta paginado y `replaceActiveCatalog` da de baja todo lo que no
     * venga en la lista; pedir una sola pagina dejaba inactivos los productos de la segunda en
     * adelante. Se recorren todas las paginas antes de reemplazar el catalogo — #76
     */
    suspend fun refreshProducts(query: String? = null, categoryId: Int? = null): Result<Int> =
        withContext(dispatcher) {
            runApi {
                val entities = fetchAllProducts(query, categoryId).toProductEntities()
                dao.replaceActiveCatalog(entities)
                entities.size
            }
        }

    /** Recorre `limit`/`offset` hasta la ultima pagina y deduplica por id (el orden es del server). */
    private suspend fun fetchAllProducts(query: String?, categoryId: Int?): List<ProductDto> {
        val collected = LinkedHashMap<Int, ProductDto>()
        val seen = mutableSetOf<Int>()
        var offset = 0
        while (true) {
            val page = api.inventoryProducts(
                query = query,
                active = true,
                categoryId = categoryId,
                limit = PRODUCTS_PAGE_SIZE,
                offset = offset,
            )
            val nuevos = page.filterNot { it.id in seen }
            seen += nuevos.map { it.id }
            nuevos.forEach { collected[it.id] = it }
            if (page.size < PRODUCTS_PAGE_SIZE) break
            // why: si el servidor ignorara `offset` y repitiera la misma pagina, cortar evita un
            // recorrido infinito — #76
            if (nuevos.isEmpty()) break
            offset += page.size
        }
        return collected.values.toList()
    }

    suspend fun refreshProductDetail(id: Int): Result<ProductDetailDto> = withContext(dispatcher) {
        runApi {
            val dto = api.productDetail(id)
            cacheDetail(dto)
            dto
        }
    }

    /**
     * Alertas del servidor. Se cachean como snapshot: el stock de los productos ya cacheados y los
     * lotes por vencer; la pantalla siempre lee de Room para poder abrirse sin red.
     *
     * why: `StockBatchEntity` tiene FK a `inventory_products`, asi que un lote por vencer de un
     * producto que todavia no estaba cacheado hacia fallar el upsert con `SQLiteConstraintException`
     * y la pantalla quedaba vacia. Antes de escribir sus lotes se cachea el detalle del producto que
     * falta — #76
     *
     * why: el snapshot tambien tiene que limpiar lo obsoleto; un lote agotado o eliminado en otro
     * dispositivo ya no viene en `/alerts`, y un producto que dejo de estar bajo minimo tampoco,
     * pero las filas cacheadas seguirian mostrandose en la pantalla — #76
     */
    suspend fun refreshAlerts(): Result<InventoryAlertsDto> = withContext(dispatcher) {
        runApi {
            val dto = api.inventoryAlerts()
            val expiring = dto.allExpiring()
            // why: `updateStockSnapshot` solo actualiza filas existentes (0 filas => el producto se
            // cae de la pantalla); los productos de `low_stock` tambien se cachean antes del
            // snapshot para que un bajo minimo nuevo, sin lote por vencer, quede visible — #94
            val alertProducts = cacheAlertProducts(
                (expiring.map { it.productId } + dto.lowStock.map { it.productId }).distinct(),
            )
            refreshReplenishedLowStock(dto, alertProducts.refreshed)
            // why: el producto recien cacheado desde el detalle ya trae el stock fresco del servidor;
            // pisarlo con el valor del snapshot de alertas solo puede atrasarlo — #76
            dto.lowStock
                .filterNot { it.productId in alertProducts.refreshed }
                .forEach { row ->
                    dao.updateStockSnapshot(row.productId, row.stockQuantity, row.minStock)
                }
            // why: si el lote ya esta cacheado se actualiza el snapshot sin pisar `createdAt`; si no,
            // se inserta con los datos de la alerta y el detalle lo completa despues — #16
            expiring.filterNot { it.productId in alertProducts.unresolved }.forEach { row ->
                val entity = row.toBatchEntity()
                val updated = dao.updateBatchSnapshot(
                    id = entity.id,
                    quantity = entity.quantity,
                    expiryDate = entity.expiryDate,
                    isExpired = entity.isExpired,
                )
                if (updated == 0) dao.upsertBatches(listOf(entity))
            }
            pruneStaleExpiringBatches(expiring.map { it.batchId })
            dto
        }
    }

    /**
     * Asegura la fila padre de los lotes de la alerta: sin producto cacheado el `upsert` de
     * `inventory_batches` viola la FK. El detalle trae ademas los lotes reales del producto, mejor
     * que el recorte de 30 dias del snapshot.
     */
    private suspend fun cacheAlertProducts(productIds: Collection<Int>): AlertProducts {
        if (productIds.isEmpty()) return AlertProducts(emptySet(), emptySet())
        val cachedIds = dao.productsByIds(productIds.toList()).map { it.id }.toSet()
        val refreshed = mutableSetOf<Int>()
        val unresolved = mutableSetOf<Int>()
        productIds.filterNot { it in cachedIds }.forEach { productId ->
            try {
                cacheDetail(api.productDetail(productId))
                refreshed += productId
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                // why: sin fila padre no se puede escribir el lote; se saltea ese producto en vez
                // de perder el resto de las alertas por un detalle que fallo — #76
                unresolved += productId
            }
        }
        return AlertProducts(refreshed, unresolved)
    }

    /**
     * why: la pantalla de bajo minimo se deriva del stock cacheado; si el stock se repuso en otro
     * dispositivo el producto ya no viene en `low_stock` y su fila vieja seguiria marcada. Se
     * refresca solo la diferencia, no todo el catalogo — #76
     */
    private suspend fun refreshReplenishedLowStock(
        dto: InventoryAlertsDto,
        alreadyRefreshed: Set<Int>,
    ) {
        val serverLowIds = dto.lowStock.mapTo(mutableSetOf()) { it.productId }
        dao.lowStockProductIds()
            .filterNot { it in serverLowIds || it in alreadyRefreshed }
            .forEach { productId ->
                try {
                    cacheDetail(api.productDetail(productId))
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    // why: dejar una fila vieja es mejor que abortar el refresco de alertas; el
                    // proximo refresco lo vuelve a intentar — #76
                }
            }
    }

    /** Borra los lotes por vencer cacheados que el servidor ya no reporta como alerta. */
    private suspend fun pruneStaleExpiringBatches(keepIds: List<Int>) {
        val limit = LocalDate.now().plusDays(StockRules.EXPIRING_DAYS).toString()
        if (keepIds.isEmpty()) dao.deleteExpiringBatches(limit)
        else dao.deleteExpiringBatchesNotIn(limit, keepIds)
    }

    suspend fun createProduct(draft: ProductDraft): Result<ProductEntity> = withContext(dispatcher) {
        runApi {
            api.createProduct(UUID.randomUUID().toString(), draft.toInDto())
        }.map { dto ->
            val entity = dto.toEntity()
            dao.upsertProducts(listOf(entity))
            entity
        }
    }

    suspend fun updateProduct(id: Int, draft: ProductDraft): Result<ProductEntity> =
        withContext(dispatcher) {
            runApi { api.updateProduct(id, draft.toUpdateDto()) }.map { dto ->
                val entity = dto.toEntity()
                dao.upsertProducts(listOf(entity))
                entity
            }
        }

    /** Baja logica: el servidor rechaza DELETE con historial, asi que la UI usa `active=false`. */
    suspend fun deactivateProduct(id: Int): Result<ProductEntity> = withContext(dispatcher) {
        runApi { api.deactivateProduct(id, ProductPatchDto(active = false)) }.map { dto ->
            val entity = dto.toEntity()
            dao.upsertProducts(listOf(entity))
            entity
        }
    }

    suspend fun deleteProduct(id: Int): Result<Unit> = withContext(dispatcher) {
        runApi { api.deleteProduct(id) }.map {
            dao.deleteProducts(listOf(id))
        }
    }

    /**
     * Registra el movimiento en el servidor y deja Room al dia de inmediato: refresca el detalle
     * (lotes FIFO y ultimos movimientos) y despues aplica el movimiento devuelto, para que el
     * movimiento recien creado no se pierda si la respuesta del detalle viene desfasada — #16
     *
     * why: `stock_after` es un snapshot del momento en que el servidor registro el movimiento; si
     * el refresco del detalle trajo un stock mas nuevo (otra venta en otro dispositivo), pisarlo
     * dejaria la pantalla con un valor viejo. Solo se usa como respaldo cuando el detalle fallo.
     */
    suspend fun registerMovement(draft: MovementDraft): Result<MovementDto> = withContext(dispatcher) {
        runApi { api.createStockMovement(draft.idempotencyKey, draft.toDto()) }.map { dto ->
            // why: el movimiento ya quedo registrado; ni el refresco del detalle ni las escrituras
            // en Room deben convertir un movimiento exitoso en error (la cancelación sí sube) — #16
            val detailRefreshed = try {
                cacheDetail(api.productDetail(dto.productId))
                true
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                false
            }
            try {
                dao.insertMovement(dto.toEntity())
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
            }
            if (!detailRefreshed) {
                runCatching { dto.stockAfter?.let { after -> dao.updateStock(dto.productId, after) } }
                    .onFailure { error -> if (error is CancellationException) throw error }
            }
            dto
        }
    }

    /** CSV UTF-8 con BOM que devuelve el servidor (sin parsear: se guarda/comparte tal cual). */
    suspend fun exportProductsCsv(query: String? = null, categoryId: Int? = null): Result<String> =
        withContext(dispatcher) {
            runApi { api.exportProductsCsv(query = query, categoryId = categoryId).string() }
        }

    private suspend fun cacheDetail(dto: ProductDetailDto) {
        dao.saveDetail(
            product = dto.product.toEntity(),
            batches = dto.batches.map { it.toEntity() },
            movements = dto.movements.map { it.toEntity() },
        )
    }

    private inline fun <T> runApi(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error.toApiFailure())
        }
}

fun ProductDto.toEntity(cachedAt: Long = System.currentTimeMillis()): ProductEntity = ProductEntity(
    id = id,
    name = name,
    categoryId = categoryId,
    categoryName = categoryName,
    unitId = unitId,
    unitName = unitName,
    description = description,
    costPrice = costPrice,
    salePrice = salePrice,
    stockQuantity = stockQuantity,
    minStock = minStock,
    barcode = barcode,
    isMedication = isMedication,
    active = active,
    createdAt = createdAt,
    updatedAt = updatedAt,
    cachedAt = cachedAt,
)

fun BatchDto.toEntity(cachedAt: Long = System.currentTimeMillis()): StockBatchEntity = StockBatchEntity(
    id = id,
    productId = productId,
    lotNumber = lotNumber,
    expiryDate = expiryDate,
    quantity = quantity,
    createdAt = createdAt,
    isExpired = isExpired,
    cachedAt = cachedAt,
)

fun MovementDto.toEntity(cachedAt: Long = System.currentTimeMillis()): StockMovementEntity =
    StockMovementEntity(
        id = id,
        productId = productId,
        quantity = quantity,
        movementType = movementType,
        reference = reference,
        note = note,
        date = date,
        userId = userId,
        stockAfter = stockAfter,
        cachedAt = cachedAt,
    )

fun List<InventoryCategoryDto>.toCategoryEntities(
    cachedAt: Long = System.currentTimeMillis(),
): List<InventoryCategoryEntity> = map { InventoryCategoryEntity(it.id, it.name, cachedAt) }

fun List<InventoryUnitDto>.toUnitEntities(
    cachedAt: Long = System.currentTimeMillis(),
): List<InventoryUnitEntity> = map { InventoryUnitEntity(it.id, it.name, cachedAt) }

fun List<ProductDto>.toProductEntities(
    cachedAt: Long = System.currentTimeMillis(),
): List<ProductEntity> = map { it.toEntity(cachedAt) }

/**
 * Lote que solo viene en `/inventory/alerts` (sin `created_at`): alcanza para la pantalla de
 * vencimientos y el detalle lo reemplaza con la fila completa cuando se abre — #16
 */
private fun com.medvet.android.data.remote.dto.ExpiringBatchDto.toBatchEntity(
    cachedAt: Long = System.currentTimeMillis(),
): StockBatchEntity = StockBatchEntity(
    id = batchId,
    productId = productId,
    lotNumber = lotNumber,
    expiryDate = expiryDate,
    quantity = quantity,
    createdAt = "",
    isExpired = expiredDays > 0 || daysRemaining < 0,
    cachedAt = cachedAt,
)
