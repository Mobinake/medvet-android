package com.medvet.android.data.remote.dto

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** El payload del sync debe incluir los ids de consulta que el servidor acepta. */
class ClinicalWritePayloadTest {
    @Test
    fun `la vacuna incluye vaccine_in_consultation_id aunque sea nulo`() {
        val payload = payloadOf(
            VaccineWriteDto.serializer(),
            VaccineWriteDto(vaccineTypeId = 3, date = "2026-12-10"),
        )

        assertTrue(payload.containsKey("vaccine_in_consultation_id"))
        assertEquals(JsonNull, payload["vaccine_in_consultation_id"])
    }

    @Test
    fun `la vacuna envia el id de consulta cuando existe`() {
        val payload = payloadOf(
            VaccineWriteDto.serializer(),
            VaccineWriteDto(
                vaccineTypeId = 3,
                date = "2026-12-10",
                vaccineInConsultationId = 42,
            ),
        )

        assertEquals("42", payload["vaccine_in_consultation_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun `el examen incluye exam_in_consultation_id`() {
        val payload = payloadOf(
            ExamWriteDto.serializer(),
            ExamWriteDto(
                examNameIds = listOf(11),
                examType = "collect",
                date = "2026-12-10",
                examInConsultationId = 9,
            ),
        )

        assertEquals("9", payload["exam_in_consultation_id"]!!.jsonPrimitive.content)
    }
}
