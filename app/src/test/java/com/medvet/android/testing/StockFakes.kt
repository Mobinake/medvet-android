package com.medvet.android.testing

import com.medvet.android.data.local.ExpiringBatchRow
import com.medvet.android.data.local.InventoryCategoryEntity
import com.medvet.android.data.local.InventoryDao
import com.medvet.android.data.local.InventoryUnitEntity
import com.medvet.android.data.local.ProductEntity
import com.medvet.android.data.local.StockBatchEntity
import com.medvet.android.data.local.StockMovementEntity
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Fakes del modulo de stock (#16), en archivo propio para no tocar `Fakes.kt` (compartido con los
 * otros issues en paralelo).
 *
 * [FakeInventoryApi] implementa la interfaz [InventoryApi] del modulo de stock: los endpoints de
 * inventario viven en su propia interfaz para que el fake compartido de `Fakes.kt` siga compilando
 * sin cambios.
 */
class FakeInventoryApi : InventoryApi {
    var categories: List<InventoryCategoryDto> = emptyList()
    var units: List<InventoryUnitDto> = emptyList()
    var products: List<ProductDto> = emptyList()
    var detail: ProductDetailDto? = null
    var alerts: InventoryAlertsDto = InventoryAlertsDto()
    var createdProduct: ProductDto? = null
    var updatedProduct: ProductDto? = null
    var movement: MovementDto? = null
    var csv: String = ""

    /** Se lanza tal cual desde cualquier endpoint de inventario (409/422 o IOException). */
    var error: Throwable? = null

    val productQueries = mutableListOf<String?>()
    val productCategories = mutableListOf<Int?>()
    val productLimits = mutableListOf<Int>()
    val productOffsets = mutableListOf<Int>()
    val createdRequests = mutableListOf<ProductInDto>()
    val patchRequests = mutableListOf<Pair<Int, ProductUpdateDto>>()
    val deactivateRequests = mutableListOf<Pair<Int, ProductPatchDto>>()
    val movementRequests = mutableListOf<MovementInDto>()
    val movementKeys = mutableListOf<String?>()
    var detailCalls = 0
    var alertsCalls = 0
    var categoryCalls = 0
    var unitCalls = 0

    private fun failIfNeeded() {
        error?.let { throw it }
    }

    override suspend fun inventoryCategories(): List<InventoryCategoryDto> {
        failIfNeeded()
        categoryCalls += 1
        return categories
    }

    override suspend fun inventoryUnits(): List<InventoryUnitDto> {
        failIfNeeded()
        unitCalls += 1
        return units
    }

    override suspend fun inventoryProducts(
        query: String?,
        active: Boolean,
        categoryId: Int?,
        limit: Int,
        offset: Int,
    ): List<ProductDto> {
        failIfNeeded()
        productQueries += query
        productCategories += categoryId
        productLimits += limit
        productOffsets += offset
        // why: pagina como el servidor real (limit/offset) para poder verificar el recorrido — #76
        return products.drop(offset).take(limit)
    }

    override suspend fun createProduct(
        idempotencyKey: String?,
        body: ProductInDto,
    ): ProductDto {
        failIfNeeded()
        createdRequests += body
        return createdProduct ?: productDto(id = 900, name = body.name)
    }

    override suspend fun productDetail(id: Int): ProductDetailDto {
        failIfNeeded()
        detailCalls += 1
        return detail ?: ProductDetailDto(product = productDto(id = id))
    }

    override suspend fun updateProduct(id: Int, body: ProductUpdateDto): ProductDto {
        failIfNeeded()
        patchRequests += id to body
        return updatedProduct ?: productDto(id = id, name = body.name)
    }

    override suspend fun deactivateProduct(id: Int, body: ProductPatchDto): ProductDto {
        failIfNeeded()
        deactivateRequests += id to body
        return updatedProduct ?: productDto(id = id, active = body.active)
    }

    override suspend fun deleteProduct(id: Int) {
        failIfNeeded()
    }

    override suspend fun createStockMovement(
        idempotencyKey: String?,
        body: MovementInDto,
    ): MovementDto {
        failIfNeeded()
        movementRequests += body
        movementKeys += idempotencyKey
        return movement ?: movementDto(
            id = 1,
            productId = body.productId,
            quantity = body.quantity,
            type = body.movementType,
        )
    }

