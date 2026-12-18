package com.medvet.android.data.remote

import com.medvet.android.data.remote.dto.DocumentDto
import com.medvet.android.data.remote.dto.DocumentListDto
import com.medvet.android.data.remote.dto.DocumentUpdateDto
import com.medvet.android.data.remote.dto.TemplateDto
import com.medvet.android.data.remote.dto.TemplateListDto
import com.medvet.android.data.remote.dto.TemplateRenderDto
import com.medvet.android.data.remote.dto.TemplateUpdateDto
import com.medvet.android.data.remote.dto.TemplateWriteDto
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.PartMap
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

/**
 * Endpoints de plantillas documentales y repositorio documental (contrato 2.15) — #146.
 *
 * why: interfaz propia creada con el mismo Retrofit autenticado que `MedVetApi`, para no tocar el
 * fake compartido de tests (`testing/Fakes.kt`) que usan otras ramas en paralelo.
 */
interface DocumentsApi {
    @GET("api/v1/templates")
    suspend fun templates(
        @Query("q") query: String? = null,
        @Query("kind") kind: String? = null,
        @Query("limit") limit: Int = 200,
        @Query("offset") offset: Int = 0,
    ): TemplateListDto

    @POST("api/v1/templates")
    suspend fun createTemplate(
        @Header("Idempotency-Key") idempotencyKey: String?,
        @Body body: TemplateWriteDto,
    ): TemplateDto

    @GET("api/v1/templates/{id}")
    suspend fun template(@Path("id") id: Int): TemplateDto

    @PATCH("api/v1/templates/{id}")
    suspend fun updateTemplate(
        @Path("id") id: Int,
        @Header("Idempotency-Key") idempotencyKey: String?,
        @Body body: TemplateUpdateDto,
    ): TemplateDto

    @DELETE("api/v1/templates/{id}")
    suspend fun deleteTemplate(@Path("id") id: Int)

    @GET("api/v1/templates/{id}/render")
    suspend fun renderTemplate(
        @Path("id") id: Int,
        @Query("animal_id") animalId: Int? = null,
        @Query("client_id") clientId: Int? = null,
    ): TemplateRenderDto

    @GET("api/v1/documents")
    suspend fun documents(
        @Query("animal_id") animalId: Int? = null,
        @Query("client_id") clientId: Int? = null,
        @Query("template_id") templateId: Int? = null,
        @Query("q") query: String? = null,
        @Query("limit") limit: Int = 200,
        @Query("offset") offset: Int = 0,
    ): DocumentListDto

    @Multipart
    @POST("api/v1/documents")
    suspend fun uploadDocument(
        @Header("Idempotency-Key") idempotencyKey: String?,
        @PartMap fields: Map<String, @JvmSuppressWildcards RequestBody>,
        @Part file: MultipartBody.Part,
    ): DocumentDto

    @GET("api/v1/documents/{id}")
    suspend fun document(@Path("id") id: Int): DocumentDto

    @Streaming
    @GET("api/v1/documents/{id}/download")
    suspend fun downloadDocument(@Path("id") id: Int): ResponseBody

    @PATCH("api/v1/documents/{id}")
    suspend fun updateDocument(
        @Path("id") id: Int,
        @Header("Idempotency-Key") idempotencyKey: String?,
        @Body body: DocumentUpdateDto,
    ): DocumentDto

    @DELETE("api/v1/documents/{id}")
    suspend fun deleteDocument(@Path("id") id: Int)
}
