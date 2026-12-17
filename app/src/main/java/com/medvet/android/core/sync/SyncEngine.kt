package com.medvet.android.core.sync

import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.data.local.AnimalDao
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.AppointmentDao
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.BreedEntity
import com.medvet.android.data.local.CatalogDao
import com.medvet.android.data.local.ClientContactEntity
import com.medvet.android.data.local.ClientDao
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.ColorEntity
import com.medvet.android.data.local.ConsultationDao
import com.medvet.android.data.local.ConsultationEntity
import com.medvet.android.data.local.ConsultationTypeEntity
import com.medvet.android.data.local.ExamCategoryEntity
import com.medvet.android.data.local.ExamDao
import com.medvet.android.data.local.ExamEntity
import com.medvet.android.data.local.ExamNameEntity
import com.medvet.android.data.local.ExamNameRefEntity
import com.medvet.android.data.local.ClinicalCatalogDao
import com.medvet.android.data.local.PendingOpDao
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SpecieEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.local.VaccineDao
import com.medvet.android.data.local.VaccineEntity
import com.medvet.android.data.local.VaccineTypeEntity
import com.medvet.android.data.local.toService
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.AnimalDto
import com.medvet.android.data.remote.dto.AnimalWriteDto
import com.medvet.android.data.remote.dto.AppointmentTransitionDto
import com.medvet.android.data.remote.dto.ClientDto
import com.medvet.android.data.remote.dto.ClientWriteDto
import com.medvet.android.data.remote.dto.ConsultationDto
import com.medvet.android.data.remote.dto.ConsultationWriteDto
import com.medvet.android.data.remote.dto.ContactDto
import com.medvet.android.data.remote.dto.ExamDto
import com.medvet.android.data.remote.dto.ExamNameWriteDto
import com.medvet.android.data.remote.dto.ExamWriteDto
import com.medvet.android.data.remote.dto.SyncPullRequestDto
import com.medvet.android.data.remote.dto.SyncPushOperationDto
import com.medvet.android.data.remote.dto.SyncPushRequestDto
import com.medvet.android.data.remote.dto.VaccineDto
import com.medvet.android.data.remote.dto.VaccineWriteDto
import com.medvet.android.data.remote.dto.payloadOf
import com.medvet.android.data.repository.toCreateDto
import com.medvet.android.data.repository.toEntity
import com.medvet.android.data.repository.toUpdateDto
import com.medvet.android.data.repository.toWriteDto
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import java.io.IOException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException

