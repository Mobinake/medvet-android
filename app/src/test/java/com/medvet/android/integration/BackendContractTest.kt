package com.medvet.android.integration

import com.medvet.android.data.remote.ExportApi
import com.medvet.android.data.remote.InventoryApi
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.AnimalWriteDto
import com.medvet.android.data.remote.dto.AppointmentCreateDto
import com.medvet.android.data.remote.dto.AppointmentDto
import com.medvet.android.data.remote.dto.AppointmentTransitionDto
import com.medvet.android.data.remote.dto.BoosterDto
import com.medvet.android.data.remote.dto.BreedDto
import com.medvet.android.data.remote.dto.ClientWriteDto
import com.medvet.android.data.remote.dto.ConsultationDto
import com.medvet.android.data.remote.dto.ConsultationTypeDto
import com.medvet.android.data.remote.dto.ConsultationWriteDto
import com.medvet.android.data.remote.dto.ExamCategoryDto
import com.medvet.android.data.remote.dto.ExamDto
import com.medvet.android.data.remote.dto.ExamNameDto
import com.medvet.android.data.remote.dto.ExamNameWriteDto
import com.medvet.android.data.remote.dto.ExamWriteDto
import com.medvet.android.data.remote.dto.InventoryCategoryDto
import com.medvet.android.data.remote.dto.InventoryUnitDto
import com.medvet.android.data.remote.dto.InvoiceDto
import com.medvet.android.data.remote.dto.InvoiceSerieDto
import com.medvet.android.data.remote.dto.InvoiceSeriePatchDto
import com.medvet.android.data.remote.dto.InvoiceSerieWriteDto
import com.medvet.android.data.remote.dto.LoginRequestDto
import com.medvet.android.data.remote.dto.MovementInDto
import com.medvet.android.data.remote.dto.PaymentCreateDto
import com.medvet.android.data.remote.dto.PaymentMethodWriteDto
import com.medvet.android.data.remote.dto.PaymentRowWriteDto
import com.medvet.android.data.remote.dto.PaymentUpdateDto
import com.medvet.android.data.remote.dto.ProductInDto
import com.medvet.android.data.remote.dto.ProductPatchDto
import com.medvet.android.data.remote.dto.ProductUpdateDto
import com.medvet.android.data.remote.dto.RefreshRequestDto
import com.medvet.android.data.remote.dto.SpecieDto
import com.medvet.android.data.remote.dto.SyncPullRequestDto
import com.medvet.android.data.remote.dto.SyncPushOperationDto
import com.medvet.android.data.remote.dto.SyncPushRequestDto
import com.medvet.android.data.remote.dto.TimelineItemDto
import com.medvet.android.data.remote.dto.VaccineDto
import com.medvet.android.data.remote.dto.VaccineTypeDto
import com.medvet.android.data.remote.dto.VaccineWriteDto
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Contrato real contra el backend de `server/`.
 * Se ejecuta solo si MEDVET_API_URL, MEDVET_API_USER y MEDVET_API_PASSWORD están definidos.
 *
 * Cubre Fase 1 (auth, usuarios, config), Fase 2 (clientes/animales, agenda, catálogos clínicos),
 * Fase 3 (servicios, timeline, refuerzos, búsqueda, recordatorios, sync y adjuntos) y Fase 4
 * (cobros, métodos de pago, series de facturación, inventario, movimientos, alertas y exports CSV).
 * Las credenciales nunca se escriben en el código: salen del entorno del proceso.
 */
