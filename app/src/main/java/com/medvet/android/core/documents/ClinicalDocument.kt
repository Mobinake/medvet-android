package com.medvet.android.core.documents

import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.ConsultationEntity
import com.medvet.android.data.local.ExamEntity
import com.medvet.android.data.local.TimelineRow
import com.medvet.android.domain.model.ClinicProfile
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

/**
 * Modelo de contenido de los documentos clinicos locales (sin Android).
 *
 * why: el render real de `PdfDocument` no corre en tests unitarios; este modelo es lo que se
 * verifica (secciones, lineas, nombre de archivo) y el renderer solo lo dibuja — #17
 */
data class DocumentField(val label: String, val value: String)

data class DocumentSection(
    val title: String,
    val fields: List<DocumentField> = emptyList(),
    val lines: List<String> = emptyList(),
)

data class DocumentHeader(
    val clinicName: String,
    val title: String,
    val issuedOn: String,
    val logoUrl: String? = null,
    val clinicDetails: List<String> = emptyList(),
)

data class ClinicalDocument(
    val header: DocumentHeader,
    val sections: List<DocumentSection>,
    val footer: String,
    val fileName: String,
)

/** Etiquetas del documento; el repositorio las arma con recursos para respetar el idioma. */
data class DocumentLabels(
    val historyTitle: String = "Historia clínica",
    val prescriptionTitle: String = "Receta",
    val examRequestTitle: String = "Solicitud de exámenes",
    val animalSection: String = "Paciente",
    val ownerSection: String = "Propietario",
    val consultationsSection: String = "Consultas",
    val vaccinesSection: String = "Vacunas",
    val examsSection: String = "Exámenes",
    val consultationSection: String = "Consulta",
    val indicationsSection: String = "Indicaciones",
    val nameField: String = "Nombre",
    val speciesField: String = "Especie",
    val breedField: String = "Raza",
    val sexField: String = "Sexo",
    val birthdateField: String = "Nacimiento",
    val microchipField: String = "Microchip",
    val cedulaField: String = "Cédula",
    val phoneField: String = "Teléfono",
    val emailField: String = "Email",
    val dateField: String = "Fecha",
    val typeField: String = "Tipo",
    val titleField: String = "Título",
    val noteField: String = "Nota",
    val emptyIndications: String = "Sin indicaciones registradas.",
    val emptyHistory: String = "Sin servicios registrados.",
    val legalNameField: String = "Razón social",
    val taxIdField: String = "RUC",
    val addressField: String = "Dirección",
    val whatsappField: String = "WhatsApp",
)

const val HISTORY_FILE_PREFIX = "historia-clinica"
const val PRESCRIPTION_FILE_PREFIX = "receta"
const val EXAM_REQUEST_FILE_PREFIX = "solicitud-examenes"

/** Nombre visible de la clinica: comercial si existe, si no la razon social. */
fun clinicDisplayName(profile: ClinicProfile): String =
    profile.commercialName.trim().ifBlank { profile.legalName.trim() }

/**
 * Lineas del encabezado con los datos fiscales y de contacto de la clinica.
 * why: el encabezado del PDF debe mostrar el perfil institucional configurado — #147
 */
fun clinicHeaderDetails(
    profile: ClinicProfile,
    displayName: String = clinicDisplayName(profile),
    labels: DocumentLabels = DocumentLabels(),
): List<String> = buildList {
    val legalName = profile.legalName.trim()
    if (legalName.isNotBlank() && legalName != displayName) {
        add("${labels.legalNameField}: $legalName")
    }
    val fiscal = buildList {
        profile.taxId.trim().takeIf { it.isNotBlank() }?.let { add("${labels.taxIdField}: $it") }
        profile.address.trim().takeIf { it.isNotBlank() }?.let { add("${labels.addressField}: $it") }
    }
    if (fiscal.isNotEmpty()) add(fiscal.joinToString(" · "))
    val contact = buildList {
        profile.phone.trim().takeIf { it.isNotBlank() }?.let { add("${labels.phoneField}: $it") }
        profile.whatsApp.trim().takeIf { it.isNotBlank() }?.let { add("${labels.whatsappField}: $it") }
        profile.contactEmail.trim().takeIf { it.isNotBlank() }?.let {
            add("${labels.emailField}: $it")
        }
    }
    if (contact.isNotEmpty()) add(contact.joinToString(" · "))
}

