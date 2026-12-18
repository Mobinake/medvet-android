package com.medvet.android.core.documents

import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.ConsultationEntity
import com.medvet.android.data.local.ExamEntity
import com.medvet.android.data.local.TimelineRow
import com.medvet.android.domain.model.ClinicProfile
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifica el modelo de contenido de los tres documentos clinicos.
 *
 * El render real de `android.graphics.pdf.PdfDocument` no corre en tests unitarios (JVM sin canvas),
 * asi que aca se cubre lo que el writer dibuja: secciones, lineas, encabezado/pie y nombre de archivo.
 */
class ClinicalDocumentBuilderTest {
    private val issuedOn = LocalDate.of(2026, 12, 11)

    private val animal = AnimalEntity(
        localId = "animal-1",
        ownerLocalId = "client-1",
        specieId = 1,
        breedId = 2,
        name = "Toby Ñandú",
        sex = "male",
        birthdate = "2020-05-01",
        microchip = "9810000001",
    )

    private val owner = ClientEntity(
        localId = "client-1",
        name = "Ana Pérez",
        cedula = "1234567",
        phone = "021 555 111",
        email = "ana@example.com",
    )

    private fun history(timeline: List<TimelineRow>) = historyDocument(
        animal = animal,
        species = "Canino",
        breed = "Mestizo",
        owner = owner,
        timeline = timeline,
        clinicName = "MedVet",
        footer = "Pie de la clínica",
        logoUrl = "https://example.com/logo.png",
        issuedOn = issuedOn,
    )

    @Test
    fun `la historia incluye datos del animal y del dueno`() {
        val document = history(emptyList())

        assertEquals("Historia clínica", document.header.title)
        assertEquals("MedVet", document.header.clinicName)
        assertEquals("2026-12-11", document.header.issuedOn)
        assertEquals("Pie de la clínica", document.footer)
        assertEquals("https://example.com/logo.png", document.header.logoUrl)

        val animalSection = document.sections.first { it.title == "Paciente" }
        val fields = animalSection.fields.associate { it.label to it.value }
        assertEquals("Toby Ñandú", fields["Nombre"])
        assertEquals("Canino", fields["Especie"])
        assertEquals("Mestizo", fields["Raza"])
        assertEquals("2020-05-01", fields["Nacimiento"])
        assertEquals("9810000001", fields["Microchip"])

        val ownerSection = document.sections.first { it.title == "Propietario" }
        assertEquals("Ana Pérez", ownerSection.fields.first { it.label == "Nombre" }.value)
        assertEquals("1234567", ownerSection.fields.first { it.label == "Cédula" }.value)
    }

    @Test
    fun `el timeline se agrupa por tipo de servicio con fecha y detalle`() {
        val document = history(
            listOf(
                TimelineRow(
                    kind = "consultation",
                    localId = "c1",
                    date = "2026-12-01",
                    title = "Consulta general",
                    detail = "Control sano",
                ),
                TimelineRow(kind = "vaccine", localId = "v1", date = "2026-11-20", title = "Antirrábica"),
                TimelineRow(
                    kind = "exam",
                    localId = "e1",
                    date = "2026-10-05",
                    title = "Hemograma",
                    detail = "collect",
                ),
            ),
        )

        val consultations = document.sections.first { it.title == "Consultas" }
        assertEquals(listOf("2026-12-01 · Consulta general: Control sano"), consultations.lines)

        val vaccines = document.sections.first { it.title == "Vacunas" }
        assertEquals(listOf("2026-11-20 · Antirrábica"), vaccines.lines)

        val exams = document.sections.first { it.title == "Exámenes" }
        assertEquals(listOf("2026-10-05 · Hemograma: collect"), exams.lines)
    }

    @Test
    fun `sin servicios la historia muestra el aviso de vacio`() {
        val document = history(emptyList())

        val section = document.sections.first { it.title == "Consultas" }
        assertEquals(listOf("Sin servicios registrados."), section.lines)
        assertFalse(document.sections.any { it.title == "Vacunas" })
    }

    @Test
    fun `sin dueno no se agrega la seccion de propietario`() {
        val document = historyDocument(
            animal = animal,
            species = "Canino",
            breed = "",
            owner = null,
            timeline = emptyList(),
            clinicName = "MedVet",
            footer = "",
            issuedOn = issuedOn,
        )

        assertFalse(document.sections.any { it.title == "Propietario" })
        assertFalse(document.sections.first { it.title == "Paciente" }.fields.any { it.label == "Raza" })
    }

    @Test
    fun `el nombre del archivo usa el sujeto normalizado el id y la fecha`() {
        assertEquals(
            "historia-clinica-toby-nandu-animal-1-2026-12-11.pdf",
            history(emptyList()).fileName,
        )
    }

    @Test
    fun `dos animales homonimos el mismo dia no comparten el PDF`() {
        val other = animal.copy(localId = "animal-2")
        val first = historyDocument(
            animal = animal,
            species = "Canino",
            breed = "Mestizo",
            owner = owner,
            timeline = emptyList(),
            clinicName = "MedVet",
            footer = "",
            issuedOn = issuedOn,
        )
        val second = historyDocument(
            animal = other,
            species = "Canino",
            breed = "Mestizo",
            owner = owner,
            timeline = emptyList(),
            clinicName = "MedVet",
            footer = "",
            issuedOn = issuedOn,
        )

        assertEquals("historia-clinica-toby-nandu-animal-1-2026-12-11.pdf", first.fileName)
        assertEquals("historia-clinica-toby-nandu-animal-2-2026-12-11.pdf", second.fileName)
        assertTrue(first.fileName != second.fileName)
    }

