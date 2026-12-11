package com.medvet.android.data.remote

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
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Endpoints de inventario (contrato 2.14) — #16.
 *
 * why: van en una interfaz propia, creada con el mismo [retrofit2.Retrofit] que [MedVetApi], en vez
 * de sumarse a `MedVetApi`: el fake compartido de tests (`testing/Fakes.kt`) implementa esa
 * interfaz completa y no se toca en este issue (lo comparten otros modulos en paralelo). Como
 * efecto secundario el repositorio depende solo de los 9 metodos que usa.
 */
interface InventoryApi {
    @GET("api/v1/inventory/categories")
    suspend fun inventoryCategories(): List<InventoryCategoryDto>

    @GET("api/v1/inventory/units")
    suspend fun inventoryUnits(): List<InventoryUnitDto>

    @GET("api/v1/inventory/products")
    suspend fun inventoryProducts(
        @Query("q") query: String? = null,
        @Query("active") active: Boolean = true,
        @Query("category_id") categoryId: Int? = null,
        @Query("limit") limit: Int = 200,
        @Query("offset") offset: Int = 0,
    ): List<ProductDto>

    @POST("api/v1/inventory/products")
    suspend fun createProduct(
        @Header("Idempotency-Key") idempotencyKey: String?,
        @Body body: ProductInDto,
    ): ProductDto

    @GET("api/v1/inventory/products/{id}")
    suspend fun productDetail(@Path("id") id: Int): ProductDetailDto

    @PATCH("api/v1/inventory/products/{id}")
    suspend fun updateProduct(@Path("id") id: Int, @Body body: ProductUpdateDto): ProductDto

    /** Baja logica: mismo PATCH con `active=false` (el DELETE con historial devuelve 409). */
    @PATCH("api/v1/inventory/products/{id}")
    suspend fun deactivateProduct(@Path("id") id: Int, @Body body: ProductPatchDto): ProductDto

    @DELETE("api/v1/inventory/products/{id}")
    suspend fun deleteProduct(@Path("id") id: Int)

    @POST("api/v1/inventory/movements")
    suspend fun createStockMovement(
        @Header("Idempotency-Key") idempotencyKey: String?,
        @Body body: MovementInDto,
    ): MovementDto

    @GET("api/v1/inventory/alerts")
    suspend fun inventoryAlerts(): InventoryAlertsDto

    /** CSV UTF-8 con BOM; mismos filtros que el listado. */
    @GET("api/v1/inventory/products/export")
    suspend fun exportProductsCsv(
        @Query("q") query: String? = null,
        @Query("active") active: Boolean = true,
        @Query("category_id") categoryId: Int? = null,
    ): ResponseBody
}
