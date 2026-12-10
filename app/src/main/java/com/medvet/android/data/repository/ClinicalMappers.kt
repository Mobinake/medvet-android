package com.medvet.android.data.repository

import com.medvet.android.data.local.ConsultationEntity
import com.medvet.android.data.remote.dto.ConsultationWriteDto

/**
 * Mapea la fila local al cuerpo que acepta el contrato de consultas (REST y sync/push).
 * why: `attend` y `sync/push` tienen que mandar exactamente el mismo payload; duplicarlo hacia que
 * un campo nuevo se olvidara en uno de los dos caminos — #48
 */
internal fun ConsultationEntity.toWriteDto(appointmentServerId: Int?): ConsultationWriteDto =
    ConsultationWriteDto(
        consultationTypeId = consultationTypeId,
        appointmentId = appointmentServerId,
        date = date,
        title = title,
        temperature = temperature,
        bodyweight = bodyweight,
        bodyCondition = bodyCondition,
        hydration = hydration,
        mucousMembrane = mucousMembrane,
        palpableThyroid = palpableThyroid,
        palpableThyroidNote = palpableThyroidNote,
        auscultation = auscultation,
        auscultationNote = auscultationNote,
        abdominalPalpation = abdominalPalpation,
        abdominalPalpationNote = abdominalPalpationNote,
        additionalFindings = additionalFindings,
        indications = indications,
    )