private const val KIND_CONSULTATION = "consultation"
private const val KIND_VACCINE = "vaccine"

/** Historia clinica: datos del animal, del dueno y el timeline de servicios. */
fun historyDocument(
    animal: AnimalEntity,
    species: String,
    breed: String,
    owner: ClientEntity?,
    timeline: List<TimelineRow>,
    clinicName: String,
    footer: String,
    logoUrl: String? = null,
    issuedOn: LocalDate = LocalDate.now(),
    labels: DocumentLabels = DocumentLabels(),
    clinicDetails: List<String> = emptyList(),
): ClinicalDocument {
    val sections = mutableListOf<DocumentSection>()
    sections += animalSection(animal, species, breed, labels)
    owner?.let { sections += ownerSection(it, labels) }

    val consultations = timeline.filter { it.kind == KIND_CONSULTATION }
    val vaccines = timeline.filter { it.kind == KIND_VACCINE }
    val exams = timeline.filter { it.kind != KIND_CONSULTATION && it.kind != KIND_VACCINE }

    if (consultations.isNotEmpty()) {
        sections += DocumentSection(labels.consultationsSection, lines = consultations.map(::timelineLine))
    }
    if (vaccines.isNotEmpty()) {
        sections += DocumentSection(labels.vaccinesSection, lines = vaccines.map(::timelineLine))
    }
    if (exams.isNotEmpty()) {
        sections += DocumentSection(labels.examsSection, lines = exams.map(::timelineLine))
    }
    if (consultations.isEmpty() && vaccines.isEmpty() && exams.isEmpty()) {
        sections += DocumentSection(labels.consultationsSection, lines = listOf(labels.emptyHistory))
    }

    return ClinicalDocument(
        header = DocumentHeader(
            clinicName,
            labels.historyTitle,
            issuedOn.toString(),
            logoUrl,
            clinicDetails,
        ),
        sections = sections,
        footer = footer,
        fileName = documentFileName(HISTORY_FILE_PREFIX, animal.name, animal.localId, issuedOn),
    )
}

/** Receta de una consulta: datos del animal/dueno, fecha y las indicaciones cargadas. */
fun prescriptionDocument(
    consultation: ConsultationEntity,
    animal: AnimalEntity,
    species: String,
    breed: String,
    owner: ClientEntity?,
    clinicName: String,
    footer: String,
    logoUrl: String? = null,
    issuedOn: LocalDate = LocalDate.now(),
    labels: DocumentLabels = DocumentLabels(),
    clinicDetails: List<String> = emptyList(),
): ClinicalDocument {
    val sections = mutableListOf<DocumentSection>()
    sections += animalSection(animal, species, breed, labels)
    owner?.let { sections += ownerSection(it, labels) }
    sections += DocumentSection(
        title = labels.consultationSection,
        fields = listOfNotNull(
            DocumentField(labels.dateField, consultation.date),
            DocumentField(labels.typeField, consultation.consultationTypeName),
            consultation.title.takeIf { it.isNotBlank() }
                ?.let { DocumentField(labels.titleField, it) },
        ),
    )
    val indications = consultation.indications
        .split('\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    sections += DocumentSection(
        title = labels.indicationsSection,
        lines = indications.ifEmpty { listOf(labels.emptyIndications) },
    )

    return ClinicalDocument(
        header = DocumentHeader(
            clinicName,
            labels.prescriptionTitle,
            issuedOn.toString(),
            logoUrl,
            clinicDetails,
        ),
        sections = sections,
        footer = footer,
        fileName = documentFileName(PRESCRIPTION_FILE_PREFIX, animal.name, animal.localId, issuedOn),
    )
}

