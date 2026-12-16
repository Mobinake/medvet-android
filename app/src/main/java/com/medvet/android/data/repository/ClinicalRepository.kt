package com.medvet.android.data.repository

import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.core.sync.SyncTrigger
import com.medvet.android.data.local.ClinicalCatalogDao
import com.medvet.android.data.local.ConsultationDao
import com.medvet.android.data.local.ConsultationEntity
import com.medvet.android.data.local.ConsultationTypeEntity
import com.medvet.android.data.local.ExamCategoryEntity
import com.medvet.android.data.local.ExamDao
import com.medvet.android.data.local.ExamEntity
import com.medvet.android.data.local.ExamNameEntity
import com.medvet.android.data.local.ExamNameRefEntity
import com.medvet.android.data.local.PendingOpDao
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.local.TimelineDao
import com.medvet.android.data.local.TimelineRow
import com.medvet.android.data.local.VaccineDao
import com.medvet.android.data.local.VaccineEntity
import com.medvet.android.data.local.VaccineTypeEntity
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

data class ConsultationDraft(
    val animalLocalId: String,
    val consultationTypeId: Int,
    val date: String,
    val title: String = "",
    val temperature: String? = null,
    val bodyweight: String? = null,
    val bodyCondition: String = "0",
    val hydration: String = "",
    val mucousMembrane: String = "",
    val palpableThyroid: String = "",
    val palpableThyroidNote: String = "",
    val auscultation: String = "",
    val auscultationNote: String = "",
    val abdominalPalpation: String = "",
    val abdominalPalpationNote: String = "",
    val additionalFindings: String = "",
    val indications: String = "",
    val appointmentLocalId: String? = null,
)

data class VaccineDraft(
    val animalLocalId: String,
    val vaccineTypeId: Int,
    val date: String,
    val lot: String = "",
    val boosterFrequency: String = BOOSTER_CUSTOM,
    val booster: String? = null,
    val note: String = "",
)

data class ExamDraft(
    val animalLocalId: String,
    val date: String,
    val examNameLocalIds: List<String>,
    val examType: String = EXAM_TYPE_COLLECT,
    val note: String = "",
    val attachmentLocalPath: String? = null,
    val attachmentName: String? = null,
)

const val BOOSTER_CUSTOM = "custom"
const val EXAM_TYPE_COLLECT = "collect"
const val EXAM_TYPE_REQUEST = "request"
const val EXAM_TYPE_ANNEX = "annex"

private const val ERROR_PRICE = "El precio debe ser un número mayor o igual a 0."

val BOOSTER_FREQUENCIES = listOf("15d", "30d", "1y", "daily", BOOSTER_CUSTOM)

/**
 * Normaliza un precio escrito a mano ("150", "150,5", " 150.555 ") a dos decimales.
 * Devuelve null cuando no es un numero valido o es negativo.
 */
fun normalizePriceOrNull(price: String): String? {
    val text = price.trim().replace(',', '.')
    if (text.isBlank()) return "0.00"
    val value = text.toBigDecimalOrNull() ?: return null
    if (value.signum() < 0) return null
    return value.setScale(2, RoundingMode.HALF_UP).toPlainString()
}

fun formatMoney(value: BigDecimal): String = value.setScale(2, RoundingMode.HALF_UP).toPlainString()

fun boosterDate(date: String, frequency: String): String? {
    val base = runCatching { LocalDate.parse(date) }.getOrNull() ?: return null
    return when (frequency) {
        "15d" -> base.plusDays(15)
        "30d" -> base.plusDays(30)
        "daily" -> base.plusDays(1)
        "1y" -> base.plusYears(1)
        else -> null
    }?.toString()
}

