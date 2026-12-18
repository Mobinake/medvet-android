package com.medvet.android.data.repository

import android.content.Context
import com.medvet.android.R
import com.medvet.android.core.documents.ClinicalDocument
import com.medvet.android.core.documents.ClinicalPdfWriter
import com.medvet.android.core.documents.DocumentLabels
import com.medvet.android.core.documents.LogoLoader
import com.medvet.android.core.documents.PDF_DIRECTORY
import com.medvet.android.core.documents.clinicDisplayName
import com.medvet.android.core.documents.clinicHeaderDetails
import com.medvet.android.core.documents.examRequestDocument
import com.medvet.android.core.documents.historyDocument
import com.medvet.android.core.documents.prescriptionDocument
import com.medvet.android.data.local.AnimalDao
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.CatalogDao
import com.medvet.android.data.local.ClientDao
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.ClinicalCatalogDao
import com.medvet.android.data.local.ConsultationDao
import com.medvet.android.data.local.ExamDao
import com.medvet.android.data.local.TimelineDao
import com.medvet.android.domain.model.ClinicProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Arma los tres documentos clinicos con datos locales de Room y los renderiza en `filesDir/pdfs`.
 *
 * why: la historia, la receta y la solicitud de examenes se comparten sin servidor; el modelo de
 * contenido vive en `core/documents` y aca solo se resuelven datos, etiquetas y el logo — #17
 */
