package com.medvet.android.data.repository

import com.medvet.android.core.network.ApiFailure
import com.medvet.android.data.remote.dto.EmailLogDto
import com.medvet.android.data.remote.dto.EmailLogPageDto
import com.medvet.android.data.remote.dto.SmtpConfigUpdateDto
import com.medvet.android.data.remote.dto.SmtpTestDto
import com.medvet.android.domain.model.EmailLog
import com.medvet.android.domain.model.SmtpEncryption
import com.medvet.android.domain.model.SmtpSettingsDraft
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.httpError
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailRepositoryTest {
    private val api = FakeMedVetApi()
    private val repository = EmailRepository(api)
    private val json = Json { explicitNulls = true; encodeDefaults = true }

    @Test
    fun `send envia los campos y el adjunto como multipart`() = runBlocking {
        val dir = Files.createTempDirectory("email-adjunto").toFile()
        val file = File(dir, "receta.pdf").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        val result = repository.send(
            toEmail = "ana@medvet.local",
            subject = "Receta",
            body = "Adjunta",
            kind = EmailLog.KIND_DOCUMENT,
            attachment = file,
            idempotencyKey = "key-1",
        )

        assertTrue(result.isSuccess)
        val call = api.emailSendCalls.single()
        assertEquals("key-1", call.idempotencyKey)
        assertEquals("ana@medvet.local", call.toEmail)
        assertEquals("Receta", call.subject)
        assertEquals("Adjunta", call.body)
        assertEquals("document", call.kind)
        assertTrue(call.hasAttachment)
        assertTrue(call.attachmentHeader.orEmpty().contains("receta.pdf"))

        val log = result.getOrThrow()
        assertEquals(EmailLog.STATUS_SENT, log.status)
        assertTrue(log.isSent)
        file.delete()
        dir.delete()
        Unit
    }

    @Test
    fun `send sin adjunto no arma file`() = runBlocking {
        val result = repository.send("ana@medvet.local", "Aviso", "Hola", EmailLog.KIND_NOTICE)

        assertTrue(result.isSuccess)
        assertFalse(api.emailSendCalls.single().hasAttachment)
    }

    @Test
    fun `send traduce 409 SMTP_NOT_CONFIGURED a Conflict con codigo`() = runBlocking {
        api.emailSendError = httpError(
            409,
            """{"detail":"Configura SMTP","code":"SMTP_NOT_CONFIGURED"}""",
        )

        val result = repository.send("ana@medvet.local", "Aviso", "Hola")

        val failure = result.exceptionOrNull() as ApiFailure.Conflict
        assertEquals("SMTP_NOT_CONFIGURED", failure.code)
    }

    @Test
    fun `history propaga filtros y mapea el listado`() = runBlocking {
        api.emailLogsPage = EmailLogPageDto(
            items = listOf(
                EmailLogDto(
                    id = 9,
                    toEmail = "ana@medvet.local",
                    subject = "Receta",
                    status = "failed",
                    error = "SMTP 550",
                    createdAt = "2026-12-18T10:00:00Z",
                ),
            ),
            total = 1,
            limit = 50,
            offset = 0,
        )

        val result = repository.history(status = "failed", kind = "document", limit = 10, offset = 5)

        assertTrue(result.isSuccess)
        val query = api.emailQueries.single()
        assertEquals("failed", query.status)
        assertEquals("document", query.kind)
        assertEquals(10, query.limit)
        assertEquals(5, query.offset)
        val page = result.getOrThrow()
        assertEquals(1, page.total)
        val log = page.items.single()
        assertEquals(9, log.id)
        assertEquals("SMTP 550", log.error)
        assertFalse(log.isSent)
    }

    @Test
    fun `updateSmtp manda null para campos vacios y conserva password vacio`() = runBlocking {
        val repository = ClinicConfigRepository(api)

        repository.updateSmtp(
            SmtpSettingsDraft(
                host = "smtp.medvet.local",
                port = 587,
                encryption = SmtpEncryption.STARTTLS,
                user = "",
                password = "",
                fromEmail = "clinica@medvet.local",
                replyToEmail = " ",
            ),
        )

        val body = api.lastSmtpUpdate!!
        assertEquals("smtp.medvet.local", body.smtpHost)
        assertEquals(587, body.smtpPort)
        assertEquals("starttls", body.smtpEncryption)
        assertNull(body.smtpUser)
        assertNull(body.smtpPassword)
        assertEquals("clinica@medvet.local", body.smtpFromEmail)
        assertNull(body.smtpReplyToEmail)
        val payload = json.encodeToString<SmtpConfigUpdateDto>(body)
        assertTrue(payload.contains("\"smtp_password\":null"))
    }

    @Test
    fun `updateSmtp con clearPassword manda cadena vacia para borrarla`() = runBlocking {
        val repository = ClinicConfigRepository(api)

        repository.updateSmtp(
            SmtpSettingsDraft(
                host = "smtp.medvet.local",
                port = 465,
                encryption = SmtpEncryption.TLS,
                user = "user",
                password = "ignorada",
                fromEmail = "clinica@medvet.local",
                replyToEmail = "",
                clearPassword = true,
            ),
        )

        assertEquals("", api.lastSmtpUpdate?.smtpPassword)
        assertEquals("tls", api.lastSmtpUpdate?.smtpEncryption)
    }

    @Test
    fun `testSmtp envia destinatario opcional y mapea el error 502`() = runBlocking {
        val repository = ClinicConfigRepository(api)
        repository.testSmtp("prueba@medvet.local")
        assertEquals(SmtpTestDto("prueba@medvet.local"), api.testSmtpCalls.single())

        api.testSmtpError = httpError(
            502,
            """{"detail":"No se pudo enviar","code":"SMTP_SEND_FAILED"}""",
        )
        val result = repository.testSmtp(null)

        val failure = result.exceptionOrNull() as ApiFailure.Server
        assertEquals("SMTP_SEND_FAILED", failure.code)
    }
}
