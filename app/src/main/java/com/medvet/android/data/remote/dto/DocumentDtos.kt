package com.medvet.android.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Contrato 2.15: plantillas documentales y repositorio documental — #146

@Serializable
data class TemplateDto(
    val id: Int,
    val name: String,
    val description: String? = null,
    val kind: String = "text",
    val text: String? = null,
    val required: Boolean = false,
    @SerialName("has_expiry_date") val hasExpiryDate: Boolean = false,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class TemplateListDto(
    val items: List<TemplateDto> = emptyList(),
    val total: Int = 0,
    val limit: Int = 50,
    val offset: Int = 0,
)

@Serializable
data class TemplateWriteDto(
    val name: String,
    val description: String? = null,
    val kind: String,
    val text: String? = null,
    val required: Boolean = false,
    @SerialName("has_expiry_date") val hasExpiryDate: Boolean = false,
)

/**
 * PATCH con el estado completo de la plantilla: el Json de la app serializa `explicitNulls` y el
 * servidor rechaza con 422 un `null` en name/kind/required/has_expiry_date — #146
 */
@Serializable
data class TemplateUpdateDto(
    val name: String,
    val description: String? = null,
    val kind: String,
    val text: String? = null,
    val required: Boolean,
    @SerialName("has_expiry_date") val hasExpiryDate: Boolean,
)

@Serializable
data class TemplateRenderDto(
    @SerialName("template_id") val templateId: Int,
    val name: String = "",
    val rendered: String = "",
    val unresolved: List<String> = emptyList(),
)

@Serializable
data class DocumentDto(
    val id: Int,
    @SerialName("animal_id") val animalId: Int? = null,
    @SerialName("client_id") val clientId: Int? = null,
    @SerialName("template_id") val templateId: Int? = null,
    val name: String,
    @SerialName("mime_type") val mimeType: String,
    @SerialName("file_size") val fileSize: Int = 0,
    @SerialName("expiry_date") val expiryDate: String? = null,
    @SerialName("download_url") val downloadUrl: String = "",
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class DocumentListDto(
    val items: List<DocumentDto> = emptyList(),
    val total: Int = 0,
    val limit: Int = 50,
    val offset: Int = 0,
)

/**
 * PATCH con `name` siempre presente (el servidor rechaza `name: null`); `expiry_date` y
 * `template_id` viajan como null para limpiar el campo — #146
 */
@Serializable
data class DocumentUpdateDto(
    val name: String,
    @SerialName("expiry_date") val expiryDate: String? = null,
    @SerialName("template_id") val templateId: Int? = null,
)