    override suspend fun inventoryAlerts(): InventoryAlertsDto {
        failIfNeeded()
        alertsCalls += 1
        return alerts
    }

    override suspend fun exportProductsCsv(
        query: String?,
        active: Boolean,
        categoryId: Int?,
    ): okhttp3.ResponseBody {
        failIfNeeded()
        return csv.toByteArray().toResponseBody("text/csv; charset=utf-8".toMediaType())
    }
}

class FakeInventoryDao : InventoryDao {
    var failInsertMovement: Boolean = false

    // why: permiten simular un fallo de Room en las escrituras de cache de los refrescos de
    // lectura, que tienen que volver como failure y no como excepcion — #16
    var failReplaceCategories: Boolean = false
    var failReplaceUnits: Boolean = false
    var failReplaceCatalog: Boolean = false
    var failSaveDetail: Boolean = false
    val categories = mutableMapOf<Int, InventoryCategoryEntity>()
    val units = mutableMapOf<Int, InventoryUnitEntity>()
    val products = mutableMapOf<Int, ProductEntity>()
    val batches = mutableMapOf<Int, StockBatchEntity>()
    val movements = mutableMapOf<Int, StockMovementEntity>()
    var markAllInactiveCalls = 0

    private val categoriesFlow = MutableStateFlow<List<InventoryCategoryEntity>>(emptyList())
    private val unitsFlow = MutableStateFlow<List<InventoryUnitEntity>>(emptyList())
    private val productsFlow = MutableStateFlow<List<ProductEntity>>(emptyList())
    private val batchesFlow = MutableStateFlow<List<StockBatchEntity>>(emptyList())
    private val movementsFlow = MutableStateFlow<List<StockMovementEntity>>(emptyList())

    private fun publishCategories() {
        categoriesFlow.value = categories.values.sortedBy { it.name }
    }

    private fun publishUnits() {
        unitsFlow.value = units.values.sortedBy { it.name }
    }

    private fun publishProducts() {
        productsFlow.value = products.values.sortedBy { it.name }
    }

    private fun publishBatches() {
        batchesFlow.value = batches.values.sortedBy { it.id }
    }

    private fun publishMovements() {
        movementsFlow.value = movements.values.sortedByDescending { it.id }
    }

    override fun observeCategories(): Flow<List<InventoryCategoryEntity>> = categoriesFlow

    override suspend fun replaceCategories(items: List<InventoryCategoryEntity>) {
        if (failReplaceCategories) throw IllegalStateException("fallo de Room simulado")
        clearCategories()
        upsertCategories(items)
    }

    override suspend fun upsertCategories(items: List<InventoryCategoryEntity>) {
        items.forEach { categories[it.id] = it }
        publishCategories()
    }

    override suspend fun clearCategories() {
        categories.clear()
        publishCategories()
    }

    override fun observeUnits(): Flow<List<InventoryUnitEntity>> = unitsFlow

    override suspend fun replaceUnits(items: List<InventoryUnitEntity>) {
        if (failReplaceUnits) throw IllegalStateException("fallo de Room simulado")
        clearUnits()
        upsertUnits(items)
    }

    override suspend fun upsertUnits(items: List<InventoryUnitEntity>) {
        items.forEach { units[it.id] = it }
        publishUnits()
    }

    override suspend fun clearUnits() {
        units.clear()
        publishUnits()
    }

    override fun observeProducts(query: String, categoryId: Int?): Flow<List<ProductEntity>> =
        productsFlow.map { rows ->
            rows.filter { row ->
                row.active &&
                    (query.isBlank() ||
                        row.name.contains(query, ignoreCase = true) ||
                        row.categoryName.contains(query, ignoreCase = true) ||
                        row.barcode.orEmpty().contains(query, ignoreCase = true)) &&
                    (categoryId == null || row.categoryId == categoryId)
            }
        }

    override fun observeProduct(id: Int): Flow<ProductEntity?> = productsFlow.map { it.firstOrNull { row -> row.id == id } }

    override suspend fun product(id: Int): ProductEntity? = products[id]

    override suspend fun productsByIds(ids: List<Int>): List<ProductEntity> =
        ids.mapNotNull { products[it] }

    override suspend fun upsertProducts(items: List<ProductEntity>) {
        items.forEach { products[it.id] = it }
        publishProducts()
    }