@Singleton
class ClinicalDocumentRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val animals: AnimalDao,
    private val clients: ClientDao,
    private val catalogs: CatalogDao,
    private val clinicalCatalogs: ClinicalCatalogDao,
    private val consultations: ConsultationDao,
    private val exams: ExamDao,
    private val timelines: TimelineDao,
    private val clinicConfig: ClinicConfigRepository,
    private val writer: ClinicalPdfWriter,
    private val logos: LogoLoader,
) {
    suspend fun history(animalLocalId: String): Result<File> = runCatching {
        val animal = requireAnimal(animalLocalId)
        val owner = ownerOf(animal)
        val timeline = timelines.observeTimeline(animalLocalId).first()
        val clinic = clinicInfo()
        val document = historyDocument(
            animal = animal,
            species = catalogs.specieName(animal.specieId).orEmpty(),
            breed = catalogs.breedName(animal.breedId).orEmpty(),
            owner = owner,
            timeline = timeline,
            clinicName = clinic.name,
            footer = clinic.footer,
            logoUrl = clinic.logoUrl,
            labels = labels(),
            clinicDetails = clinic.details,
        )
        render(document)
    }

    suspend fun prescription(consultationLocalId: String): Result<File> = runCatching {
        val consultation = consultations.get(consultationLocalId)
            ?: error("No se encontró la consulta.")
        val animal = requireAnimal(consultation.animalLocalId)
        val owner = ownerOf(animal)
        val clinic = clinicInfo()
        val document = prescriptionDocument(
            consultation = consultation,
            animal = animal,
            species = catalogs.specieName(animal.specieId).orEmpty(),
            breed = catalogs.breedName(animal.breedId).orEmpty(),
            owner = owner,
            clinicName = clinic.name,
            footer = clinic.footer,
            logoUrl = clinic.logoUrl,
            labels = labels(),
            clinicDetails = clinic.details,
        )
        render(document)
    }

    suspend fun examRequest(examLocalId: String): Result<File> = runCatching {
        val exam = exams.get(examLocalId) ?: error("No se encontró el examen.")
        val animal = requireAnimal(exam.animalLocalId)
        val owner = ownerOf(animal)
        val names = examNames(examLocalId)
        val clinic = clinicInfo()
        val document = examRequestDocument(
            exam = exam,
            examNames = names,
            examTypeLabel = context.getString(examTypeLabel(exam.examType)),
            animal = animal,
            species = catalogs.specieName(animal.specieId).orEmpty(),
            breed = catalogs.breedName(animal.breedId).orEmpty(),
            owner = owner,
            clinicName = clinic.name,
            footer = clinic.footer,
            logoUrl = clinic.logoUrl,
            labels = labels(),
            clinicDetails = clinic.details,
        )
        render(document)
    }

    /** Correo del dueño del animal, si lo tiene cargado; la acción de envío se muestra solo con uno. */
    suspend fun recipientEmailForAnimal(animalLocalId: String): String? = runCatching {
        ownerOf(requireAnimal(animalLocalId))?.email?.trim()?.ifBlank { null }
    }.getOrNull()

    suspend fun recipientEmailForConsultation(consultationLocalId: String): String? {
        val consultation = consultations.get(consultationLocalId) ?: return null
        return recipientEmailForAnimal(consultation.animalLocalId)
    }

    suspend fun recipientEmailForExam(examLocalId: String): String? {
        val exam = exams.get(examLocalId) ?: return null
        return recipientEmailForAnimal(exam.animalLocalId)
    }

    /** Hay destinatario y el servidor tiene host + remitente SMTP cargados. */
    suspend fun canEmail(animalLocalId: String): Boolean =
        recipientEmailForAnimal(animalLocalId) != null &&
            clinicConfig.load().getOrNull()?.smtpConfigured == true

    private suspend fun requireAnimal(animalLocalId: String): AnimalEntity =
        animals.get(animalLocalId) ?: error("No se encontró el animal.")

    private suspend fun ownerOf(animal: AnimalEntity): ClientEntity? =
        clients.get(animal.ownerLocalId)?.client

    private suspend fun examNames(examLocalId: String): List<String> {
        val ids = exams.nameLocalIds(examLocalId)
        if (ids.isEmpty()) return emptyList()
        return clinicalCatalogs.examNames(ids).map { it.name }
    }

    private suspend fun clinicInfo(): ClinicInfo {
        val config = clinicConfig.load().getOrNull()
        val profile = config?.profile ?: ClinicProfile()
        val labels = labels()
        val name = clinicDisplayName(profile).ifBlank { context.getString(R.string.app_name) }
        return ClinicInfo(
            name = name,
            details = clinicHeaderDetails(profile, displayName = name, labels = labels),
            footer = config?.documentFooter.orEmpty(),
            logoUrl = config?.logoUrl,
        )
    }

    private suspend fun render(document: ClinicalDocument): File = withContext(Dispatchers.IO) {
        val logo = logos.load(document.header.logoUrl)
        val directory = File(context.filesDir, PDF_DIRECTORY).apply { mkdirs() }
        val target = File(directory, document.fileName)
        writer.write(document, logo, target)
        target
    }

    private fun labels(): DocumentLabels = DocumentLabels(
        historyTitle = context.getString(R.string.doc_history_title),
        prescriptionTitle = context.getString(R.string.doc_prescription_title),
        examRequestTitle = context.getString(R.string.doc_exam_request_title),
        animalSection = context.getString(R.string.doc_section_animal),
        ownerSection = context.getString(R.string.doc_section_owner),
        consultationsSection = context.getString(R.string.doc_section_consultations),
        vaccinesSection = context.getString(R.string.doc_section_vaccines),
        examsSection = context.getString(R.string.doc_section_exams),
        consultationSection = context.getString(R.string.doc_section_consultation),
        indicationsSection = context.getString(R.string.doc_section_indications),
        nameField = context.getString(R.string.doc_field_name),
        speciesField = context.getString(R.string.doc_field_species),
        breedField = context.getString(R.string.doc_field_breed),
        sexField = context.getString(R.string.doc_field_sex),
        birthdateField = context.getString(R.string.doc_field_birthdate),
        microchipField = context.getString(R.string.doc_field_microchip),
        cedulaField = context.getString(R.string.doc_field_cedula),
        phoneField = context.getString(R.string.doc_field_phone),
        emailField = context.getString(R.string.doc_field_email),
        dateField = context.getString(R.string.doc_field_date),
        typeField = context.getString(R.string.doc_field_type),
        titleField = context.getString(R.string.doc_field_title),
        noteField = context.getString(R.string.doc_field_note),
        emptyIndications = context.getString(R.string.doc_empty_indications),
        emptyHistory = context.getString(R.string.doc_empty_history),
        legalNameField = context.getString(R.string.doc_field_legal_name),
        taxIdField = context.getString(R.string.doc_field_tax_id),
        addressField = context.getString(R.string.doc_field_address),
        whatsappField = context.getString(R.string.doc_field_whatsapp),
    )

    private fun examTypeLabel(type: String): Int = when (type) {
        EXAM_TYPE_REQUEST -> R.string.clinical_exam_request
        EXAM_TYPE_ANNEX -> R.string.clinical_exam_annex
        else -> R.string.clinical_exam_collect
    }

    private data class ClinicInfo(
        val name: String,
        val details: List<String>,
        val footer: String,
        val logoUrl: String?,
    )
}