@Singleton
class SyncEngine @Inject constructor(
    private val api: MedVetApi,
    private val catalogDao: CatalogDao,
    private val clientDao: ClientDao,
    private val animalDao: AnimalDao,
    private val appointmentDao: AppointmentDao,
    private val pendingOpDao: PendingOpDao,
    private val stateStore: SyncStateStore,
    private val auth: AuthGateway,
    private val clinicalCatalogDao: ClinicalCatalogDao,
    private val consultationDao: ConsultationDao,
    private val vaccineDao: VaccineDao,
    private val examDao: ExamDao,
    private val attachmentStore: AttachmentStore,
    private val window: SyncWindow,
    private val activity: SyncActivity = SyncActivity(),
) : SyncRunner {
    private val syncMutex = Mutex()

    override suspend fun sync() {
        syncMutex.withLock {
            activity.set(true)
            try {
                push()
                pull()
            } finally {
                activity.set(false)
            }
        }
    }

    suspend fun push() {
        // why: el servidor exige el padre antes del hijo (animal -> servicio -> adjunto) — #12
        pendingOpDao.all()
            .sortedWith(compareBy({ pushPriority(it) }, { it.createdAt }))
            .forEach { op ->
                // why: una operacion rechazada (409/422/403) no se reenvia sola; espera el reintento
                // explicito del usuario para no pisar su dato ni gastar red — #48
                if (op.terminal) return@forEach
                if (isEntityInConflict(op)) return@forEach
                when (op.entityType) {
                    ENTITY_CLIENT -> pushClient(op)
                    ENTITY_ANIMAL -> pushAnimal(op)
                    ENTITY_APPOINTMENT -> pushAppointment(op)
                    ENTITY_EXAM_NAME -> pushExamName(op)
                    ENTITY_CONSULTATION -> pushConsultation(op)
                    ENTITY_VACCINE -> pushVaccine(op)
                    ENTITY_EXAM -> pushExam(op)
                    ENTITY_EXAM_ATTACHMENT -> pushAttachment(op)
                    else -> pendingOpDao.delete(op.id)
                }
            }
    }

    suspend fun pull() {
        catalogDao.upsertSpecies(api.species().map { SpecieEntity(it.id, it.name) })
        catalogDao.upsertBreeds(api.breeds().map { BreedEntity(it.id, it.name, it.specieId) })
        catalogDao.upsertColors(api.colors().map { ColorEntity(it.id, it.name, it.specieId) })
        if (can(Permissions.CLIENT_VIEW)) {
            pullClients()
        }
        pullAnimals()
        // why: la consulta enlaza la cita por appointmentLocalId; las citas tienen que existir antes
        // o el servicio queda sin enlace (appointmentLocalId = null) — #48
        if (can(Permissions.APPOINTMENT_VIEW)) {
            pullAppointments()
        }
        // why: los servicios clinicos referencian animales y citas; van despues de ambos — #12/#48
        pullClinical()
    }

    private fun pushPriority(op: PendingSyncOpEntity): Int = when (op.entityType) {
        ENTITY_CLIENT -> if (op.operation == OP_DELETE) 3 else 0
        ENTITY_ANIMAL -> if (op.operation == OP_DELETE) 2 else 1
        ENTITY_APPOINTMENT -> if (op.operation == OP_TRANSITION) 7 else 4
        ENTITY_EXAM_NAME -> 5
        ENTITY_CONSULTATION, ENTITY_VACCINE, ENTITY_EXAM -> 6
        ENTITY_EXAM_ATTACHMENT -> 8
        else -> 9
    }

    private suspend fun pullClinical() {
        if (Permissions.CLINICAL_VIEW.none { can(it) }) return
        pullClinicalCatalogs()
        val response = api.pullClinical(SyncPullRequestDto(since = stateStore.lastClinicalSync()))
        var complete = true
        response.consultations.forEach { if (!upsertConsultation(it)) complete = false }
        response.vaccines.forEach { if (!upsertVaccine(it)) complete = false }
        response.exams.forEach { if (!upsertExam(it)) complete = false }
        // why: si falta un animal local no se avanza el since para no perder el servicio en el proximo pull — #12
        if (complete && response.serverTime.isNotBlank()) {
            stateStore.setLastClinicalSync(response.serverTime)
        }
    }

    private suspend fun pullClinicalCatalogs() {
        clinicalCatalogDao.upsertConsultationTypes(
            api.consultationTypes().map { ConsultationTypeEntity(it.id, it.name, it.price) },
        )
        clinicalCatalogDao.upsertVaccineTypes(
            api.vaccineTypes().map {
                VaccineTypeEntity(it.id, it.name, it.price, it.vaccineForId, it.boosterFrequency)
            },
        )
        clinicalCatalogDao.upsertExamCategories(
            api.examCategories().map { ExamCategoryEntity(it.id, it.name) },
        )
        clinicalCatalogDao.upsertExamNames(
            api.examNames().map { dto ->
                val existing = clinicalCatalogDao.examNameByServerId(dto.id)
                (existing ?: ExamNameEntity("server-${dto.id}", dto.id, dto.name, dto.price, dto.categoryId))
                    .copy(name = dto.name, price = dto.price, categoryId = dto.categoryId)
            },
        )
    }

    private suspend fun upsertConsultation(dto: ConsultationDto): Boolean {
        val existing = consultationDao.findByServerId(dto.id)
        if (existing != null && existing.syncStatus != SyncStatus.SYNCED) return true
        val animalLocalId = animalDao.findByServerId(dto.animalId)?.localId ?: return false
        consultationDao.upsert(
            ConsultationEntity(
                localId = existing?.localId ?: "server-${dto.id}",
                serverId = dto.id,
                animalLocalId = animalLocalId,
                animalServerId = dto.animalId,
                date = dto.date,
                serviceCost = dto.serviceCost,
                paid = dto.paid,
                serverCreatedAt = dto.createdAt,
                serverUpdatedAt = dto.updatedAt,
                syncStatus = SyncStatus.SYNCED,
                updatedAt = existing?.updatedAt ?: System.currentTimeMillis(),
                consultationTypeId = dto.consultationTypeId,
                consultationTypeName = dto.consultationTypeName,
                appointmentLocalId = dto.appointmentId?.let { appointmentDao.findByServerId(it)?.localId },
                title = dto.title,
                temperature = dto.temperature,
                bodyweight = dto.bodyweight,
                bodyCondition = dto.bodyCondition,
                hydration = dto.hydration,
                mucousMembrane = dto.mucousMembrane,
                palpableThyroid = dto.palpableThyroid,
                palpableThyroidNote = dto.palpableThyroidNote,
                auscultation = dto.auscultation,
                auscultationNote = dto.auscultationNote,
                abdominalPalpation = dto.abdominalPalpation,
                abdominalPalpationNote = dto.abdominalPalpationNote,
                additionalFindings = dto.additionalFindings,
                indications = dto.indications,
            ),
        )
        return true
    }

    private suspend fun upsertVaccine(dto: VaccineDto): Boolean {
        val existing = vaccineDao.findByServerId(dto.id)
        if (existing != null && existing.syncStatus != SyncStatus.SYNCED) return true
        val animalLocalId = animalDao.findByServerId(dto.animalId)?.localId ?: return false
        vaccineDao.upsert(
            VaccineEntity(
                localId = existing?.localId ?: "server-${dto.id}",
                serverId = dto.id,
                animalLocalId = animalLocalId,
                animalServerId = dto.animalId,
                date = dto.date,
                serviceCost = dto.serviceCost,
                paid = dto.paid,
                serverCreatedAt = dto.createdAt,
                serverUpdatedAt = dto.updatedAt,
                syncStatus = SyncStatus.SYNCED,
                updatedAt = existing?.updatedAt ?: System.currentTimeMillis(),
                vaccineTypeId = dto.vaccineTypeId,
                vaccineTypeName = dto.vaccineTypeName,
                vaccineInConsultationId = dto.vaccineInConsultationId,
                lot = dto.lot,
                booster = dto.booster,
                boosterFrequency = dto.boosterFrequency,
                note = dto.note,
            ),
        )
        return true
    }

    private suspend fun upsertExam(dto: ExamDto): Boolean {
        val existing = examDao.findByServerId(dto.id)
        if (existing != null && existing.syncStatus != SyncStatus.SYNCED) return true
        val animalLocalId = animalDao.findByServerId(dto.animalId)?.localId ?: return false
        val localId = existing?.localId ?: "server-${dto.id}"
        examDao.upsert(
            ExamEntity(
                localId = localId,
                serverId = dto.id,
                animalLocalId = animalLocalId,
                animalServerId = dto.animalId,
                date = dto.date,
                serviceCost = dto.serviceCost,
                paid = dto.paid,
                serverCreatedAt = dto.createdAt,
                serverUpdatedAt = dto.updatedAt,
                syncStatus = SyncStatus.SYNCED,
                updatedAt = existing?.updatedAt ?: System.currentTimeMillis(),
                examType = dto.examType,
                note = dto.note,
                examInConsultationId = dto.examInConsultationId,
                attachmentName = dto.attachmentName,
                attachmentLocalPath = existing?.attachmentLocalPath,
                attachmentUrl = dto.attachmentUrl,
                attachmentUploaded = dto.attachmentUrl != null,
            ),
        )
        examDao.clearRefs(localId)
        examDao.insertRefs(
            dto.examNames.map { ref ->
                val nameLocalId = clinicalCatalogDao.examNameByServerId(ref.id)?.localId
                    ?: "server-${ref.id}".also { id ->
                        clinicalCatalogDao.upsertExamName(
                            ExamNameEntity(id, ref.id, ref.name, ref.price, CATEGORY_UNKNOWN),
                        )
                    }
                ExamNameRefEntity(localId, nameLocalId, ref.price)
            },
        )
        return true
    }

    private suspend fun pullAppointments() {
        val today = LocalDate.now()
        val visibleMonday = (window.visibleDate ?: today).with(DayOfWeek.MONDAY)
        val todayMonday = today.with(DayOfWeek.MONDAY)
        val tomorrowMonday = today.plusDays(1).with(DayOfWeek.MONDAY)
        // why: la agenda puede estar mirando otro mes, pero Pulso y ReminderWorker leen las citas de
        // hoy y manana; esas semanas siempre quedan incluidas en la ventana — #48/#111
        val firstMonday = minOf(visibleMonday, todayMonday).minusDays(window.marginDays)
        val lastMonday = maxOf(
            visibleMonday.plusDays(WEEK_DAYS),
            tomorrowMonday.plusDays(WEEK_DAYS),
        ).plusDays(window.marginDays)
        val rangeStart = firstMonday.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val rangeEnd = lastMonday.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val kept = mutableSetOf<Int>()
        var monday = firstMonday
        while (monday.isBefore(lastMonday)) {
            var offset = 0
            while (true) {
                // why: AppointmentOut no expone updated_at, el pull de cada semana es completo — #41
                val page = api.appointments(
                    date = monday.toString(),
                    view = "week",
                    updatedSince = null,
                    limit = PAGE_SIZE,
                    offset = offset,
                )
                page.items.forEach { dto ->
                    kept += dto.id
                    val existing = appointmentDao.findByServerId(dto.id)
                    if (existing != null && existing.syncStatus != SyncStatus.SYNCED) return@forEach
                    val animalLocalId = animalDao.findByServerId(dto.animalId)?.localId
                    if (animalLocalId == null && existing == null) return@forEach
                    appointmentDao.upsert(
                        dto.toEntity(existing?.localId ?: "server-${dto.id}", existing, animalLocalId),
                    )
                }
                offset += page.items.size
                if (page.items.isEmpty() || offset >= page.total) break
            }
            monday = monday.plusDays(WEEK_DAYS)
        }
        appointmentDao.deleteSyncedNotIn(rangeStart, rangeEnd, kept.ifEmpty { setOf(NO_SERVER_ID) }.toList())
    }

    /** La fila ya esta en conflicto: reenviarla sin cambios solo repite el rechazo. */
    private suspend fun isEntityInConflict(op: PendingSyncOpEntity): Boolean = when (op.entityType) {
        ENTITY_CLIENT -> clientDao.get(op.entityLocalId)?.client?.syncStatus == SyncStatus.FAILED_CONFLICT
        ENTITY_ANIMAL -> animalDao.get(op.entityLocalId)?.syncStatus == SyncStatus.FAILED_CONFLICT
        ENTITY_APPOINTMENT -> appointmentDao.get(op.entityLocalId)?.syncStatus == SyncStatus.FAILED_CONFLICT
        ENTITY_CONSULTATION -> consultationDao.get(op.entityLocalId)?.syncStatus == SyncStatus.FAILED_CONFLICT
        ENTITY_VACCINE -> vaccineDao.get(op.entityLocalId)?.syncStatus == SyncStatus.FAILED_CONFLICT
        ENTITY_EXAM -> examDao.get(op.entityLocalId)?.syncStatus == SyncStatus.FAILED_CONFLICT
        else -> false
    }

    private fun currentUser(): UserAccount? = (auth.state.value as? SessionState.LoggedIn)?.user

    /** Chequeo de permisos con alias `services.*`/`service.*` y bypass de admin — #48. */
    private fun can(permission: String): Boolean = currentUser()?.hasPermission(permission) == true

    private suspend fun pullClients() {
        var offset = 0
        var maxUpdated: String? = null
        while (true) {
            val page = api.clients(
                updatedSince = stateStore.lastClientsSync(),
                limit = PAGE_SIZE,
                offset = offset,
            )
            page.items.forEach { dto ->
                maxUpdated = later(maxUpdated, dto.updatedAt)
                val existing = clientDao.findByServerId(dto.id)
                if (existing != null && existing.syncStatus != SyncStatus.SYNCED) return@forEach
                val localId = existing?.localId ?: "server-${dto.id}"
                clientDao.upsert(dto.toEntity(localId, existing))
                clientDao.replaceContacts(
                    localId,
                    dto.contacts.map {
                        ClientContactEntity(
                            clientLocalId = localId,
                            name = it.name,
                            phone = it.phone,
                            cellphone = it.cellphone,
                        )
                    },
                )
            }
            offset += page.items.size
            if (page.items.isEmpty() || offset >= page.total) break
        }
        maxUpdated?.let { stateStore.setLastClientsSync(it) }
    }

    private suspend fun pullAnimals() {
        var offset = 0
        var maxUpdated: String? = null
        while (true) {
            val page = api.animals(
                updatedSince = stateStore.lastAnimalsSync(),
                limit = PAGE_SIZE,
                offset = offset,
            )
            page.items.forEach { dto ->
                maxUpdated = later(maxUpdated, dto.updatedAt)
                val existing = animalDao.findByServerId(dto.id)
                if (existing != null && existing.syncStatus != SyncStatus.SYNCED) return@forEach
                val ownerLocalId = ownerLocalId(dto.ownerId)
                animalDao.upsert(
                    dto.toEntity(existing?.localId ?: "server-${dto.id}", ownerLocalId, existing),
                )
            }
            offset += page.items.size
            if (page.items.isEmpty() || offset >= page.total) break
        }
        maxUpdated?.let { stateStore.setLastAnimalsSync(it) }
    }

    private suspend fun ownerLocalId(ownerServerId: Int): String {
        val existing = clientDao.findByServerId(ownerServerId)
        if (existing != null) return existing.localId
        // why: el animal importa aunque el rol no pueda listar clientes — #30
        val placeholderId = "server-$ownerServerId"
        val placeholder = ClientEntity(
            localId = placeholderId,
            serverId = ownerServerId,
            name = "Cliente #$ownerServerId",
            syncStatus = SyncStatus.SYNCED,
            updatedAt = System.currentTimeMillis(),
        )
        clientDao.upsert(placeholder)
        return placeholderId
    }

    private fun later(current: String?, candidate: String): String? {
        if (candidate.isBlank()) return current
        if (current.isNullOrBlank()) return candidate
        // why: comparar ISO como string dejaba pasar "…00Z" por encima de "…00.500Z"; el cursor del
        // servidor tiene que ser el instante mayor real — #48
        val currentInstant = parseInstant(current)
        val candidateInstant = parseInstant(candidate)
        if (currentInstant == null || candidateInstant == null) return maxOf(current, candidate)
        return if (candidateInstant.isAfter(currentInstant)) candidate else current
    }

    private fun parseInstant(value: String): Instant? =
        runCatching { OffsetDateTime.parse(value).toInstant() }
            .getOrElse { runCatching { Instant.parse(value) }.getOrNull() }

    private suspend fun pushClient(op: PendingSyncOpEntity) {
        val stored = clientDao.get(op.entityLocalId)
        if (stored == null) {
            pendingOpDao.delete(op.id)
            return
        }
        val client = stored.client
        try {
            when (op.operation) {
                OP_DELETE -> {
                    client.serverId?.let { api.deleteClient(it) }
                    deleteLocalClient(client.localId)
                }
                OP_CREATE -> {
                    val created = api.createClient(op.idempotencyKey, client.toWriteDto(stored.contacts))
                    val newer = hasNewerPendingOp(op)
                    pendingOpDao.delete(op.id)
                    if (newer) {
                        clientDao.setServerId(client.localId, created.id)
                    } else {
                        clientDao.markSynced(client.localId, created.id)
                    }
                }
                OP_UPDATE -> {
                    val serverId = client.serverId
                    if (serverId == null) {
                        pendingOpDao.markAttempt(op.id, "Falta id de servidor")
                    } else {
                        api.updateClient(serverId, op.idempotencyKey, client.toWriteDto(stored.contacts))
                        val newer = hasNewerPendingOp(op)
                        pendingOpDao.delete(op.id)
                        if (!newer) {
                            clientDao.markStatus(client.localId, SyncStatus.SYNCED)
                        }
                    }
                }
            }
        } catch (error: HttpException) {
            if (op.operation == OP_DELETE && error.code() == HTTP_NOT_FOUND) {
                deleteLocalClient(client.localId)
                return
            }
            markConflict(ENTITY_CLIENT, client.localId, op, error)
        }
    }

    private suspend fun pushAnimal(op: PendingSyncOpEntity) {
        val animal = animalDao.get(op.entityLocalId)
        if (animal == null) {
            pendingOpDao.delete(op.id)
            return
        }
        val owner = clientDao.get(animal.ownerLocalId)
        val ownerServerId = owner?.client?.serverId
        if (op.operation != OP_DELETE && ownerServerId == null) {
            pendingOpDao.markAttempt(op.id, "Propietario pendiente de sincronizar")
            return
        }
        try {
            when (op.operation) {
                OP_DELETE -> {
                    animal.serverId?.let { api.deleteAnimal(it) }
                    deleteLocalAnimal(animal.localId)
                }
                OP_CREATE -> {
                    val created = api.createAnimal(op.idempotencyKey, animal.toWriteDto(ownerServerId!!))
                    val newer = hasNewerPendingOp(op)
                    pendingOpDao.delete(op.id)
                    if (newer) {
                        animalDao.setServerId(animal.localId, created.id)
                    } else {
                        animalDao.markSynced(animal.localId, created.id)
                    }
                }
                OP_UPDATE -> {
                    val serverId = animal.serverId
                    if (serverId == null || ownerServerId == null) {
                        pendingOpDao.markAttempt(op.id, "Falta id de servidor")
                    } else {
                        api.updateAnimal(serverId, op.idempotencyKey, animal.toWriteDto(ownerServerId))
                        val newer = hasNewerPendingOp(op)
                        pendingOpDao.delete(op.id)
                        if (!newer) {
                            animalDao.markStatus(animal.localId, SyncStatus.SYNCED)
                        }
                    }
                }
            }
        } catch (error: HttpException) {
            if (op.operation == OP_DELETE && error.code() == HTTP_NOT_FOUND) {
                deleteLocalAnimal(animal.localId)
                return
            }
            markConflict(ENTITY_ANIMAL, animal.localId, op, error)
        }
    }

    private suspend fun pushAppointment(op: PendingSyncOpEntity) {
        val stored = appointmentDao.get(op.entityLocalId) ?: run {
            pendingOpDao.delete(op.id)
            return
        }
        val appointment = if (stored.animalServerId == null) {
            animalDao.get(stored.animalLocalId)?.serverId?.let { serverId ->
                stored.copy(animalServerId = serverId)
            } ?: stored
        } else {
            stored
        }
        val serverId = appointment.serverId
        try {
            when (op.operation) {
                OP_DELETE -> pushDelete(appointment, serverId, op)
                OP_CREATE -> {
                    if (appointment.animalServerId == null) {
                        pendingOpDao.markAttempt(op.id, "Animal pendiente de sincronizar")
                        return
                    }
                    val created = api.createAppointment(op.idempotencyKey, appointment.toCreateDto())
                    val newer = hasNewerPendingOp(op)
                    pendingOpDao.delete(op.id)
                    appointmentDao.setServerId(appointment.localId, created.id)
                    if (!newer) {
                        appointmentDao.markSynced(appointment.localId, created.id)
                        if (appointment.status != AppointmentStatus.PENDING) {
                            api.transitionAppointment(
                                created.id,
                                AppointmentTransitionDto(appointment.status),
                            )
                            if (!hasNewerPendingOp(op)) {
                                appointmentDao.markSyncedStatus(appointment.localId, appointment.status)
                            }
                        }
                    }
                }
                OP_UPDATE -> {
                    if (serverId == null || appointment.animalServerId == null) {
                        pendingOpDao.markAttempt(op.id, "Cita pendiente de id de servidor")
                        return
                    }
                    api.updateAppointment(serverId, op.idempotencyKey, appointment.toUpdateDto())
                    val newer = hasNewerPendingOp(op)
                    pendingOpDao.delete(op.id)
                    if (!newer) {
                        appointmentDao.markStatus(appointment.localId, SyncStatus.SYNCED)
                    }
                }
                OP_TRANSITION -> {
                    if (serverId == null) {
                        pendingOpDao.markAttempt(op.id, "Cita pendiente de id de servidor")
                        return
                    }
                    api.transitionAppointment(serverId, AppointmentTransitionDto(appointment.status))
                    val newer = hasNewerPendingOp(op)
                    pendingOpDao.delete(op.id)
                    if (!newer) {
                        appointmentDao.markStatus(appointment.localId, SyncStatus.SYNCED)
                    }
                }
            }
        } catch (error: HttpException) {
            markConflict(ENTITY_APPOINTMENT, appointment.localId, op, error)
        }
    }

    private suspend fun pushExamName(op: PendingSyncOpEntity) {
        val name = clinicalCatalogDao.examName(op.entityLocalId) ?: run {
            pendingOpDao.delete(op.id)
            return
        }
        if (name.serverId != null) {
            pendingOpDao.delete(op.id)
            return
        }
        try {
            val created = api.createExamName(
                ExamNameWriteDto(name = name.name, price = name.price, categoryId = name.categoryId),
            )
            clinicalCatalogDao.markExamNameSynced(name.localId, created.id)
            pendingOpDao.delete(op.id)
        } catch (error: HttpException) {
            // why: un rechazo (403/404/422) no se reintenta en cada sync; queda visible con el
            // detalle del servidor hasta que el usuario corrija el nombre — #48
            stopOrRetry(op, error, "Error ${error.code()} al crear el nombre de examen")
        }
    }

    private suspend fun pushConsultation(op: PendingSyncOpEntity) {
        val row = consultationDao.get(op.entityLocalId) ?: run {
            pendingOpDao.delete(op.id)
            return
        }
        val animalServerId = animalServerId(row.animalLocalId, row.animalServerId)
        if (animalServerId == null) {
            pendingOpDao.markAttempt(op.id, "Animal pendiente de sincronizar")
            return
        }
        val appointmentServerId = row.appointmentLocalId?.let { appointmentDao.get(it)?.serverId }
        val payload = payloadOf(
            ConsultationWriteDto.serializer(),
            row.toWriteDto(appointmentServerId),
        )
        pushService(op, row.toService(), animalServerId, payload)
    }

    private suspend fun pushVaccine(op: PendingSyncOpEntity) {
        val row = vaccineDao.get(op.entityLocalId) ?: run {
            pendingOpDao.delete(op.id)
            return
        }
        val animalServerId = animalServerId(row.animalLocalId, row.animalServerId)
        if (animalServerId == null) {
            pendingOpDao.markAttempt(op.id, "Animal pendiente de sincronizar")
            return
        }
        val payload = payloadOf(
            VaccineWriteDto.serializer(),
            VaccineWriteDto(
                vaccineTypeId = row.vaccineTypeId,
                date = row.date,
                lot = row.lot,
                booster = row.booster,
                boosterFrequency = row.boosterFrequency,
                note = row.note,
                // why: la vacuna aplicada dentro de una consulta viaja enlazada — #48
                vaccineInConsultationId = row.vaccineInConsultationId,
            ),
        )
        pushService(op, row.toService(), animalServerId, payload)
    }

    private suspend fun pushExam(op: PendingSyncOpEntity) {
        val row = examDao.get(op.entityLocalId) ?: run {
            pendingOpDao.delete(op.id)
            return
        }
        val animalServerId = animalServerId(row.animalLocalId, row.animalServerId)
        if (animalServerId == null) {
            pendingOpDao.markAttempt(op.id, "Animal pendiente de sincronizar")
            return
        }
        val names = clinicalCatalogDao.examNames(examDao.nameLocalIds(row.localId))
        if (names.isEmpty()) {
            pendingOpDao.markAttempt(op.id, "El examen no tiene nombres de examen")
            return
        }
        val blockedName = names.filter { it.serverId == null }.firstNotNullOfOrNull { name ->
            pendingOpDao.forEntity(name.localId)
                .firstOrNull { it.entityType == ENTITY_EXAM_NAME && it.terminal }
                ?.let { name to it }
        }
        if (blockedName != null) {
            // why: un nombre rechazado (403/422) deja de reintentarse; el examen tiene que quedar
            // en conflicto con el detail para que la UI permita reintentar o corregir el nombre — #111
            val detail = blockedName.second.lastError?.takeIf { it.isNotBlank() }
                ?: "No se pudo crear el nombre de examen ${blockedName.first.name}"
            pendingOpDao.markTerminal(op.id, detail)
            examDao.markStatus(row.localId, SyncStatus.FAILED_CONFLICT)
            return
        }
        if (names.any { it.serverId == null }) {
            // why: el examen referencia nombres de examen creados offline; primero sube el catalogo — #12
            pendingOpDao.markAttempt(op.id, "Nombres de examen pendientes de sincronizar")
            return
        }
        val payload = payloadOf(
            ExamWriteDto.serializer(),
            ExamWriteDto(
                examNameIds = names.mapNotNull { it.serverId },
                examType = row.examType,
                date = row.date,
                note = row.note,
                // why: el examen pedido dentro de una consulta viaja enlazado — #48
                examInConsultationId = row.examInConsultationId,
            ),
        )
        pushService(op, row.toService(), animalServerId, payload)
    }

    private suspend fun animalServerId(localId: String, stored: Int?): Int? =
        stored ?: animalDao.get(localId)?.serverId

    /**
     * Envia una operacion clinica al endpoint por lotes del contrato. Cada resultado se aplica por
     * separado: `applied` marca sincronizado, `conflict` deja el estado visible y conserva el dato.
     */
    private suspend fun pushService(
        op: PendingSyncOpEntity,
        service: com.medvet.android.data.local.ServiceEntity,
        animalServerId: Int,
        payload: JsonObject,
    ) {
        val response = try {
            api.pushClinical(
                op.idempotencyKey,
                SyncPushRequestDto(
                    listOf(
                        SyncPushOperationDto(
                            localId = service.localId,
                            entity = service.serviceType,
                            op = op.operation,
                            animalId = animalServerId,
                            serverId = service.serverId,
                            payload = payload,
                        ),
                    ),
                ),
            )
        } catch (error: HttpException) {
            markServiceConflict(service, op, error)
            return
        }
        val result = response.results.firstOrNull { it.localId == service.localId }
        when (result?.status) {
            STATUS_APPLIED -> {
                val serverId = result.serverId
                if (serverId == null) {
                    pendingOpDao.markAttempt(op.id, "El servidor no devolvio el id")
                    return
                }
                val newer = hasNewerPendingOp(op)
                pendingOpDao.delete(op.id)
                if (newer) {
                    markServiceServerId(service, serverId)
                } else {
                    markServiceSynced(service, serverId)
                }
                // why: crear la consulta con appointment_id enlaza y marca la cita attended en una
                // sola transaccion; el reflejo local evita esperar al proximo pull — #48
                if (service.serviceType == ENTITY_CONSULTATION) {
                    consultationDao.get(service.localId)?.appointmentLocalId?.let { appointmentId ->
                        appointmentDao.markSyncedStatus(appointmentId, AppointmentStatus.ATTENDED)
                    }
                }
            }
            STATUS_CONFLICT, STATUS_REJECTED -> {
                val detail = result.detail ?: SYNC_REJECTED_DETAIL
                pendingOpDao.markTerminal(op.id, detail)
                markServiceStatus(service, SyncStatus.FAILED_CONFLICT)
            }
            else -> pendingOpDao.markAttempt(op.id, "Respuesta de sincronizacion vacia")
        }
    }

    private suspend fun markServiceServerId(
        service: com.medvet.android.data.local.ServiceEntity,
        serverId: Int,
    ) {
        when (service.serviceType) {
            ENTITY_CONSULTATION -> consultationDao.setServerId(service.localId, serverId)
            ENTITY_VACCINE -> vaccineDao.setServerId(service.localId, serverId)
            else -> examDao.setServerId(service.localId, serverId)
        }
    }

    private suspend fun markServiceSynced(
        service: com.medvet.android.data.local.ServiceEntity,
        serverId: Int,
    ) {
        when (service.serviceType) {
            ENTITY_CONSULTATION -> consultationDao.markSynced(service.localId, serverId)
            ENTITY_VACCINE -> vaccineDao.markSynced(service.localId, serverId)
            else -> examDao.markSynced(service.localId, serverId)
        }
    }

    private suspend fun markServiceStatus(
        service: com.medvet.android.data.local.ServiceEntity,
        status: SyncStatus,
    ) {
        when (service.serviceType) {
            ENTITY_CONSULTATION -> consultationDao.markStatus(service.localId, status)
            ENTITY_VACCINE -> vaccineDao.markStatus(service.localId, status)
            else -> examDao.markStatus(service.localId, status)
        }
    }

    private suspend fun markServiceConflict(
        service: com.medvet.android.data.local.ServiceEntity,
        op: PendingSyncOpEntity,
        error: HttpException,
    ) {
        val message = detailOf(error)
        if (isRetryable(error)) {
            pendingOpDao.markAttempt(op.id, message)
            throw IOException("Error ${error.code()} al sincronizar", error)
        }
        pendingOpDao.markTerminal(op.id, message)
        if (error.code() in CONFLICT_CODES) {
            markServiceStatus(service, SyncStatus.FAILED_CONFLICT)
        }
    }

    private suspend fun pushAttachment(op: PendingSyncOpEntity) {
        val exam = examDao.get(op.entityLocalId) ?: run {
            pendingOpDao.delete(op.id)
            return
        }
        if (exam.attachmentUploaded) {
            pendingOpDao.delete(op.id)
            return
        }
        val serverId = exam.serverId
        if (serverId == null) {
            pendingOpDao.markAttempt(op.id, "Examen pendiente de sincronizar")
            return
        }
        val path = exam.attachmentLocalPath
        val bytes = path?.let { attachmentStore.read(it) }
        if (path == null || bytes == null) {
            pendingOpDao.markAttempt(op.id, "Adjunto no encontrado en el dispositivo")
            return
        }
        val fileName = exam.attachmentName ?: attachmentStore.fileName(path)
        val part = MultipartBody.Part.createFormData(
            "file",
            fileName,
            bytes.toRequestBody(mediaTypeOf(fileName).toMediaType()),
        )
        try {
            val uploaded = api.uploadExamAttachment(serverId, part)
            examDao.markAttachmentUploaded(exam.localId, uploaded.attachmentName, uploaded.attachmentUrl)
            pendingOpDao.delete(op.id)
        } catch (error: HttpException) {
            // why: 413/422 (adjunto demasiado grande o formato invalido) no se arreglan reintentando;
            // el examen queda en conflicto y el usuario decide — #48
            stopOrRetry(op, error, "Error ${error.code()} al subir el adjunto")
            if (error.code() in CONFLICT_CODES) {
                examDao.markStatus(exam.localId, SyncStatus.FAILED_CONFLICT)
            }
        }
    }

    private fun mediaTypeOf(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }

    /**
     * Corta el reintento automatico cuando el servidor rechazo la operacion; conserva el `detail`
     * del error (400/403/404/413/422) en la cola para que la UI lo muestre — #48
     */
    private suspend fun stopOrRetry(op: PendingSyncOpEntity, error: HttpException, retryMessage: String) {
        val message = detailOf(error)
        if (error.code() == HTTP_UNAUTHORIZED) {
            // why: un 401 transitorio se resuelve con el refresh; no se quema la operacion — #48
            pendingOpDao.markAttempt(op.id, message)
            return
        }
        if (isRetryable(error)) {
            pendingOpDao.markAttempt(op.id, message)
            throw IOException(retryMessage, error)
        }
        pendingOpDao.markTerminal(op.id, message)
    }

    /** Mensaje del servidor; cae a `HTTP nnn` solo cuando el cuerpo no trae `detail`. */
    private fun detailOf(error: HttpException): String {
        val failure = error.toApiFailure()
        val detail = when (failure) {
            is ApiFailure.Conflict -> failure.detail
            is ApiFailure.Validation -> failure.detail
            is ApiFailure.BadRequest -> failure.detail
            is ApiFailure.Forbidden -> failure.detail
            is ApiFailure.NotFound -> failure.detail
            is ApiFailure.Server -> failure.detail
            else -> null
        }
        return detail?.takeIf { it.isNotBlank() } ?: "HTTP ${error.code()}"
    }

    private fun isRetryable(error: HttpException): Boolean =
        error.code() >= 500 || error.code() in RETRYABLE_CODES

    private suspend fun pushDelete(
        appointment: AppointmentEntity,
        serverId: Int?,
        op: PendingSyncOpEntity,
    ) {
        if (serverId == null) {
            appointmentDao.delete(appointment.localId)
            pendingOpDao.deleteForEntity(appointment.localId)
            return
        }
        val response = try {
            api.deleteAppointment(serverId)
        } catch (error: HttpException) {
            handleDeleteFailure(appointment.localId, op, error.code(), detailOf(error))
            return
        }
        if (response.isSuccessful) {
            // why: el backend responde 204 vacio al borrar y 200 {"result":"cancelled"} cuando la
            // cita tiene consulta; solo la segunda conserva la fila — #41
            val body = response.body()
            if (body?.result == DELETE_CANCELLED) {
                appointmentDao.markSyncedStatus(appointment.localId, AppointmentStatus.CANCELLED)
            } else {
                appointmentDao.delete(appointment.localId)
            }
            pendingOpDao.deleteForEntity(appointment.localId)
            return
        }
        handleDeleteFailure(
            appointment.localId,
            op,
            response.code(),
            "HTTP ${response.code()}",
        )
    }

    private suspend fun handleDeleteFailure(
        appointmentLocalId: String,
        op: PendingSyncOpEntity,
        code: Int,
        detail: String,
    ) {
        if (code == HTTP_NOT_FOUND) {
            appointmentDao.delete(appointmentLocalId)
            pendingOpDao.deleteForEntity(appointmentLocalId)
            return
        }
        if (code == HTTP_UNAUTHORIZED) {
            pendingOpDao.markAttempt(op.id, detail)
            return
        }
        if (code >= 500 || code in RETRYABLE_CODES) {
            pendingOpDao.markAttempt(op.id, detail)
            throw IOException("Error $code al borrar la cita")
        }
        pendingOpDao.markTerminal(op.id, detail)
        if (code in CONFLICT_CODES) {
            appointmentDao.markStatus(appointmentLocalId, SyncStatus.FAILED_CONFLICT)
        }
    }

    private suspend fun hasNewerPendingOp(op: PendingSyncOpEntity): Boolean =
        pendingOpDao.forEntity(op.entityLocalId).any {
            it.id != op.id || it.idempotencyKey != op.idempotencyKey
        }

    private suspend fun deleteLocalClient(localId: String) {
        animalDao.deleteByOwner(localId)
        clientDao.delete(localId)
        pendingOpDao.deleteForEntity(localId)
    }

    private suspend fun deleteLocalAnimal(localId: String) {
        animalDao.delete(localId)
        pendingOpDao.deleteForEntity(localId)
    }

    private suspend fun markConflict(
        entityType: String,
        localId: String,
        op: PendingSyncOpEntity,
        error: HttpException,
    ) {
        val message = detailOf(error)
        if (error.code() == HTTP_UNAUTHORIZED) {
            pendingOpDao.markAttempt(op.id, message)
            return
        }
        if (isRetryable(error)) {
            pendingOpDao.markAttempt(op.id, message)
            throw IOException("Error ${error.code()} al sincronizar", error)
        }
        pendingOpDao.markTerminal(op.id, message)
        if (error.code() !in CONFLICT_CODES) return
        when (entityType) {
            ENTITY_CLIENT -> clientDao.markStatus(localId, SyncStatus.FAILED_CONFLICT)
            ENTITY_ANIMAL -> animalDao.markStatus(localId, SyncStatus.FAILED_CONFLICT)
            else -> appointmentDao.markStatus(localId, SyncStatus.FAILED_CONFLICT)
        }
    }

    private fun ClientDto.toEntity(localId: String, existing: ClientEntity?) = ClientEntity(
        localId = localId,
        serverId = id,
        name = name,
        cedula = cedula,
        email = email,
        phone = phone,
        cellphone = cellphone,
        zipcode = zipcode,
        street = street,
        streetComplement = streetComplement,
        number = number,
        district = district,
        city = city,
        state = state,
        country = country,
        note = note,
        syncStatus = SyncStatus.SYNCED,
        updatedAt = existing?.updatedAt ?: System.currentTimeMillis(),
    )

    private fun AnimalDto.toEntity(
        localId: String,
        ownerLocalId: String,
        existing: AnimalEntity?,
    ) = AnimalEntity(
        localId = localId,
        serverId = id,
        ownerLocalId = ownerLocalId,
        specieId = specieId,
        breedId = breedId,
        colorId = colorId,
        name = name,
        sex = sex,
        fur = fur,
        birthdate = birthdate,
        spayNeuter = spayNeuter,
        spayNeuterDate = spayNeuterDate,
        microchip = microchip,
        isDeceased = isDeceased,
        note = note,
        syncStatus = SyncStatus.SYNCED,
        updatedAt = existing?.updatedAt ?: System.currentTimeMillis(),
    )

    private fun ClientEntity.toWriteDto(contacts: List<ClientContactEntity>) = ClientWriteDto(
        name = name,
        cedula = cedula.ifBlank { null },
        email = email,
        phone = phone,
        cellphone = cellphone,
        zipcode = zipcode,
        street = street,
        streetComplement = streetComplement,
        number = number,
        district = district,
        city = city,
        state = state,
        country = country,
        note = note,
        contacts = contacts.map { ContactDto(name = it.name, phone = it.phone, cellphone = it.cellphone) },
    )

    private fun AnimalEntity.toWriteDto(ownerServerId: Int) = AnimalWriteDto(
        ownerId = ownerServerId,
        specieId = specieId,
        breedId = breedId,
        colorId = colorId,
        name = name,
        sex = sex,
        fur = fur,
        birthdate = birthdate,
        spayNeuter = spayNeuter,
        spayNeuterDate = spayNeuterDate,
        microchip = microchip,
        isDeceased = isDeceased,
        note = note,
    )

    companion object {
        const val ENTITY_CLIENT = "client"
        const val ENTITY_ANIMAL = "animal"
        const val ENTITY_APPOINTMENT = "appointment"
        const val ENTITY_CONSULTATION = "consultation"
        const val ENTITY_VACCINE = "vaccine"
        const val ENTITY_EXAM = "exam"
        const val ENTITY_EXAM_NAME = "exam_name"
        const val ENTITY_EXAM_ATTACHMENT = "exam_attachment"
        const val OP_CREATE = "create"
        const val OP_UPDATE = "update"
        const val OP_DELETE = "delete"
        const val OP_TRANSITION = "transition"

        private const val STATUS_APPLIED = "applied"
        private const val STATUS_CONFLICT = "conflict"
        private const val STATUS_REJECTED = "rejected"
        private const val SYNC_REJECTED_DETAIL = "El servidor rechazo la operacion"
        private const val CATEGORY_UNKNOWN = 0
        private const val PAGE_SIZE = 200
        private const val WEEK_DAYS = 7L
        private const val DELETE_CANCELLED = "cancelled"
        private const val NO_SERVER_ID = -1
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_NOT_FOUND = 404

        /** El servidor rechazo el dato: no se reintenta solo y la fila queda en conflicto. */
        private val CONFLICT_CODES = setOf(400, 403, 404, 409, 413, 422)

        /** Errores transitorios: se conserva la operacion y el worker reintenta con backoff. */
        private val RETRYABLE_CODES = setOf(408, 425, 429)
    }
}