    override suspend fun deleteProducts(ids: List<Int>) {
        ids.forEach { id ->
            products.remove(id)
            batches.entries.removeAll { it.value.productId == id }
            movements.entries.removeAll { it.value.productId == id }
        }
        publishProducts()
        publishBatches()
        publishMovements()
    }

    override suspend fun updateStockSnapshot(id: Int, stockQuantity: String, minStock: String) {
        products[id]?.let { products[id] = it.copy(stockQuantity = stockQuantity, minStock = minStock) }
        publishProducts()
    }

    override suspend fun updateStock(id: Int, stockQuantity: String) {
        products[id]?.let { products[id] = it.copy(stockQuantity = stockQuantity) }
        publishProducts()
    }

    override suspend fun markAllInactive() {
        markAllInactiveCalls += 1
        products.replaceAll { _, value -> value.copy(active = false) }
        publishProducts()
    }

    override suspend fun replaceActiveCatalog(items: List<ProductEntity>) {
        if (failReplaceCatalog) throw IllegalStateException("fallo de Room simulado")
        markAllInactive()
        if (items.isNotEmpty()) upsertProducts(items)
    }

    override fun observeBatches(productId: Int): Flow<List<StockBatchEntity>> =
        batchesFlow.map { rows ->
            rows.filter { it.productId == productId && (it.quantity.toDoubleOrNull() ?: 0.0) > 0.0 }
        }

    override suspend fun upsertBatches(items: List<StockBatchEntity>) {
        items.forEach { batches[it.id] = it }
        publishBatches()
    }

    override suspend fun updateBatchSnapshot(
        id: Int,
        quantity: String,
        expiryDate: String?,
        isExpired: Boolean,
    ): Int {
        val existing = batches[id] ?: return 0
        batches[id] = existing.copy(quantity = quantity, expiryDate = expiryDate, isExpired = isExpired)
        publishBatches()
        return 1
    }

    override suspend fun clearBatches(productId: Int) {
        batches.entries.removeAll { it.value.productId == productId }
        publishBatches()
    }

    override suspend fun deleteExpiringBatches(limit: String) {
        batches.entries.removeAll { entry -> entry.value.expiryDate?.let { it < limit } == true }
        publishBatches()
    }

    override suspend fun deleteExpiringBatchesNotIn(limit: String, keepIds: List<Int>) {
        batches.entries.removeAll { entry ->
            val expiry = entry.value.expiryDate ?: return@removeAll false
            expiry < limit && entry.key !in keepIds
        }
        publishBatches()
    }

    override suspend fun lowStockProductIds(): List<Int> = products.values
        .filter { it.active }
        .filter { (it.stockQuantity.toDoubleOrNull() ?: 0.0) < (it.minStock.toDoubleOrNull() ?: 0.0) }
        .map { it.id }
        .sorted()

    override fun observeMovements(productId: Int): Flow<List<StockMovementEntity>> =
        movementsFlow.map { rows -> rows.filter { it.productId == productId }.take(50) }

    override suspend fun upsertMovements(items: List<StockMovementEntity>) {
        items.forEach { movements[it.id] = it }
        publishMovements()
    }

    override suspend fun clearMovements(productId: Int) {
        movements.entries.removeAll { it.value.productId == productId }
        publishMovements()
    }

    override fun observeLowStock(): Flow<List<ProductEntity>> = productsFlow.map { rows ->
        rows.filter { it.active && (it.stockQuantity.toDoubleOrNull() ?: 0.0) < (it.minStock.toDoubleOrNull() ?: 0.0) }
    }

    override fun observeExpiringBatches(limit: String): Flow<List<ExpiringBatchRow>> =
        batchesFlow.map { rows ->
            rows.mapNotNull { batch ->
                val product = products[batch.productId] ?: return@mapNotNull null
                val expiry = batch.expiryDate ?: return@mapNotNull null
                val quantity = batch.quantity.toDoubleOrNull() ?: 0.0
                if (!product.active || quantity <= 0.0 || expiry >= limit) return@mapNotNull null
                ExpiringBatchRow(
                    batchId = batch.id,
                    productId = batch.productId,
                    productName = product.name,
                    lotNumber = batch.lotNumber,
                    expiryDate = expiry,
                    quantity = batch.quantity,
                )
            }.sortedBy { it.expiryDate }
        }