class BackendContractTest {
    private val baseUrl: String = System.getenv("MEDVET_API_URL").orEmpty()
    private val username: String = System.getenv("MEDVET_API_USER").orEmpty()
    private val password: String = System.getenv("MEDVET_API_PASSWORD").orEmpty()

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = true
        encodeDefaults = true
    }
    private val http = OkHttpClient()
    private val zone: ZoneId = ZoneId.of("America/Asuncion")

    @Before
    fun requireBackend() {
        assumeTrue(
            "Definí MEDVET_API_URL, MEDVET_API_USER y MEDVET_API_PASSWORD para correr el contrato",
            baseUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank(),
        )
    }

    private fun retrofit(token: String? = null): Retrofit {
        val client = OkHttpClient.Builder()
            .apply {
                if (token != null) {
                    addInterceptor { chain ->
                        chain.proceed(
                            chain.request().newBuilder()
                                .header("Authorization", "Bearer $token")
                                .build(),
                        )
                    }
                }
            }
            .build()
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
    }

    private fun api(token: String? = null): MedVetApi =
        retrofit(token).create(MedVetApi::class.java)

    private fun inventoryApi(token: String? = null): InventoryApi =
        retrofit(token).create(InventoryApi::class.java)

    private fun exportApi(token: String? = null): ExportApi =
        retrofit(token).create(ExportApi::class.java)

    @Test
    fun `login real, me con permisos, usuarios y config clinica`() = runBlocking {
        val anonymous = api()

        val tokens = anonymous.login(LoginRequestDto(username, password))
        assertTrue(tokens.accessToken.isNotBlank())
        assertTrue(tokens.refreshToken.isNotBlank())

        val authenticated = api(tokens.accessToken)
        val me = authenticated.me()
        assertEquals(username, me.username)
        assertTrue(me.permissions.contains("custom_user.view_user"))

        val page = authenticated.users()
        assertTrue(page.total >= 1)
        assertTrue(page.items.any { it.username == username })

        val config = authenticated.clinicConfig()
        assertEquals("₲", config.currencySymbol)
        assertEquals(10, config.pagination)

        val rotated = anonymous.refresh(RefreshRequestDto(tokens.refreshToken))
        assertTrue(rotated.accessToken.isNotBlank())

        val reuso = runCatching {
            anonymous.refresh(RefreshRequestDto(tokens.refreshToken))
        }
        assertTrue(reuso.exceptionOrNull() is HttpException)

        val malaClave = runCatching {
            anonymous.login(LoginRequestDto(username, "clave-incorrecta-$password"))
        }
        assertEquals(401, (malaClave.exceptionOrNull() as HttpException).code())
    }

    @Test
    fun `fase 2 clientes y animales alta listado filtros y delete-check`() = runBlocking {
        val token = login()
        val client = api(token)
        val fixture = createClientAndAnimal(client, token)
        try {
            val clientes = client.clients(query = fixture.clientName)
            assertTrue("el alta no aparece en GET /clients?q=", clientes.items.any { it.id == fixture.clientId })
            assertEquals(fixture.clientName, clientes.items.first { it.id == fixture.clientId }.name)

            val desde = OffsetDateTime.now(zone).minusHours(1).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            val delta = client.clients(updatedSince = desde)
            assertTrue(
                "updated_since no devuelve el cliente recién creado",
                delta.items.any { it.id == fixture.clientId },
            )

            val actualizado = client.updateClient(
                fixture.clientId,
                idempotency(),
                ClientWriteDto(name = fixture.clientName, note = "contrato #50"),
            )
            assertEquals("contrato #50", actualizado.note)
            assertEquals(fixture.clientName, actualizado.name)

            val animales = client.animals(ownerId = fixture.clientId)
            assertTrue("el animal no aparece filtrado por owner_id", animales.items.any { it.id == fixture.animalId })
            val animal = animales.items.first { it.id == fixture.animalId }
            assertEquals(fixture.animalName, animal.name)
            assertEquals(fixture.specieId, animal.specieId)
            assertTrue("el animal no trae updated_at", animal.updatedAt.isNotBlank())

            val animalEditado = client.updateAnimal(
                fixture.animalId,
                idempotency(),
                AnimalWriteDto(
                    ownerId = fixture.clientId,
                    specieId = fixture.specieId,
                    breedId = fixture.breedId,
                    name = fixture.animalName,
                    note = "nota de contrato",
                ),
            )
            assertEquals("nota de contrato", animalEditado.note)

            val animalesDelta = client.animals(updatedSince = desde)
            assertTrue(animalesDelta.items.any { it.id == fixture.animalId })

            assertEquals(0, client.animalDeleteCheck(fixture.animalId).citas)
            assertTrue(client.clientDeleteCheck(fixture.clientId).animales >= 1)
        } finally {
            cleanup(client, fixture)
        }
    }

    @Test
    fun `fase 2 agenda crear transicionar con idempotencia y atender`() = runBlocking {
        val token = login()
        val client = api(token)
        val fixture = createClientAndAnimal(client, token)
        try {
            val (startAt, endAt) = slotDePrueba()
            val cita = client.createAppointment(
                idempotency(),
                AppointmentCreateDto(
                    animalId = fixture.animalId,
                    consultationTypeName = "Consulta general",
                    startAt = startAt,
                    endAt = endAt,
                    notes = "cita de contrato #50",
                ),
            )
            assertEquals(fixture.animalId, cita.animalId)
            assertEquals("pending", cita.status)

            val delDia = client.appointments(date = LocalDate.now(zone).toString(), view = "day", limit = 200)
            assertTrue("GET /appointments no es paginado", delDia.limit >= 1 && delDia.total >= 0)
            val delDiaDeLaCita = client.appointments(date = startAt.substring(0, 10), view = "day", limit = 200)
            assertTrue(
                "la cita recién creada no aparece en la agenda del día",
                delDiaDeLaCita.items.any { it.id == cita.id },
            )

            val claveTransicion = idempotency()
            val cuerpoTransicion = json.encodeToString(AppointmentTransitionDto("confirmed"))
            val (codigoUno, cuerpoUno) = call(
                "POST",
                "api/v1/appointments/${cita.id}/transition",
                token,
                cuerpoTransicion,
                mapOf("Idempotency-Key" to claveTransicion),
            )
            assertEquals(200, codigoUno)
            assertEquals("confirmed", json.decodeFromString<AppointmentDto>(cuerpoUno).status)

            // replay con la misma clave: el servidor devuelve la respuesta cacheada, no re-aplica
            val (codigoReplay, cuerpoReplay) = call(
                "POST",
                "api/v1/appointments/${cita.id}/transition",
                token,
                cuerpoTransicion,
                mapOf("Idempotency-Key" to claveTransicion),
            )
            assertEquals(200, codigoReplay)
            assertEquals("el replay con la misma Idempotency-Key no devolvió el mismo cuerpo", cuerpoUno, cuerpoReplay)

            val enConsulta = client.transitionAppointment(cita.id, AppointmentTransitionDto("in_consultation"))
            assertEquals("in_consultation", enConsulta.status)

            // sin consulta enlazada, attended es un 409 de dominio con código propio
            val sinConsulta = runCatching {
                client.transitionAppointment(cita.id, AppointmentTransitionDto("attended"))
            }
            assertEquals(409, (sinConsulta.exceptionOrNull() as HttpException).code())

            val tipoConsulta = ensureConsultationType(client, token)
            val claveAtencion = idempotency()
            val atencion = client.attendAppointment(
                cita.id,
                claveAtencion,
                ConsultationWriteDto(
                    consultationTypeId = tipoConsulta,
                    date = LocalDate.now(zone).toString(),
                    title = "Atención de contrato",
                    bodyCondition = "2",
                ),
            )
            assertEquals("attended", atencion.appointment.status)
            assertEquals(atencion.consultation.id, atencion.appointment.consultationId)
            assertTrue(atencion.consultation.consultationTypeName.isNotBlank())

            // la misma Idempotency-Key devuelve la misma consulta en lugar de crear otra
            val repeticion = client.attendAppointment(
                cita.id,
                claveAtencion,
                ConsultationWriteDto(
                    consultationTypeId = tipoConsulta,
                    date = LocalDate.now(zone).toString(),
                    title = "Atención de contrato",
                    bodyCondition = "2",
                ),
            )
            assertEquals("el replay de attend duplicó la consulta", atencion.consultation.id, repeticion.consultation.id)
        } finally {
            cleanup(client, fixture)
        }
    }

    @Test
    fun `fase 3 catalogos clinicos alta de servicios y timeline del animal`() = runBlocking {
        val token = login()
        val client = api(token)
        val fixture = createClientAndAnimal(client, token)
        try {
            val tipoConsulta = ensureConsultationType(client, token)
            assertTrue(
                "GET /catalogs/consultation-types no trae el tipo usado por la consulta",
                client.consultationTypes().any { it.id == tipoConsulta },
            )
            val tiposVacuna = client.vaccineTypes(specieId = fixture.specieId)
            val tipoVacuna: VaccineTypeDto = tiposVacuna.firstOrNull()
                ?: client.vaccineTypes().firstOrNull()
                ?: crear(
                    "api/v1/catalogs/vaccine-types",
                    token,
                    """{"name":"Vacuna de contrato","price":"25000.00","vaccine_for_id":${fixture.specieId},""" +
                        """"booster_frequency":"1y"}""",
                )
            assertTrue(
                "GET /catalogs/vaccine-types?specie_id no filtra por especie",
                client.vaccineTypes(specieId = fixture.specieId).all { it.vaccineForId == fixture.specieId },
            )
            val nombreExamen = ensureExamName(client, token)
            assertTrue(
                "GET /catalogs/exam-categories no trae la categoría del examen",
                client.examCategories().any { it.id == nombreExamen.categoryId },
            )
            assertTrue(
                "GET /catalogs/exam-names no filtra por categoría",
                client.examNames(nombreExamen.categoryId).any { it.id == nombreExamen.id },
            )

            val claveConsulta = idempotency()
            val cuerpoConsulta = json.encodeToString(
                ConsultationWriteDto(
                    consultationTypeId = tipoConsulta,
                    date = LocalDate.now(zone).toString(),
                    title = "Consulta de contrato",
                    temperature = "38.5",
                    bodyweight = "12.40",
                    bodyCondition = "2",
                    hydration = "normal",
                    indications = "control",
                ),
            )
            val (codigoConsulta, jsonConsulta) = call(
                "POST",
                "api/v1/animals/${fixture.animalId}/consultations",
                token,
                cuerpoConsulta,
                mapOf("Idempotency-Key" to claveConsulta),
            )
            assertEquals(201, codigoConsulta)
            val consulta = json.decodeFromString<ConsultationDto>(jsonConsulta)
            assertEquals(fixture.animalId, consulta.animalId)
            assertEquals(tipoConsulta, consulta.consultationTypeId)
            assertEquals("38.5", consulta.temperature)
            assertNotNull("el servidor no devuelve service_cost", consulta.serviceCost)

            // replay: misma clave, mismo id (no duplica la consulta)
            val (codigoReplay, jsonReplay) = call(
                "POST",
                "api/v1/animals/${fixture.animalId}/consultations",
                token,
                cuerpoConsulta,
                mapOf("Idempotency-Key" to claveConsulta),
            )
            assertEquals(201, codigoReplay)
            assertEquals(consulta.id, json.decodeFromString<ConsultationDto>(jsonReplay).id)

            val (codigoVacuna, jsonVacuna) = call(
                "POST",
                "api/v1/animals/${fixture.animalId}/vaccines",
                token,
                json.encodeToString(
                    VaccineWriteDto(
                        vaccineTypeId = tipoVacuna.id,
                        date = LocalDate.now(zone).toString(),
                        lot = "L-50",
                        boosterFrequency = "1y",
                        note = "vacuna de contrato",
                    ),
                ),
                mapOf("Idempotency-Key" to idempotency()),
            )
            assertEquals(201, codigoVacuna)
            val vacuna = json.decodeFromString<VaccineDto>(jsonVacuna)
            assertEquals(tipoVacuna.id, vacuna.vaccineTypeId)
            assertTrue("el servidor no calcula el refuerzo anual", vacuna.booster != null)

            val (codigoExamen, jsonExamen) = call(
                "POST",
                "api/v1/animals/${fixture.animalId}/exams",
                token,
                json.encodeToString(
                    ExamWriteDto(
                        examNameIds = listOf(nombreExamen.id),
                        examType = "collect",
                        date = LocalDate.now(zone).toString(),
                        note = "examen de contrato",
                    ),
                ),
                mapOf("Idempotency-Key" to idempotency()),
            )
            assertEquals(201, codigoExamen)
            val examen = json.decodeFromString<ExamDto>(jsonExamen)
            assertEquals("collect", examen.examType)
            assertTrue("el examen no trae sus nombres", examen.examNames.any { it.id == nombreExamen.id })

            val (codigoListado, jsonListado) = call(
                "GET",
                "api/v1/animals/${fixture.animalId}/consultations",
                token,
            )
            assertEquals(200, codigoListado)
            assertTrue(
                "GET /animals/{id}/consultations no lista la consulta creada",
                json.decodeFromString(ListSerializer(ConsultationDto.serializer()), jsonListado)
                    .any { it.id == consulta.id },
            )

            val (codigoTimeline, jsonTimeline) = call("GET", "api/v1/animals/${fixture.animalId}/timeline", token)
            assertEquals(200, codigoTimeline)
            val timeline = json.decodeFromString(ListSerializer(TimelineItemDto.serializer()), jsonTimeline)
            assertEquals(
                "el timeline debe traer consulta, vacuna y examen",
                setOf("consultation", "vaccine", "exam"),
                timeline.map { it.kind }.toSet(),
            )
            assertTrue(timeline.all { it.date.isNotBlank() })

            val deleteCheck = client.animalDeleteCheck(fixture.animalId)
            assertTrue(
                "delete-check no reporta los servicios clínicos del animal",
                deleteCheck.total >= 3,
            )
            val (codigoBorrado, _) = call(
                "DELETE",
                "api/v1/animals/${fixture.animalId}",
                token,
            )
            assertEquals(409, codigoBorrado)
        } finally {
            cleanup(client, fixture)
        }
    }

    @Test
    fun `fase 3 refuerzos busqueda y recordatorios de whatsapp`() = runBlocking {
        val token = login()
        val client = api(token)
        val fixture = createClientAndAnimal(client, token)
        try {
            val refuerzos: List<BoosterDto> = client.boosters(days = 30, overdue = true)
            assertTrue(
                "days_left no respeta la ventana de 30 días",
                refuerzos.all { it.daysLeft <= 30 },
            )
            refuerzos.forEach { assertTrue("booster sin fecha", it.booster.isNotBlank()) }

            val busqueda = client.search(fixture.animalName)
            assertEquals(fixture.animalName, busqueda.q)
            assertTrue(
                "GET /search no encuentra el animal recién creado",
                busqueda.animals.any { it.id == fixture.animalId && it.type == "animal" },
            )

            val recordatorios = client.whatsappReminders(boosterDays = 30, unpaidDays = 30)
            assertEquals(30, recordatorios.boosterDays)
            assertEquals(30, recordatorios.unpaidDays)
            assertEquals(recordatorios.items.size, recordatorios.clients)
            assertEquals(
                recordatorios.clients,
                recordatorios.withPhone + recordatorios.withoutPhone,
            )
            recordatorios.items.forEach { item ->
                if (item.phone.isNotBlank()) {
                    assertTrue("recordatorio con teléfono sin link de whatsapp", item.link.startsWith("http"))
                }
                assertEquals("el total del recordatorio no suma refuerzos e impagos", item.boosters + item.unpaid, item.total)
            }
        } finally {
            cleanup(client, fixture)
        }
    }

    @Test
    fun `fase 3 sync pull con since limit y cursor`() = runBlocking {
        val token = login()
        val client = api(token)
        val fixture = createClientAndAnimal(client, token)
        try {
            val desde = "1970-01-01T00:00:00Z"
            val completo = client.pullClinical(SyncPullRequestDto(since = desde))
            assertTrue("sync/pull no devuelve server_time", completo.serverTime.isNotBlank())

            val porAnimal = client.pullClinical(
                SyncPullRequestDto(since = desde, animalId = fixture.animalId),
            )
            assertTrue(
                "sync/pull?animal_id devolvió datos de otro animal",
                porAnimal.consultations.all { it.animalId == fixture.animalId } &&
                    porAnimal.vaccines.all { it.animalId == fixture.animalId } &&
                    porAnimal.exams.all { it.animalId == fixture.animalId },
            )

            val (codigoPagina, cuerpoPagina) = call(
                "POST",
                "api/v1/sync/pull",
                token,
                """{"since":"$desde","limit":1}""",
            )
            assertEquals(200, codigoPagina)
            val pagina = json.parseToJsonElement(cuerpoPagina).jsonObject
            assertTrue("limit=1 no acota consultations", tamano(pagina, "consultations") <= 1)
            assertTrue("limit=1 no acota vaccines", tamano(pagina, "vaccines") <= 1)
            assertTrue("limit=1 no acota exams", tamano(pagina, "exams") <= 1)

            val cursor = pagina["next_cursor"]?.jsonPrimitive?.contentOrNull
            if (cursor != null) {
                val (codigoSiguiente, cuerpoSiguiente) = call(
                    "POST",
                    "api/v1/sync/pull",
                    token,
                    json.encodeToString(mapOf("cursor" to cursor, "limit" to 1)),
                )
                assertEquals(200, codigoSiguiente)
                val siguiente = json.parseToJsonElement(cuerpoSiguiente).jsonObject
                assertTrue(
                    "la página con cursor no trae server_time",
                    siguiente["server_time"]?.jsonPrimitive?.contentOrNull?.isNotBlank() == true,
                )
            }
        } finally {
            cleanup(client, fixture)
        }
    }

    @Test
    fun `fase 3 sync push create update y replay idempotente`() = runBlocking {
        val token = login()
        val client = api(token)
        val fixture = createClientAndAnimal(client, token)
        try {
            val tipoConsulta = ensureConsultationType(client, token)
            val localId = "contrato-${UUID.randomUUID()}"
            val alta = SyncPushRequestDto(
                operations = listOf(
                    SyncPushOperationDto(
                        localId = localId,
                        entity = "consultation",
                        op = "create",
                        animalId = fixture.animalId,
                        payload = payloadConsulta(tipoConsulta, "sync create"),
                    ),
                ),
            )
            val clave = idempotency()
            val creado = client.pushClinical(clave, alta)
            assertEquals(1, creado.results.size)
            assertEquals("applied", creado.results.first().status)
            val serverId = creado.results.first().serverId
            assertNotNull("sync/push create no devolvió server_id", serverId)

            // replay del mismo lote con la misma clave: misma respuesta, sin duplicar
            val replay = client.pushClinical(clave, alta)
            assertEquals("el replay de sync/push no devolvió el mismo resultado", creado.results, replay.results)

            val actualizacion = SyncPushRequestDto(
                operations = listOf(
                    SyncPushOperationDto(
                        localId = localId,
                        entity = "consultation",
                        op = "update",
                        animalId = fixture.animalId,
                        serverId = serverId,
                        payload = payloadConsulta(tipoConsulta, "sync update"),
                    ),
                ),
            )
            val actualizado = client.pushClinical(idempotency(), actualizacion)
            assertEquals("applied", actualizado.results.first().status)
            assertEquals(serverId, actualizado.results.first().serverId)

            val (codigoTimeline, jsonTimeline) = call("GET", "api/v1/animals/${fixture.animalId}/timeline", token)
            assertEquals(200, codigoTimeline)
            val timeline = json.decodeFromString(ListSerializer(TimelineItemDto.serializer()), jsonTimeline)
            val deSync = timeline.filter { it.id == serverId && it.kind == "consultation" }
            assertEquals("el push duplicó la consulta", 1, deSync.size)
            assertEquals("sync update no aplicó el título", "sync update", deSync.first().detail)
        } finally {
            cleanup(client, fixture)
        }
    }

    @Test
    fun `fase 3 adjunto de examen subir descargar y exponerlo`() = runBlocking {
        val token = login()
        val client = api(token)
        val fixture = createClientAndAnimal(client, token)
        try {
            val nombreExamen = ensureExamName(client, token)
            val (codigoExamen, cuerpoExamen) = call(
                "POST",
                "api/v1/animals/${fixture.animalId}/exams",
                token,
                json.encodeToString(
                    ExamWriteDto(
                        examNameIds = listOf(nombreExamen.id),
                        examType = "annex",
                        date = LocalDate.now(zone).toString(),
                        note = "examen con adjunto",
                    ),
                ),
                mapOf("Idempotency-Key" to idempotency()),
            )
            assertEquals(201, codigoExamen)
            val examen = json.decodeFromString<ExamDto>(cuerpoExamen)

            val contenido = "adjunto de contrato #50".toByteArray()
            val parte = MultipartBody.Part.createFormData(
                "file",
                "contrato-50.png",
                contenido.toRequestBody("image/png".toMediaType()),
            )
            val adjunto = client.uploadExamAttachment(examen.id, parte)
            assertEquals("contrato-50.png", adjunto.attachmentName)
            assertTrue("el servidor no devuelve URL del adjunto", adjunto.attachmentUrl.isNotBlank())
            assertTrue(
                "la URL del adjunto no apunta al examen",
                adjunto.attachmentUrl.contains("/exams/${examen.id}/attachment"),
            )

            val descargado = client.downloadExamAttachment(examen.id).use { it.bytes() }
            assertTrue("el adjunto descargado no coincide con el subido", contenido.contentEquals(descargado))

            val (codigoListado, jsonListado) = call("GET", "api/v1/animals/${fixture.animalId}/exams", token)
            assertEquals(200, codigoListado)
            val examenes = json.decodeFromString(ListSerializer(ExamDto.serializer()), jsonListado)
            assertEquals(
                "GET /animals/{id}/exams no muestra attachment_name del examen",
                "contrato-50.png",
                examenes.first { it.id == examen.id }.attachmentName,
            )
            assertEquals(
                "GET /animals/{id}/exams no muestra attachment_url del examen",
                adjunto.attachmentUrl,
                examenes.first { it.id == examen.id }.attachmentUrl,
            )
        } finally {
            cleanup(client, fixture)
        }
    }

    @Test
    fun `fase 4 cobros metodos de pago series de facturacion y export de facturas`() = runBlocking {
        val token = login()
        val client = api(token)
        val fixture = createClientAndAnimal(client, token)
        val unico = UUID.randomUUID().toString().take(8)
        val hoy = LocalDate.now(zone)
        val serieCodigo = "C$unico-01"
        val serie = client.createInvoiceSerie(
            InvoiceSerieWriteDto(
                timbrado = Random.nextInt(10_000_000, 100_000_000).toString(),
                serie = serieCodigo,
                name = "Serie contrato $unico",
                startNumber = 5,
                currentNumber = null,
                validFrom = hoy.toString(),
                validUntil = hoy.plusDays(30).toString(),
                active = true,
            ),
        )
        try {
            assertEquals(serieCodigo, serie.serie)
            assertEquals(5, serie.currentNumber)
            assertFalse(serie.isPlaceholder)
            assertEquals(serie.id, client.invoiceSerie(serie.id).id)
            assertTrue(client.invoiceSeries().any { it.id == serie.id })

            // PATCH con el cuerpo completo, igual que InvoiceSerieRepository con explicitNulls=true.
            val renombrada = client.updateInvoiceSerie(
                serie.id,
                InvoiceSeriePatchDto(
                    timbrado = serie.timbrado,
                    serie = serie.serie,
                    name = "Serie contrato $unico editada",
                    startNumber = serie.startNumber,
                    currentNumber = serie.currentNumber,
                    validFrom = serie.validFrom,
                    validUntil = serie.validUntil,
                    active = true,
                ),
            )
            assertEquals("Serie contrato $unico editada", renombrada.name)
            assertEquals(serie.currentNumber, renombrada.currentNumber)

            val metodo = client.createPaymentMethod(PaymentMethodWriteDto("Efectivo contrato $unico"))
            assertTrue(client.paymentMethods().any { it.id == metodo.id && it.name == metodo.name })

            val tipoConsulta = ensureConsultationType(client, token)
            val (codigoConsulta, jsonConsulta) = call(
                "POST",
                "api/v1/animals/${fixture.animalId}/consultations",
                token,
                json.encodeToString(
                    ConsultationWriteDto(
                        consultationTypeId = tipoConsulta,
                        date = hoy.toString(),
                        title = "Consulta contrato fase 4",
                        bodyCondition = "2",
                    ),
                ),
                mapOf("Idempotency-Key" to idempotency()),
            )
            assertEquals(201, codigoConsulta)
            val consulta = json.decodeFromString<ConsultationDto>(jsonConsulta)

            val impago = client.unpaidServices(clientId = fixture.clientId)
                .firstOrNull { it.serviceId == consulta.id }
            assertNotNull("la consulta del contrato no aparece en /payments/unpaid", impago)
            val servicioImpago = impago!!
            assertEquals("consultation", servicioImpago.serviceType)
            assertEquals(fixture.clientName, servicioImpago.clientName)
            assertTrue(servicioImpago.serviceCost.isNotBlank())

            val claveCobro = idempotency()
            val cobroBody = PaymentCreateDto(
                serviceIds = listOf(servicioImpago.serviceId),
                installment = 2,
                discountOrIncrease = null,
                note = "cobro contrato fase 4",
                payments = listOf(PaymentRowWriteDto(metodo.id, hoy.toString())),
            )
            val cobro = client.createPayment(claveCobro, cobroBody)
            val replayCobro = client.createPayment(claveCobro, cobroBody)
            assertEquals(cobro.id, replayCobro.id)
            assertEquals("el replay del cobro duplicó cuotas", 1, replayCobro.payments.size)
            assertEquals(servicioImpago.serviceCost, cobro.total)
            assertEquals(2, cobro.installment)
            assertEquals(2, cobro.installmentValues.size)
            val sumaCuotas = cobro.installmentValues.fold(BigDecimal.ZERO) { acc, valor ->
                acc.add(BigDecimal(valor))
            }
            assertEquals(BigDecimal(cobro.total), sumaCuotas)
            assertFalse(cobro.fullyPaid)
            assertTrue(cobro.payments.any { it.paymentMethodId == metodo.id })
            assertTrue(cobro.services.any { it.id == servicioImpago.serviceId })
            assertTrue("created_at debe salir en ISO UTC con Z", cobro.createdAt.endsWith("Z"))

            val factura = cobro.invoice
            assertNotNull("el cobro con serie vigente debe emitir factura", factura)
            val facturaEmitida = factura!!
            assertEquals(serie.id, facturaEmitida.serieId)
            assertEquals("$serieCodigo-0000005", facturaEmitida.number)
            assertEquals(servicioImpago.serviceCost, facturaEmitida.totalAmount)
            assertTrue("la factura no trae líneas", facturaEmitida.lines.isNotEmpty())
            assertTrue(facturaEmitida.paymentMethod.isNotBlank())

            assertEquals(cobro.id, client.payment(cobro.id).id)
            assertEquals(facturaEmitida.number, client.payment(cobro.id).invoice?.number)

            val claveCuota = idempotency()
            val cuota = PaymentUpdateDto(
                note = "segunda cuota contrato",
                payments = listOf(PaymentRowWriteDto(metodo.id, hoy.toString())),
            )
            val pagado = client.updatePayment(cobro.id, claveCuota, cuota)
            val replayCuota = client.updatePayment(cobro.id, claveCuota, cuota)
            assertEquals("segunda cuota contrato", pagado.note)
            assertEquals(2, pagado.payments.size)
            assertTrue("el cobro de 2 cuotas debe quedar fully_paid", pagado.fullyPaid)
            assertEquals(pagado.payments, replayCuota.payments)

            val (codigoExtra, cuerpoExtra) = call(
                "PATCH",
                "api/v1/payments/${cobro.id}",
                token,
                """{"total":"1.00"}""",
            )
            assertEquals(422, codigoExtra)
            assertEquals("PAYMENT_INVALID", codigo(cuerpoExtra))

            val (codigoFacturas, cuerpoFacturas) = call(
                "GET",
                "api/v1/invoicing/invoices?client_id=${fixture.clientId}",
                token,
            )
            assertEquals(200, codigoFacturas)
            val facturas = json.decodeFromString(
                ListSerializer(InvoiceDto.serializer()),
                cuerpoFacturas,
            )
            assertTrue(facturas.any { it.id == facturaEmitida.id && it.number == facturaEmitida.number })
            val (codigoFactura, cuerpoFactura) = call(
                "GET",
                "api/v1/invoicing/invoices/${facturaEmitida.id}",
                token,
            )
            assertEquals(200, codigoFactura)
            val detalleFactura = json.decodeFromString<InvoiceDto>(cuerpoFactura)
            assertEquals(facturaEmitida.number, detalleFactura.number)
            assertTrue(detalleFactura.lines.isNotEmpty())

            val csvFacturas = callRaw(
                "GET",
                "api/v1/invoicing/invoices/export?client_id=${fixture.clientId}",
                token,
            )
            assertEquals(200, csvFacturas.code)
            assertTrue(csvFacturas.headers["content-type"].orEmpty().startsWith("text/csv"))
            assertTrue(csvFacturas.headers["content-disposition"].orEmpty().contains("facturas.csv"))
            assertTrue(csvFacturas.body.startsWith("\uFEFF"))
            assertTrue(csvFacturas.body.contains("Serie,Número,Fecha"))
            assertTrue(csvFacturas.body.contains(facturaEmitida.number))

            val (codigoRegresion, cuerpoRegresion) = call(
                "PATCH",
                "api/v1/invoicing/series/${serie.id}",
                token,
                """{"current_number":${serie.currentNumber}}""",
            )
            assertEquals(422, codigoRegresion)
            assertEquals("INVOICING_NUMBER_REGRESSION", codigo(cuerpoRegresion))

            val (codigoEnUso, cuerpoEnUso) = call(
                "DELETE",
                "api/v1/invoicing/series/${serie.id}",
                token,
            )
            assertEquals(409, codigoEnUso)
            assertEquals("INVOICING_SERIE_IN_USE", codigo(cuerpoEnUso))

            val actual = client.invoiceSerie(serie.id)
            val desactivada = client.updateInvoiceSerie(
                serie.id,
                InvoiceSeriePatchDto(
                    timbrado = actual.timbrado,
                    serie = actual.serie,
                    name = actual.name,
                    startNumber = actual.startNumber,
                    currentNumber = actual.currentNumber,
                    validFrom = actual.validFrom,
                    validUntil = actual.validUntil,
                    active = false,
                ),
            )
            assertFalse(desactivada.active)

            val borrable = client.createInvoiceSerie(
                InvoiceSerieWriteDto(
                    timbrado = Random.nextInt(10_000_000, 100_000_000).toString(),
                    serie = "T$unico-01",
                    name = "Serie temporal $unico",
                    startNumber = 1,
                    currentNumber = null,
                    validFrom = hoy.toString(),
                    validUntil = hoy.plusDays(30).toString(),
                    active = false,
                ),
            )
            client.deleteInvoiceSerie(borrable.id)
            val (codigoBorrada, _) = call("GET", "api/v1/invoicing/series/${borrable.id}", token)
            assertEquals(404, codigoBorrada)
        } finally {
            cleanup(client, fixture)
        }
    }

    @Test
    fun `fase 4 inventario movimientos alertas y exports de clientes y productos`() = runBlocking {
        val token = login()
        val client = api(token)
        val inventory = inventoryApi(token)
        val exports = exportApi(token)
        val fixture = createClientAndAnimal(client, token)
        val unico = UUID.randomUUID().toString().take(8)
        val hoy = LocalDate.now(zone)
        val categoria: InventoryCategoryDto = inventory.inventoryCategories().firstOrNull()
            ?: crear("api/v1/inventory/categories", token, """{"name":"Contrato $unico"}""")
        val unidad: InventoryUnitDto = inventory.inventoryUnits().firstOrNull()
            ?: crear("api/v1/inventory/units", token, """{"name":"U$unico"}""")
        try {
            val nombreProducto = "Producto contrato $unico"
            val barcode = "BC-$unico"
            val alta = ProductInDto(
                name = nombreProducto,
                categoryId = categoria.id,
                unitId = unidad.id,
                description = "alta contrato #103",
                costPrice = "10.00",
                salePrice = "25.00",
                stockQuantity = "0.00",
                minStock = "20.00",
                barcode = barcode,
                isMedication = false,
                active = true,
            )
            val claveProducto = idempotency()
            val producto = inventory.createProduct(claveProducto, alta)
            val replayProducto = inventory.createProduct(claveProducto, alta)
            assertEquals("el replay del alta duplicó el producto", producto.id, replayProducto.id)
            assertEquals(nombreProducto, producto.name)
            assertEquals(categoria.id, producto.categoryId)
            assertEquals(unidad.id, producto.unitId)
            assertEquals(categoria.name, producto.categoryName)
            assertEquals(unidad.name, producto.unitName)
            assertEquals("10.00", producto.costPrice)
            assertEquals("25.00", producto.salePrice)
            assertEquals("0.00", producto.stockQuantity)
            assertEquals("20.00", producto.minStock)
            assertEquals(barcode, producto.barcode)
            assertTrue(producto.active)
            assertTrue("created_at debe salir en ISO UTC con Z", producto.createdAt.endsWith("Z"))

            val listado = inventory.inventoryProducts(
                query = nombreProducto,
                active = true,
                categoryId = categoria.id,
            )
            assertEquals(listOf(producto.id), listado.map { it.id })
            assertTrue(inventory.inventoryCategories().any { it.id == categoria.id })
            assertTrue(inventory.inventoryUnits().any { it.id == unidad.id })

            val inicial = inventory.productDetail(producto.id)
            assertEquals(producto.id, inicial.product.id)
            assertTrue(inicial.batches.isEmpty())
            assertTrue(inicial.movements.isEmpty())

            val lote = "L-$unico"
            val vencimiento = hoy.plusDays(10).toString()
            val entradaIn = MovementInDto(
                productId = producto.id,
                quantity = "10.00",
                movementType = "entry",
                reference = "contrato #103",
                note = "entrada contrato",
                lotNumber = lote,
                expiryDate = vencimiento,
            )
            val claveEntrada = idempotency()
            val entrada = inventory.createStockMovement(claveEntrada, entradaIn)
            val replayEntrada = inventory.createStockMovement(claveEntrada, entradaIn)
            assertEquals("el replay del movimiento duplicó la entrada", entrada.id, replayEntrada.id)
            assertEquals(producto.id, entrada.productId)
            assertEquals("entry", entrada.movementType)
            assertEquals("10.00", entrada.stockAfter)
            assertEquals("10.00", replayEntrada.stockAfter)
            assertNotNull("el movimiento no trae user_id", entrada.userId)
            assertTrue(entrada.date.isNotBlank())

            val conEntrada = inventory.productDetail(producto.id)
            assertEquals("10.00", conEntrada.product.stockQuantity)
            val loteCreado = conEntrada.batches.firstOrNull { it.lotNumber == lote }
            assertNotNull("la entrada con lote no aparece en la ficha", loteCreado)
            assertEquals("10.00", loteCreado!!.quantity)
            assertEquals(vencimiento, loteCreado.expiryDate)
            assertFalse(loteCreado.isExpired)
            assertTrue(conEntrada.movements.any { it.id == entrada.id })

            val salida = inventory.createStockMovement(
                idempotency(),
                MovementInDto(
                    productId = producto.id,
                    quantity = "-3.00",
                    movementType = "sale",
                    reference = "contrato #103",
                    note = "venta contrato",
                    lotNumber = null,
                    expiryDate = null,
                ),
            )
            assertEquals("sale", salida.movementType)
            assertEquals("7.00", salida.stockAfter)
            val despuesVenta = inventory.productDetail(producto.id)
            assertEquals("7.00", despuesVenta.product.stockQuantity)
            assertEquals("7.00", despuesVenta.batches.first { it.lotNumber == lote }.quantity)

            val alertas = inventory.inventoryAlerts()
            assertTrue(
                "el producto bajo min_stock no aparece en alertas",
                alertas.lowStock.any { it.productId == producto.id && it.stockQuantity == "7.00" },
            )
            val loteAlerta = alertas.allExpiring().firstOrNull {
                it.productId == producto.id && it.lotNumber == lote
            }
            assertNotNull("el lote próximo a vencer no aparece en alertas", loteAlerta)
            assertTrue(loteAlerta!!.daysRemaining in 0..30)
            assertEquals(0, loteAlerta.expiredDays)
            assertEquals("7.00", loteAlerta.quantity)

            val csvClientes = exports.clientsCsv()
            assertTrue(csvClientes.isSuccessful)
            assertTrue(
                csvClientes.headers()["Content-Disposition"].orEmpty().contains("clientes.csv"),
            )
            val textoClientes = leerCsv(csvClientes)
            assertTrue(textoClientes.startsWith("\uFEFF"))
            assertTrue(textoClientes.contains(fixture.clientName))

            val csvProductos = exports.productsCsv()
            assertTrue(csvProductos.isSuccessful)
            assertTrue(
                csvProductos.headers()["Content-Disposition"].orEmpty().contains("productos.csv"),
            )
            val textoProductos = leerCsv(csvProductos)
            assertTrue(textoProductos.startsWith("\uFEFF"))
            assertTrue(textoProductos.contains("Nombre,Categoría"))
            assertTrue(textoProductos.contains(nombreProducto))

            val (codigoStock, cuerpoStock) = call(
                "PATCH",
                "api/v1/inventory/products/${producto.id}",
                token,
                """{"stock_quantity":"99.00"}""",
            )
            assertEquals(422, codigoStock)
            assertEquals("INVALID_STOCK_MOVEMENT", codigo(cuerpoStock))

            val editado = inventory.updateProduct(
                producto.id,
                ProductUpdateDto(
                    name = nombreProducto,
                    categoryId = categoria.id,
                    unitId = unidad.id,
                    description = "editado contrato #103",
                    costPrice = "12.00",
                    salePrice = "30.00",
                    minStock = "15.00",
                    barcode = barcode,
                    isMedication = false,
                ),
            )
            assertEquals("12.00", editado.costPrice)
            assertEquals("30.00", editado.salePrice)
            assertEquals("15.00", editado.minStock)
            assertEquals("editado contrato #103", editado.description)

            val (codigoDelete, _) = call(
                "DELETE",
                "api/v1/inventory/products/${producto.id}",
                token,
            )
            assertEquals("el producto con historial debe responder 409 al borrar", 409, codigoDelete)
            val desactivado = inventory.deactivateProduct(producto.id, ProductPatchDto(active = false))
            assertFalse(desactivado.active)
        } finally {
            cleanup(client, fixture)
        }
    }

    // ---------------------------------------------------------------------------------------------

    private class Fixture(
        val clientId: Int,
        val clientName: String,
        val animalId: Int,
        val animalName: String,
        val specieId: Int,
        val breedId: Int,
    )

    private suspend fun login(): String =
        api().login(LoginRequestDto(username, password)).accessToken

    private suspend fun createClientAndAnimal(client: MedVetApi, token: String): Fixture {
        val unico = UUID.randomUUID().toString().take(8)
        val (specieId, breedId) = ensureSpecieAndBreed(client, token)
        val nombreCliente = "Cliente Contrato $unico"

        val cliente = client.createClient(
            idempotency(),
            ClientWriteDto(
                name = nombreCliente,
                cellphone = "+595981000000",
                city = "Asunción",
                note = "alta de contrato #50",
            ),
        )
        assertEquals(nombreCliente, cliente.name)

        val nombreAnimal = "Paciente $unico"
        val animal = client.createAnimal(
            idempotency(),
            AnimalWriteDto(
                ownerId = cliente.id,
                specieId = specieId,
                breedId = breedId,
                name = nombreAnimal,
                sex = "female",
            ),
        )
        assertEquals(cliente.id, animal.ownerId)
        assertEquals(nombreAnimal, animal.name)

        return Fixture(cliente.id, nombreCliente, animal.id, nombreAnimal, specieId, breedId)
    }

    private suspend fun cleanup(client: MedVetApi, fixture: Fixture) {
        // why: el alta deja datos en el backend de desarrollo; el borrado es best-effort porque un
        // animal con citas o servicios clínicos responde 409 y delete-check los reporta.
        runCatching { client.deleteAnimal(fixture.animalId) }
        runCatching { client.deleteClient(fixture.clientId) }
    }

    private suspend fun ensureSpecieAndBreed(client: MedVetApi, token: String): Pair<Int, Int> {
        val especie: SpecieDto = client.species().firstOrNull { it.name.equals("Canino", true) }
            ?: crear("api/v1/catalogs/species", token, """{"name":"Canino"}""")
        val raza: BreedDto = client.breeds(especie.id).firstOrNull()
            ?: crear(
                "api/v1/catalogs/breeds",
                token,
                """{"name":"Mestizo","specie_id":${especie.id}}""",
            )
        return especie.id to raza.id
    }

    private suspend fun ensureConsultationType(client: MedVetApi, token: String): Int =
        client.consultationTypes().firstOrNull()?.id
            ?: crear<ConsultationTypeDto>(
                "api/v1/catalogs/consultation-types",
                token,
                """{"name":"Consulta de contrato","price":"50000.00"}""",
            ).id

    private suspend fun ensureExamName(client: MedVetApi, token: String): ExamNameDto {
        val categoria: ExamCategoryDto = client.examCategories().firstOrNull()
            ?: crear(
                "api/v1/catalogs/exam-categories",
                token,
                """{"name":"Laboratorio de contrato"}""",
            )
        return client.examNames(categoria.id).firstOrNull()
            ?: client.createExamName(ExamNameWriteDto("Hemograma de contrato", "80000.00", categoria.id))
    }

    private suspend inline fun <reified T> crear(path: String, token: String, cuerpo: String): T {
        val (codigo, respuesta) = call("POST", path, token, cuerpo)
        assertTrue("POST $path respondió $codigo: $respuesta", codigo == 201 || codigo == 200)
        return json.decodeFromString(respuesta)
    }

    private fun payloadConsulta(tipoConsulta: Int, titulo: String): JsonObject = buildJsonObject {
        put("consultation_type_id", tipoConsulta)
        put("date", LocalDate.now(zone).toString())
        put("title", titulo)
        put("body_condition", "2")
    }

    private fun tamano(pagina: JsonObject, clave: String): Int {
        val elemento = pagina[clave] ?: return 0
        return runCatching { elemento.jsonArray.size }.getOrDefault(0)
    }

    /** Cita en un día lejano y aleatorio para no chocar con la agenda real del entorno de desarrollo. */
    private fun slotDePrueba(): Pair<String, String> {
        val dia = OffsetDateTime.now(zone)
            .plusDays(Random.nextLong(400, 900))
            .withHour(Random.nextInt(2, 5))
            .withMinute(Random.nextInt(0, 59))
            .withSecond(0)
            .withNano(0)
        val formatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        return dia.format(formatter) to dia.plusHours(1).format(formatter)
    }

    private data class RawResponse(
        val code: Int,
        val headers: Map<String, String>,
        val body: String,
    )

    /** Petición cruda para endpoints del contrato que la app todavía no declara en `MedVetApi`. */
    private fun callRaw(
        method: String,
        path: String,
        token: String,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): RawResponse {
        val builder = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/" + path.trimStart('/'))
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
        headers.forEach { (clave, valor) -> builder.header(clave, valor) }
        val cuerpo = body?.toRequestBody("application/json".toMediaType())
        val request = builder.method(method, cuerpo).build()
        return http.newCall(request).execute().use { respuesta ->
            val cabeceras = respuesta.headers.names().associate { nombre ->
                nombre.lowercase() to respuesta.header(nombre).orEmpty()
            }
            // why: `body.string()` de OkHttp consume el BOM UTF-8; leer bytes lo conserva — #103
            val bytes = respuesta.body.bytes()
            RawResponse(respuesta.code, cabeceras, String(bytes, Charsets.UTF_8))
        }
    }

    private fun leerCsv(respuesta: Response<ResponseBody>): String {
        val cuerpo = respuesta.body() ?: error("respuesta CSV sin body")
        val bytes = cuerpo.use { it.bytes() }
        assertTrue(
            "el CSV no empieza con BOM UTF-8",
            bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte(),
        )
        return String(bytes, Charsets.UTF_8)
    }

    private fun call(
        method: String,
        path: String,
        token: String,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): Pair<Int, String> {
        val respuesta = callRaw(method, path, token, body, headers)
        return respuesta.code to respuesta.body
    }

    private fun codigo(body: String): String? =
        runCatching { json.parseToJsonElement(body).jsonObject["code"]?.jsonPrimitive?.contentOrNull }
            .getOrNull()

    private fun idempotency(): String = UUID.randomUUID().toString()
}
