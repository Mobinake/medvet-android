package com.medvet.android.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

@Serializable
data class ConsultationTypeDto(val id: Int, val name: String, val price: String = "0.00")

@Serializable
data class VaccineTypeDto(
    val id: Int,
    val name: String,
    val price: String = "0.00",
    @SerialName("vaccine_for_id") val vaccineForId: Int? = null,
    @SerialName("booster_frequency") val boosterFrequency: String = "custom",
)

@Serializable
data class ExamCategoryDto(val id: Int, val name: String)

@Serializable
data class ExamNameDto(
    val id: Int,
    val name: String,
    val price: String = "0.00",
    @SerialName("category_id") val categoryId: Int = 0,
)

@Serializable
data class ExamNameWriteDto(
    val name: String,
    val price: String = "0.00",
    @SerialName("category_id") val categoryId: Int,
)

@Serializable
data class ConsultationDto(
    val id: Int,
    @SerialName("animal_id") val animalId: Int,
    @SerialName("service_type") val serviceType: String = "consultation",
    val date: String,
    @SerialName("service_cost") val serviceCost: String? = null,
    val paid: Boolean = false,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("consultation_type_id") val consultationTypeId: Int,
    @SerialName("consultation_type_name") val consultationTypeName: String = "",
    @SerialName("appointment_id") val appointmentId: Int? = null,
    val title: String = "",
    val temperature: String? = null,
    val bodyweight: String? = null,
    @SerialName("body_condition") val bodyCondition: String = "0",
    val hydration: String = "",
    @SerialName("mucous_membrane") val mucousMembrane: String = "",
    @SerialName("palpable_thyroid") val palpableThyroid: String = "",
    @SerialName("palpable_thyroid_note") val palpableThyroidNote: String = "",
    val auscultation: String = "",
    @SerialName("auscultation_note") val auscultationNote: String = "",
    @SerialName("abdominal_palpation") val abdominalPalpation: String = "",
    @SerialName("abdominal_palpation_note") val abdominalPalpationNote: String = "",
    @SerialName("additional_findings") val additionalFindings: String = "",
    val indications: String = "",
)

@Serializable
data class VaccineDto(
    val id: Int,
    @SerialName("animal_id") val animalId: Int,
    @SerialName("service_type") val serviceType: String = "vaccine",
    val date: String,
    @SerialName("service_cost") val serviceCost: String? = null,
    val paid: Boolean = false,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("vaccine_type_id") val vaccineTypeId: Int,
    @SerialName("vaccine_type_name") val vaccineTypeName: String = "",
    @SerialName("vaccine_in_consultation_id") val vaccineInConsultationId: Int? = null,
    val lot: String = "",
    val booster: String? = null,
    @SerialName("booster_frequency") val boosterFrequency: String = "custom",
    val note: String = "",
)

@Serializable
data class ExamNameRefDto(val id: Int, val name: String, val price: String = "0.00")

@Serializable
data class ExamDto(
    val id: Int,
    @SerialName("animal_id") val animalId: Int,
    @SerialName("service_type") val serviceType: String = "exam",
    val date: String,
    @SerialName("service_cost") val serviceCost: String? = null,
    val paid: Boolean = false,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("exam_names") val examNames: List<ExamNameRefDto> = emptyList(),
    @SerialName("exam_in_consultation_id") val examInConsultationId: Int? = null,
    @SerialName("exam_type") val examType: String = "collect",
    val note: String = "",
    @SerialName("attachment_name") val attachmentName: String? = null,
    @SerialName("attachment_url") val attachmentUrl: String? = null,
)

@Serializable
data class TimelineItemDto(
    val kind: String,
    val id: Int,
    val date: String,
    val title: String = "",
    val detail: String = "",
    @SerialName("service_cost") val serviceCost: String? = null,
    val paid: Boolean = false,
)