    override suspend fun saveDetail(
        product: ProductEntity,
        batches: List<StockBatchEntity>,
        movements: List<StockMovementEntity>,
    ) {
        if (failSaveDetail) throw IllegalStateException("fallo de Room simulado")
        products[product.id] = product
        publishProducts()
        this.batches.entries.removeAll { it.value.productId == product.id }
        batches.forEach { this.batches[it.id] = it }
        publishBatches()
        this.movements.entries.removeAll { it.value.productId == product.id }
        movements.forEach { this.movements[it.id] = it }
        publishMovements()
    }

    override suspend fun insertMovement(movement: StockMovementEntity) {
        // why: permite simular un fallo de Room al cachear un movimiento ya confirmado — #16
        if (failInsertMovement) throw IllegalStateException("fallo de Room simulado")
        movements[movement.id] = movement
        publishMovements()
    }
}

fun productDto(
    id: Int = 1,
    name: String = "Amoxicilina 500 mg",
    categoryId: Int = 1,
    categoryName: String = "Antibióticos",
    unitId: Int = 1,
    unitName: String = "Caja",
    costPrice: String = "10000.00",
    salePrice: String = "15000.00",
    stockQuantity: String = "10.00",
    minStock: String = "3.00",
    barcode: String? = null,
    isMedication: Boolean = true,
    active: Boolean = true,
): ProductDto = ProductDto(
    id = id,
    name = name,
    categoryId = categoryId,
    categoryName = categoryName,
    unitId = unitId,
    unitName = unitName,
    description = null,
    costPrice = costPrice,
    salePrice = salePrice,
    stockQuantity = stockQuantity,
    minStock = minStock,
    barcode = barcode,
    isMedication = isMedication,
    active = active,
    createdAt = "2026-12-01T10:00:00Z",
    updatedAt = "2026-12-10T10:00:00Z",
)

fun productEntity(
    id: Int = 1,
    name: String = "Amoxicilina 500 mg",
    categoryId: Int = 1,
    categoryName: String = "Antibióticos",
    unitId: Int = 1,
    unitName: String = "Caja",
    stockQuantity: String = "10.00",
    minStock: String = "3.00",
    barcode: String? = null,
    isMedication: Boolean = true,
    active: Boolean = true,
): ProductEntity = ProductEntity(
    id = id,
    name = name,
    categoryId = categoryId,
    categoryName = categoryName,
    unitId = unitId,
    unitName = unitName,
    description = null,
    costPrice = "10000.00",
    salePrice = "15000.00",
    stockQuantity = stockQuantity,
    minStock = minStock,
    barcode = barcode,
    isMedication = isMedication,
    active = active,
    createdAt = "2026-12-01T10:00:00Z",
    updatedAt = "2026-12-10T10:00:00Z",
    cachedAt = 1L,
)

fun batchDto(
    id: Int = 1,
    productId: Int = 1,
    lotNumber: String = "L-1",
    expiryDate: String? = "2027-01-15",
    quantity: String = "5.00",
    isExpired: Boolean = false,
): BatchDto = BatchDto(
    id = id,
    productId = productId,
    lotNumber = lotNumber,
    expiryDate = expiryDate,
    quantity = quantity,
    createdAt = "2026-12-01T10:00:00Z",
    isExpired = isExpired,
)

fun movementDto(
    id: Int = 1,
    productId: Int = 1,
    quantity: String = "5.00",
    type: String = "entry",
    date: String = "2026-12-11T10:00:00Z",
    stockAfter: String? = "15.00",
): MovementDto = MovementDto(
    id = id,
    productId = productId,
    quantity = quantity,
    movementType = type,
    reference = null,
    note = null,
    date = date,
    userId = 7,
    stockAfter = stockAfter,
)

fun batchEntity(
    id: Int = 1,
    productId: Int = 1,
    lotNumber: String = "L-1",
    expiryDate: String? = "2027-01-15",
    quantity: String = "5.00",
): StockBatchEntity = StockBatchEntity(
    id = id,
    productId = productId,
    lotNumber = lotNumber,
    expiryDate = expiryDate,
    quantity = quantity,
    createdAt = "2026-12-01T10:00:00Z",
    isExpired = false,
    cachedAt = 1L,
)