@Singleton
class ClinicalCatalogRepository @Inject constructor(
    private val dao: ClinicalCatalogDao,
    private val pendingOpDao: PendingOpDao,
    private val scheduler: SyncTrigger,
) {
    fun consultationTypes(): Flow<List<ConsultationTypeEntity>> = dao.observeConsultationTypes()

    fun vaccineTypes(specieId: Int): Flow<List<VaccineTypeEntity>> = dao.observeVaccineTypes(specieId)

    fun examCategories(): Flow<List<ExamCategoryEntity>> = dao.observeExamCategories()

    fun examNames(): Flow<List<ExamNameEntity>> = dao.observeExamNames()

    fun failedExamNames(): Flow<List<PendingSyncOpEntity>> =
        pendingOpDao.observeFailedOps(SyncEngine.ENTITY_EXAM_NAME)

    suspend fun quickCreateExamName(name: String, price: String, categoryId: Int): Result<String> {
        // why: un precio no numerico o con mas de 2 decimales rompia el cobro al guardar — #49
        val normalizedPrice = normalizePriceOrNull(price)
            ?: return Result.failure(IllegalStateException(ERROR_PRICE))
        val localId = UUID.randomUUID().toString()
        dao.upsertExamName(
            ExamNameEntity(
                localId = localId,
                name = name.trim(),
                price = normalizedPrice,
                categoryId = categoryId,
            ),
        )
        enqueueExamName(localId)
        scheduler.requestSync()
        return Result.success(localId)
    }

    /** Reintenta subir un nombre de examen rechazado sin tener que recrearlo. */
    suspend fun retryExamName(localId: String) {
        val existing = dao.examName(localId) ?: return
        if (existing.serverId != null) return
        enqueueExamName(localId)
        scheduler.requestSync()
    }

    /** Corrige un nombre de examen rechazado y lo reenvia con los datos nuevos. */
    suspend fun updateExamName(
        localId: String,
        name: String,
        price: String,
        categoryId: Int,
    ): Result<Unit> {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return Result.failure(IllegalStateException(ERROR_NAME))
        val normalizedPrice = normalizePriceOrNull(price)
            ?: return Result.failure(IllegalStateException(ERROR_PRICE))
        val existing = dao.examName(localId)
            ?: return Result.failure(IllegalStateException(ERROR_UNAVAILABLE))
        if (existing.serverId != null) return Result.success(Unit)
        dao.upsertExamName(
            existing.copy(name = trimmed, price = normalizedPrice, categoryId = categoryId),
        )
        enqueueExamName(localId)
        scheduler.requestSync()
        return Result.success(Unit)
    }

    private suspend fun enqueueExamName(localId: String) {
        pendingOpDao.forEntity(localId)
            .filter { it.entityType == SyncEngine.ENTITY_EXAM_NAME }
            .forEach { pendingOpDao.delete(it.id) }
        pendingOpDao.insert(
            PendingSyncOpEntity(
                id = UUID.randomUUID().toString(),
                entityType = SyncEngine.ENTITY_EXAM_NAME,
                entityLocalId = localId,
                operation = SyncEngine.OP_CREATE,
                idempotencyKey = UUID.randomUUID().toString(),
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    private companion object {
        const val ERROR_NAME = "Completá el nombre del examen."
        const val ERROR_UNAVAILABLE = "El examen ya no está disponible."
    }
}

@Singleton
class ClinicalRepository @Inject constructor(
    private val consultationDao: ConsultationDao,
    private val vaccineDao: VaccineDao,
    private val examDao: ExamDao,
    private val timelineDao: TimelineDao,
    private val catalogDao: ClinicalCatalogDao,
    private val pendingOpDao: PendingOpDao,
    private val scheduler: SyncTrigger,
    private val appointments: AppointmentRepository,
) {
    fun observeTimeline(animalLocalId: String): Flow<List<TimelineRow>> =
        timelineDao.observeTimeline(animalLocalId)

    fun observeExamBoosters(): Flow<List<VaccineEntity>> = vaccineDao.observeBoosters()

    suspend fun consultation(localId: String): ConsultationEntity? = consultationDao.get(localId)

    suspend fun vaccine(localId: String): VaccineEntity? = vaccineDao.get(localId)

    suspend fun exam(localId: String): ExamEntity? = examDao.get(localId)

    suspend fun examNamesFor(examLocalId: String): List<ExamNameEntity> {
        val ids = examDao.nameLocalIds(examLocalId)
        // why: Room no acepta IN () y un examen recien creado puede no tener refs — #49
        if (ids.isEmpty()) return emptyList()
        return catalogDao.examNames(ids)
    }

    suspend fun saveConsultation(draft: ConsultationDraft): Result<String> {
        val type = catalogDao.consultationType(draft.consultationTypeId)
            ?: return Result.failure(IllegalStateException("El tipo de consulta no está disponible."))
        val localId = UUID.randomUUID().toString()
        consultationDao.upsert(
            ConsultationEntity(
                localId = localId,
                animalLocalId = draft.animalLocalId,
                date = draft.date,
                serviceCost = type.price,
                syncStatus = SyncStatus.PENDING_CREATE,
                updatedAt = System.currentTimeMillis(),
                consultationTypeId = type.id,
                consultationTypeName = type.name,
                appointmentLocalId = draft.appointmentLocalId,
                title = draft.title.trim(),
                temperature = draft.temperature,
                bodyweight = draft.bodyweight,
                bodyCondition = draft.bodyCondition,
                hydration = draft.hydration,
                mucousMembrane = draft.mucousMembrane,
                palpableThyroid = draft.palpableThyroid,
                palpableThyroidNote = draft.palpableThyroidNote.trim(),
                auscultation = draft.auscultation,
                auscultationNote = draft.auscultationNote.trim(),
                abdominalPalpation = draft.abdominalPalpation,
                abdominalPalpationNote = draft.abdominalPalpationNote.trim(),
                additionalFindings = draft.additionalFindings.trim(),
                indications = draft.indications.trim(),
            ),
        )
        val appointmentLocalId = draft.appointmentLocalId
        if (appointmentLocalId == null || appointments.get(appointmentLocalId)?.serverId == null) {
            enqueue(localId, SyncEngine.ENTITY_CONSULTATION)
            return Result.success(localId)
        }
        // why: con la cita ya en el servidor, attend() crea y enlaza la consulta en una sola
        // transaccion; encolar tambien /sync/push hacia que ambos endpoints compitieran por la
        // misma cita y el segundo devolviera 409 — #111
        if (!attend(appointmentLocalId, localId)) {
            enqueue(localId, SyncEngine.ENTITY_CONSULTATION)
        }
        return Result.success(localId)
    }

    /**
     * Intenta crear la consulta y atender la cita en una sola llamada (`POST /appointments/{id}/attend`).
     *
     * why: el servidor enlaza la consulta y marca la cita atendida en la misma transaccion; si no hay
     * red la creacion queda encolada con `appointment_id` y el sync hace lo mismo despues — #48
     */
    private suspend fun attend(appointmentLocalId: String, consultationLocalId: String): Boolean {
        val row = consultationDao.get(consultationLocalId) ?: return false
        return appointments.attend(appointmentLocalId, row.toWriteDto(appointmentServerId = null))
            .onSuccess { attended ->
                consultationDao.markSynced(consultationLocalId, attended.consultation.id)
                pendingOpDao.deleteForEntity(consultationLocalId)
            }
            .isSuccess
        // onFailure: quien llama encola la operacion para que el sync la resuelva o muestre el
        // conflicto en la cola con el detail del servidor
    }

    suspend fun saveVaccine(draft: VaccineDraft): Result<String> {
        val type = catalogDao.vaccineType(draft.vaccineTypeId)
            ?: return Result.failure(IllegalStateException("El tipo de vacuna no está disponible."))
        val localId = UUID.randomUUID().toString()
        val booster = if (draft.boosterFrequency == BOOSTER_CUSTOM) {
            draft.booster
        } else {
            boosterDate(draft.date, draft.boosterFrequency)
        }
        vaccineDao.upsert(
            VaccineEntity(
                localId = localId,
                animalLocalId = draft.animalLocalId,
                date = draft.date,
                serviceCost = type.price,
                syncStatus = SyncStatus.PENDING_CREATE,
                updatedAt = System.currentTimeMillis(),
                vaccineTypeId = type.id,
                vaccineTypeName = type.name,
                lot = draft.lot.trim(),
                booster = booster,
                boosterFrequency = draft.boosterFrequency,
                note = draft.note.trim(),
            ),
        )
        enqueue(localId, SyncEngine.ENTITY_VACCINE)
        return Result.success(localId)
    }

    suspend fun saveExam(draft: ExamDraft): Result<String> {
        if (draft.examNameLocalIds.isEmpty()) {
            return Result.failure(IllegalStateException("Elegí al menos un examen."))
        }
        val names = catalogDao.examNames(draft.examNameLocalIds)
        if (names.isEmpty()) {
            return Result.failure(IllegalStateException("Los exámenes elegidos ya no están disponibles."))
        }
        val localId = UUID.randomUUID().toString()
        // why: request/annex no cobran, collect suma el precio de cada examen — contrato fase 3
        val cost = if (draft.examType == EXAM_TYPE_COLLECT) {
            names.fold(BigDecimal.ZERO) { total, name -> total + parseMoney(name.price) }
                .setScale(2, RoundingMode.HALF_UP)
                .toPlainString()
        } else {
            "0.00"
        }
        examDao.upsert(
            ExamEntity(
                localId = localId,
                animalLocalId = draft.animalLocalId,
                date = draft.date,
                serviceCost = cost,
                paid = cost == "0.00",
                syncStatus = SyncStatus.PENDING_CREATE,
                updatedAt = System.currentTimeMillis(),
                examType = draft.examType,
                note = draft.note.trim(),
                attachmentName = draft.attachmentName,
                attachmentLocalPath = draft.attachmentLocalPath,
                attachmentUploaded = false,
            ),
        )
        examDao.insertRefs(
            names.map { ExamNameRefEntity(localId, it.localId, it.price) },
        )
        enqueue(localId, SyncEngine.ENTITY_EXAM)
        if (draft.attachmentLocalPath != null) {
            enqueue(localId, SyncEngine.ENTITY_EXAM_ATTACHMENT)
        }
        return Result.success(localId)
    }

    suspend fun retry(kind: String, localId: String) {
        if (kind == SyncEngine.ENTITY_EXAM) {
            retryExam(localId)
            return
        }
        when (kind) {
            SyncEngine.ENTITY_CONSULTATION -> consultationDao.markStatus(localId, SyncStatus.PENDING_CREATE)
            SyncEngine.ENTITY_VACCINE -> vaccineDao.markStatus(localId, SyncStatus.PENDING_CREATE)
        }
        // why: la operacion vieja quedo terminal con el error; se reemplaza solo esa para no perder
        // el adjunto pendiente del mismo examen — #48
        pendingOpDao.forEntity(localId)
            .filter { it.entityType == kind }
            .forEach { pendingOpDao.delete(it.id) }
        enqueue(localId, kind)
        scheduler.requestSync()
    }

    /**
     * Si el examen ya existe en el servidor el conflicto viene del adjunto rechazado: se reencola
     * solo la subida sobre ese `serverId` en vez de crear un examen duplicado — #111
     */
    private suspend fun retryExam(localId: String) {
        val exam = examDao.get(localId) ?: run {
            scheduler.requestSync()
            return
        }
        val attachmentPending = exam.attachmentLocalPath != null && !exam.attachmentUploaded
        if (exam.serverId != null) {
            pendingOpDao.forEntity(localId).forEach { pendingOpDao.delete(it.id) }
            examDao.markStatus(
                localId,
                if (attachmentPending) SyncStatus.PENDING_UPDATE else SyncStatus.SYNCED,
            )
            if (attachmentPending) {
                enqueue(localId, SyncEngine.ENTITY_EXAM_ATTACHMENT)
            }
            scheduler.requestSync()
            return
        }
        examDao.markStatus(localId, SyncStatus.PENDING_CREATE)
        pendingOpDao.forEntity(localId)
            .filter { op ->
                op.entityType == SyncEngine.ENTITY_EXAM ||
                    (attachmentPending && op.entityType == SyncEngine.ENTITY_EXAM_ATTACHMENT)
            }
            .forEach { pendingOpDao.delete(it.id) }
        examDao.nameLocalIds(localId).forEach { nameLocalId ->
            val name = catalogDao.examName(nameLocalId) ?: return@forEach
            if (name.serverId != null) return@forEach
            val failedName = pendingOpDao.forEntity(nameLocalId).any {
                it.entityType == SyncEngine.ENTITY_EXAM_NAME && it.terminal
            }
            if (failedName) {
                pendingOpDao.forEntity(nameLocalId)
                    .filter { it.entityType == SyncEngine.ENTITY_EXAM_NAME }
                    .forEach { pendingOpDao.delete(it.id) }
                enqueue(nameLocalId, SyncEngine.ENTITY_EXAM_NAME)
            }
        }
        enqueue(localId, SyncEngine.ENTITY_EXAM)
        if (attachmentPending) {
            enqueue(localId, SyncEngine.ENTITY_EXAM_ATTACHMENT)
        }
        scheduler.requestSync()
    }

    private suspend fun enqueue(localId: String, entityType: String) {
        val current = pendingOpDao.forEntity(localId).firstOrNull { it.entityType == entityType }
        if (current != null) return
        pendingOpDao.insert(
            PendingSyncOpEntity(
                id = UUID.randomUUID().toString(),
                entityType = entityType,
                entityLocalId = localId,
                operation = SyncEngine.OP_CREATE,
                idempotencyKey = UUID.randomUUID().toString(),
                createdAt = System.currentTimeMillis(),
                attempts = 0,
            ),
        )
        scheduler.requestSync()
    }

    private fun parseMoney(value: String): BigDecimal =
        runCatching { BigDecimal(value) }.getOrDefault(BigDecimal.ZERO)
}