    @Test
    fun `la receta lleva fecha indicaciones y datos del paciente`() {
        val consultation = ConsultationEntity(
            localId = "c1",
            animalLocalId = animal.localId,
            date = "2026-12-10",
            consultationTypeId = 3,
            consultationTypeName = "Consulta general",
            title = "Control",
            indications = "Amoxicilina 250 mg\nCada 12 horas por 7 días",
        )

        val document = prescriptionDocument(
            consultation = consultation,
            animal = animal,
            species = "Canino",
            breed = "Mestizo",
            owner = owner,
            clinicName = "MedVet",
            footer = "Pie",
            issuedOn = issuedOn,
        )

        assertEquals("Receta", document.header.title)
        assertEquals("receta-toby-nandu-animal-1-2026-12-11.pdf", document.fileName)
        val consultationSection = document.sections.first { it.title == "Consulta" }
        assertEquals("2026-12-10", consultationSection.fields.first { it.label == "Fecha" }.value)
        assertEquals("Consulta general", consultationSection.fields.first { it.label == "Tipo" }.value)

        val indications = document.sections.first { it.title == "Indicaciones" }
        assertEquals(
            listOf("Amoxicilina 250 mg", "Cada 12 horas por 7 días"),
            indications.lines,
        )
    }

    @Test
    fun `la receta sin indicaciones usa el texto por defecto`() {
        val consultation = ConsultationEntity(
            localId = "c1",
            animalLocalId = animal.localId,
            date = "2026-12-10",
            consultationTypeId = 3,
        )

        val document = prescriptionDocument(
            consultation = consultation,
            animal = animal,
            species = "Canino",
            breed = "Mestizo",
            owner = owner,
            clinicName = "MedVet",
            footer = "",
            issuedOn = issuedOn,
        )

        assertEquals(
            listOf("Sin indicaciones registradas."),
            document.sections.first { it.title == "Indicaciones" }.lines,
        )
    }

    @Test
    fun `la solicitud de examenes lista nombres tipo y fecha`() {
        val exam = ExamEntity(
            localId = "e1",
            animalLocalId = animal.localId,
            date = "2026-12-09",
            examType = "request",
            note = "En ayunas",
        )

        val document = examRequestDocument(
            exam = exam,
            examNames = listOf("Hemograma", "Perfil bioquímico"),
            examTypeLabel = "Pedido",
            animal = animal,
            species = "Canino",
            breed = "Mestizo",
            owner = owner,
            clinicName = "MedVet",
            footer = "Pie",
            issuedOn = issuedOn,
        )

        assertEquals("Solicitud de exámenes", document.header.title)
        assertEquals("solicitud-examenes-toby-nandu-animal-1-2026-12-11.pdf", document.fileName)
        val section = document.sections.first { it.title == "Exámenes" }
        assertEquals(listOf("Hemograma", "Perfil bioquímico"), section.lines)
        assertEquals("2026-12-09", section.fields.first { it.label == "Fecha" }.value)
        assertEquals("Pedido", section.fields.first { it.label == "Tipo" }.value)
        assertEquals("En ayunas", section.fields.first { it.label == "Nota" }.value)
    }

    @Test
    fun `el slug del nombre quita acentos simbolos y espacios`() {
        assertEquals("toby-nandu", documentSlug("Toby Ñandú"))
        assertEquals("firulais-ii", documentSlug("  Firulais / II "))
        assertEquals("documento", documentSlug("***"))
        assertTrue(documentSlug("x".repeat(80)).length <= 40)
    }

    @Test
    fun `el nombre de la clinica usa el comercial y cae a la razon social`() {
        val comercial = ClinicProfile(commercialName = "MedVet Centro", legalName = "Centro S.A.")
        val soloLegal = ClinicProfile(commercialName = "  ", legalName = "Centro S.A.")
        val vacio = ClinicProfile()

        assertEquals("MedVet Centro", clinicDisplayName(comercial))
        assertEquals("Centro S.A.", clinicDisplayName(soloLegal))
        assertEquals("", clinicDisplayName(vacio))
    }

    @Test
    fun `el encabezado arma datos fiscales y de contacto omitiendo vacios`() {
        val profile = ClinicProfile(
            commercialName = "MedVet Centro",
            legalName = "Centro Veterinario S.A.",
            taxId = "80012345-6",
            address = "Avda. España 1234",
            phone = "+595 21 123 456",
            whatsApp = "+595 981 111 222",
            contactEmail = "contacto@medvet.local",
        )

        assertEquals(
            listOf(
                "Razón social: Centro Veterinario S.A.",
                "RUC: 80012345-6 · Dirección: Avda. España 1234",
                "Teléfono: +595 21 123 456 · WhatsApp: +595 981 111 222 · Email: contacto@medvet.local",
            ),
            clinicHeaderDetails(profile),
        )
        assertEquals(emptyList<String>(), clinicHeaderDetails(ClinicProfile()))
    }

    @Test
    fun `la historia usa el nombre de la clinica y sus datos en el encabezado`() {
        val profile = ClinicProfile(
            commercialName = "MedVet Centro",
            taxId = "80012345-6",
            phone = "+595 21 123 456",
        )
        val details = clinicHeaderDetails(profile)
        val document = historyDocument(
            animal = animal,
            species = "Canino",
            breed = "Mestizo",
            owner = owner,
            timeline = emptyList(),
            clinicName = clinicDisplayName(profile),
            footer = "Pie de la clínica",
            issuedOn = issuedOn,
            clinicDetails = details,
        )

        assertEquals("MedVet Centro", document.header.clinicName)
        assertEquals(listOf("RUC: 80012345-6", "Teléfono: +595 21 123 456"), document.header.clinicDetails)
        assertEquals("Pie de la clínica", document.footer)
    }
}
