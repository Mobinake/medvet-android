package com.medvet.android.domain.model

data class ClinicConfig(
    val currencySymbol: String,
    val pagination: Int,
    val documentFooter: String,
    val logoUrl: String? = null,
    val smtpHost: String? = null,
    val smtpPort: Int? = null,
    val smtpEncryption: String = SmtpEncryption.NONE,
    val smtpUser: String? = null,
    val smtpPasswordConfigured: Boolean = false,
    val smtpFromEmail: String? = null,
    val smtpReplyToEmail: String? = null,
) {
    /** El servidor exige host y remitente para poder enviar; ambos deben estar cargados. */
    val smtpConfigured: Boolean
        get() = !smtpHost.isNullOrBlank() && !smtpFromEmail.isNullOrBlank()
}

object SmtpEncryption {
    const val NONE = "none"
    const val STARTTLS = "starttls"
    const val TLS = "tls"

    val ALL: List<String> = listOf(NONE, STARTTLS, TLS)
}

data class SmtpSettingsDraft(
    val host: String,
    val port: Int?,
    val encryption: String,
    val user: String,
    val password: String = "",
    val fromEmail: String,
    val replyToEmail: String,
    val clearPassword: Boolean = false,
)

data class EmailLog(
    val id: Int,
    val toEmail: String,
    val subject: String,
    val body: String,
    val kind: String,
    val status: String,
    val error: String?,
    val attachmentName: String?,
    val sentAt: String?,
    val createdAt: String,
) {
    val isSent: Boolean get() = status == STATUS_SENT

    companion object {
        const val KIND_DOCUMENT = "document"
        const val KIND_NOTICE = "notice"
        const val KIND_TEST = "test"
        const val STATUS_SENT = "sent"
        const val STATUS_FAILED = "failed"
    }
}

data class EmailLogList(
    val items: List<EmailLog> = emptyList(),
    val total: Int = 0,
    val limit: Int = 50,
    val offset: Int = 0,
)