@Serializable
data class BoosterDto(
    @SerialName("vaccine_id") val vaccineId: Int,
    @SerialName("animal_id") val animalId: Int,
    @SerialName("animal_name") val animalName: String = "",
    @SerialName("client_id") val clientId: Int = 0,
    @SerialName("client_name") val clientName: String = "",
    @SerialName("vaccine_type_name") val vaccineTypeName: String = "",
    val booster: String,
    @SerialName("days_left") val daysLeft: Int = 0,
)

@Serializable
data class AttachmentDto(
    @SerialName("attachment_name") val attachmentName: String = "",
    @SerialName("attachment_url") val attachmentUrl: String = "",
)

@Serializable
data class ConsultationWriteDto(
    @SerialName("consultation_type_id") val consultationTypeId: Int,
    @SerialName("appointment_id") val appointmentId: Int? = null,
    val date: String,
    val title: String = "",
    val temperature: String? = null,
    val bodyweight: String? = null,
    @SerialName("body_condition") val bodyCondition: String = "0",
    val hydration: String = "",
    @SerialName("mucous_membrane") val mucousMembrane: String = "",
    @SerialName("palpable_thyroid") val palpableThyroid: String = "",
    @SerialName("palpable_thyroid_note") val palpableThyroidNote: String = "",
    val auscultation: String = "",
    @SerialName("auscultation_note") val auscultationNote: String = "",
    @SerialName("abdominal_palpation") val abdominalPalpation: String = "",
    @SerialName("abdominal_palpation_note") val abdominalPalpationNote: String = "",
    @SerialName("additional_findings") val additionalFindings: String = "",
    val indications: String = "",
)

@Serializable
data class VaccineWriteDto(
    @SerialName("vaccine_type_id") val vaccineTypeId: Int,
    val date: String,
    val lot: String = "",
    val booster: String? = null,
    @SerialName("booster_frequency") val boosterFrequency: String = "custom",
    val note: String = "",
    // why: el contrato del servidor acepta la vacuna aplicada durante una consulta — #49
    @SerialName("vaccine_in_consultation_id") val vaccineInConsultationId: Int? = null,
)

@Serializable
data class ExamWriteDto(
    @SerialName("exam_name_ids") val examNameIds: List<Int>,
    @SerialName("exam_type") val examType: String,
    val date: String,
    val note: String = "",
    // why: el contrato del servidor acepta el examen pedido durante una consulta — #49
    @SerialName("exam_in_consultation_id") val examInConsultationId: Int? = null,
)

@Serializable
data class SyncPullRequestDto(
    val since: String? = null,
    @SerialName("animal_id") val animalId: Int? = null,
)

@Serializable
data class SyncPullResponseDto(
    @SerialName("server_time") val serverTime: String = "",
    val consultations: List<ConsultationDto> = emptyList(),
    val vaccines: List<VaccineDto> = emptyList(),
    val exams: List<ExamDto> = emptyList(),
)

@Serializable
data class SyncPushOperationDto(
    @SerialName("local_id") val localId: String,
    val entity: String,
    val op: String,
    @SerialName("animal_id") val animalId: Int,
    @SerialName("server_id") val serverId: Int? = null,
    val payload: JsonObject,
)

@Serializable
data class SyncPushRequestDto(val operations: List<SyncPushOperationDto>)

@Serializable
data class SyncPushResultDto(
    @SerialName("local_id") val localId: String,
    val status: String,
    @SerialName("server_id") val serverId: Int? = null,
    val detail: String? = null,
)

@Serializable
data class SyncPushResponseDto(val results: List<SyncPushResultDto> = emptyList())

internal val payloadJson = Json {
    encodeDefaults = true
    explicitNulls = true
    ignoreUnknownKeys = true
}

internal fun <T> payloadOf(serializer: kotlinx.serialization.SerializationStrategy<T>, value: T): JsonObject =
    payloadJson.encodeToJsonElement(serializer, value).jsonObject