/** Solicitud/comprobante de examenes: nombres, tipo y fecha. */
fun examRequestDocument(
    exam: ExamEntity,
    examNames: List<String>,
    examTypeLabel: String,
    animal: AnimalEntity,
    species: String,
    breed: String,
    owner: ClientEntity?,
    clinicName: String,
    footer: String,
    logoUrl: String? = null,
    issuedOn: LocalDate = LocalDate.now(),
    labels: DocumentLabels = DocumentLabels(),
    clinicDetails: List<String> = emptyList(),
): ClinicalDocument {
    val sections = mutableListOf<DocumentSection>()
    sections += animalSection(animal, species, breed, labels)
    owner?.let { sections += ownerSection(it, labels) }
    sections += DocumentSection(
        title = labels.examsSection,
        fields = listOfNotNull(
            DocumentField(labels.dateField, exam.date),
            DocumentField(labels.typeField, examTypeLabel),
            exam.note.takeIf { it.isNotBlank() }?.let { DocumentField(labels.noteField, it) },
        ),
        lines = examNames.ifEmpty { listOf("-") },
    )

    return ClinicalDocument(
        header = DocumentHeader(
            clinicName,
            labels.examRequestTitle,
            issuedOn.toString(),
            logoUrl,
            clinicDetails,
        ),
        sections = sections,
        footer = footer,
        fileName = documentFileName(EXAM_REQUEST_FILE_PREFIX, animal.name, animal.localId, issuedOn),
    )
}

/**
 * Nombre de archivo estable y seguro para FileProvider:
 * `<prefijo>-<sujeto>-<id>-<fecha>.pdf`.
 *
 * why: dos animales homónimos del mismo día compartidos por separado escribirían el mismo PDF en
 * `filesDir/pdfs` y el segundo pisaría al primero; el id los distingue — #80
 */
fun documentFileName(prefix: String, subject: String, entityId: String, issuedOn: LocalDate): String =
    "$prefix-${documentSlug(subject)}-${documentSlug(entityId)}-$issuedOn.pdf"

/** Normaliza el nombre del sujeto a [a-z0-9-] para que el archivo no rompa el share sheet. */
fun documentSlug(value: String): String {
    val normalized = Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .take(40)
        .trim('-')
    return normalized.ifBlank { "documento" }
}

private fun animalSection(
    animal: AnimalEntity,
    species: String,
    breed: String,
    labels: DocumentLabels,
): DocumentSection = DocumentSection(
    title = labels.animalSection,
    fields = listOfNotNull(
        DocumentField(labels.nameField, animal.name),
        species.takeIf { it.isNotBlank() }?.let { DocumentField(labels.speciesField, it) },
        breed.takeIf { it.isNotBlank() }?.let { DocumentField(labels.breedField, it) },
        animal.sex?.takeIf { it.isNotBlank() }?.let { DocumentField(labels.sexField, it) },
        animal.birthdate?.takeIf { it.isNotBlank() }?.let { DocumentField(labels.birthdateField, it) },
        animal.microchip.takeIf { it.isNotBlank() }?.let { DocumentField(labels.microchipField, it) },
    ),
)

private fun ownerSection(owner: ClientEntity, labels: DocumentLabels): DocumentSection =
    DocumentSection(
        title = labels.ownerSection,
        fields = listOfNotNull(
            DocumentField(labels.nameField, owner.name),
            owner.cedula.takeIf { it.isNotBlank() }?.let { DocumentField(labels.cedulaField, it) },
            owner.phone.takeIf { it.isNotBlank() }?.let { DocumentField(labels.phoneField, it) },
            owner.email?.takeIf { it.isNotBlank() }?.let { DocumentField(labels.emailField, it) },
        ),
    )

private fun timelineLine(row: TimelineRow): String =
    if (row.detail.isBlank()) "${row.date} · ${row.title}" else "${row.date} · ${row.title}: ${row.detail}"
