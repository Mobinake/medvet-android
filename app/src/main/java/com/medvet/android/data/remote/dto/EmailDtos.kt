package com.medvet.android.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SmtpTestDto(
    @SerialName("to_email") val toEmail: String? = null,
)

@Serializable
data class SmtpTestResultDto(val status: String = "sent")

@Serializable
data class EmailLogDto(
    val id: Int,
    @SerialName("created_by_id") val createdById: Int? = null,
    @SerialName("to_email") val toEmail: String = "",
    val subject: String = "",
    val body: String = "",
    val kind: String = "notice",
    val status: String = "sent",
    val error: String? = null,
    @SerialName("attachment_name") val attachmentName: String? = null,
    @SerialName("sent_at") val sentAt: String? = null,
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class EmailLogPageDto(
    val items: List<EmailLogDto> = emptyList(),
    val total: Int = 0,
    val limit: Int = 50,
    val offset: Int = 0,
)
