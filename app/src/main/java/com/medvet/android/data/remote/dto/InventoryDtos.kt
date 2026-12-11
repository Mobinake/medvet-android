package com.medvet.android.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Contrato 2.14: importes y cantidades como string con 2 decimales, fechas ISO-8601 — #16

@Serializable
data class InventoryCategoryDto(
    val id: Int,
    val name: String,
)

@Serializable
data class InventoryUnitDto(
    val id: Int,
    val name: String,
)

@Serializable
data class ProductDto(
    val id: Int,
    val name: String,
    @SerialName("category_id") val categoryId: Int,
    @SerialName("category_name") val categoryName: String = "",
    @SerialName("unit_id") val unitId: Int,
    @SerialName("unit_name") val unitName: String = "",
    val description: String? = null,
    @SerialName("cost_price") val costPrice: String = "0.00",
    @SerialName("sale_price") val salePrice: String = "0.00",
    @SerialName("stock_quantity") val stockQuantity: String = "0.00",
    @SerialName("min_stock") val minStock: String = "0.00",
    val barcode: String? = null,
    @SerialName("is_medication") val isMedication: Boolean = false,
    val active: Boolean = true,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class BatchDto(
    val id: Int,
    @SerialName("product_id") val productId: Int,
    @SerialName("lot_number") val lotNumber: String,
    @SerialName("expiry_date") val expiryDate: String? = null,
    val quantity: String = "0.00",
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("is_expired") val isExpired: Boolean = false,
)

@Serializable
data class MovementDto(
    val id: Int,
    @SerialName("product_id") val productId: Int,
    val quantity: String,
    @SerialName("movement_type") val movementType: String,
    val reference: String? = null,
    val note: String? = null,
    val date: String = "",
    @SerialName("user_id") val userId: Int? = null,
    @SerialName("stock_after") val stockAfter: String? = null,
)

@Serializable
data class ProductDetailDto(
    val product: ProductDto,
    val batches: List<BatchDto> = emptyList(),
    val movements: List<MovementDto> = emptyList(),
)

/** Alta de producto: el stock inicial solo se acepta aca (contrato 2.14). */
@Serializable
data class ProductInDto(
    val name: String,
    @SerialName("category_id") val categoryId: Int,
    @SerialName("unit_id") val unitId: Int,
    val description: String? = null,
    @SerialName("cost_price") val costPrice: String = "0.00",
    @SerialName("sale_price") val salePrice: String = "0.00",
    @SerialName("stock_quantity") val stockQuantity: String = "0.00",
    @SerialName("min_stock") val minStock: String = "0.00",
    val barcode: String? = null,
    @SerialName("is_medication") val isMedication: Boolean = false,
    val active: Boolean = true,
)

/**
 * why: el PATCH no declara `stock_quantity` a proposito; el servidor responde
 * `422 INVALID_STOCK_MOVEMENT` y el stock solo cambia por movimientos. Que el campo no exista en el
 * DTO hace imposible mandarlo por error desde la app — #16
 *
 * why: los campos no nulos van sin default y se mandan siempre: el Json de la app serializa
 * `explicitNulls`, y el servidor rechaza con 422 un `null` en name/category_id/unit_id/cost_price/
 * sale_price/min_stock/is_medication/active (`_aplicar_campos`). Solo `description` y `barcode`
 * aceptan null, que es justamente "vaciar el campo" — #16
 */
@Serializable
data class ProductUpdateDto(
    val name: String,
    @SerialName("category_id") val categoryId: Int,
    @SerialName("unit_id") val unitId: Int,
    val description: String? = null,
    @SerialName("cost_price") val costPrice: String,
    @SerialName("sale_price") val salePrice: String,
    @SerialName("min_stock") val minStock: String,
    val barcode: String? = null,
    @SerialName("is_medication") val isMedication: Boolean,
)

/** Baja logica: `active=false` es el reemplazo del DELETE cuando hay historial de stock. */
@Serializable
data class ProductPatchDto(val active: Boolean)

@Serializable
data class MovementInDto(
    @SerialName("product_id") val productId: Int,
    val quantity: String,
    @SerialName("movement_type") val movementType: String,
    val reference: String? = null,
    val note: String? = null,
    @SerialName("lot_number") val lotNumber: String? = null,
    @SerialName("expiry_date") val expiryDate: String? = null,
)

@Serializable
data class LowStockDto(
    @SerialName("product_id") val productId: Int,
    val name: String,
    @SerialName("unit_name") val unitName: String = "",
    @SerialName("stock_quantity") val stockQuantity: String = "0.00",
    @SerialName("min_stock") val minStock: String = "0.00",
)

@Serializable
data class ExpiringBatchDto(
    @SerialName("batch_id") val batchId: Int,
    @SerialName("product_id") val productId: Int,
    @SerialName("product_name") val productName: String = "",
    @SerialName("lot_number") val lotNumber: String = "",
    @SerialName("expiry_date") val expiryDate: String = "",
    val quantity: String = "0.00",
    @SerialName("days_remaining") val daysRemaining: Int = 0,
    @SerialName("expired_days") val expiredDays: Int = 0,
)

/**
 * `expiring_batches` es el nombre real del contrato; `expiring` es el alias corto que documenta
 * docs/API_CONTRACT.md §2.14. Se aceptan los dos y se unen por `batch_id` — #16
 */
@Serializable
data class InventoryAlertsDto(
    @SerialName("low_stock") val lowStock: List<LowStockDto> = emptyList(),
    @SerialName("expiring_batches") val expiringBatches: List<ExpiringBatchDto> = emptyList(),
    val expiring: List<ExpiringBatchDto> = emptyList(),
) {
    fun allExpiring(): List<ExpiringBatchDto> =
        (expiringBatches + expiring).distinctBy { it.batchId }
}
