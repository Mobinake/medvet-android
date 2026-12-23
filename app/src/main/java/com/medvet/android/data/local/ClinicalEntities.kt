package com.medvet.android.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Campos comunes de un servicio clinico (tabla unica de herencia en el servidor).
 * Las tres tablas locales repiten el bloque para que Room no necesite herencia.
 */
interface ServiceRecord {
    val localId: String
    val serverId: Int?
    val animalLocalId: String
    val animalServerId: Int?
    val serviceType: String
    val date: String
    val serviceCost: String?
    val paid: Boolean
    val serverCreatedAt: String?
    val serverUpdatedAt: String?
    val syncStatus: SyncStatus
    val updatedAt: Long
}

data class ServiceEntity(
    override val localId: String,
    override val serverId: Int? = null,
    override val animalLocalId: String,
    override val animalServerId: Int? = null,
    override val serviceType: String,
    override val date: String,
    override val serviceCost: String? = null,
    override val paid: Boolean = false,
    override val serverCreatedAt: String? = null,
    override val serverUpdatedAt: String? = null,
    override val syncStatus: SyncStatus = SyncStatus.PENDING_CREATE,
    override val updatedAt: Long = 0L,
) : ServiceRecord

@Entity(tableName = "consultation_types")
data class ConsultationTypeEntity(
    @PrimaryKey val id: Int,
    val name: String,
    val price: String = "0.00",
)

@Entity(tableName = "vaccine_types", indices = [Index("vaccineForId")])
data class VaccineTypeEntity(
    @PrimaryKey val id: Int,
    val name: String,
    val price: String = "0.00",
    val vaccineForId: Int? = null,
    val boosterFrequency: String = BOOSTER_CUSTOM,
)

@Entity(tableName = "exam_categories")
data class ExamCategoryEntity(
    @PrimaryKey val id: Int,
    val name: String,
)

@Entity(tableName = "exam_names", indices = [Index("categoryId"), Index("serverId")])
data class ExamNameEntity(
    @PrimaryKey val localId: String,
    val serverId: Int? = null,
    val name: String,
    val price: String = "0.00",
    val categoryId: Int,
)

private const val BOOSTER_CUSTOM = "custom"

@Entity(
    tableName = "consultations",
    indices = [Index("animalLocalId"), Index("serverId"), Index("date")],
    foreignKeys = [
        ForeignKey(
            entity = AnimalEntity::class,
            parentColumns = ["localId"],
            childColumns = ["animalLocalId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ConsultationEntity(
    @PrimaryKey override val localId: String,
    override val serverId: Int? = null,
    override val animalLocalId: String,
    override val animalServerId: Int? = null,
    override val serviceType: String = "consultation",
    override val date: String,
    override val serviceCost: String? = null,
    override val paid: Boolean = false,
    override val serverCreatedAt: String? = null,
    override val serverUpdatedAt: String? = null,
    override val syncStatus: SyncStatus = SyncStatus.PENDING_CREATE,
    override val updatedAt: Long = 0L,
    val consultationTypeId: Int,
    val consultationTypeName: String = "",
    val appointmentLocalId: String? = null,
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
) : ServiceRecord

@Entity(
    tableName = "vaccines",
    indices = [Index("animalLocalId"), Index("serverId"), Index("date"), Index("booster")],
    foreignKeys = [
        ForeignKey(
            entity = AnimalEntity::class,
            parentColumns = ["localId"],
            childColumns = ["animalLocalId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class VaccineEntity(
    @PrimaryKey override val localId: String,
    override val serverId: Int? = null,
    override val animalLocalId: String,
    override val animalServerId: Int? = null,
    override val serviceType: String = "vaccine",
    override val date: String,
    override val serviceCost: String? = null,
    override val paid: Boolean = false,
    override val serverCreatedAt: String? = null,
    override val serverUpdatedAt: String? = null,
    override val syncStatus: SyncStatus = SyncStatus.PENDING_CREATE,
    override val updatedAt: Long = 0L,
    val vaccineTypeId: Int,
    val vaccineTypeName: String = "",
    val vaccineInConsultationId: Int? = null,
    val lot: String = "",
    val booster: String? = null,
    val boosterFrequency: String = BOOSTER_CUSTOM,
    val note: String = "",
) : ServiceRecord

@Entity(
    tableName = "exams",
    indices = [Index("animalLocalId"), Index("serverId"), Index("date")],
    foreignKeys = [
        ForeignKey(
            entity = AnimalEntity::class,
            parentColumns = ["localId"],
            childColumns = ["animalLocalId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ExamEntity(
    @PrimaryKey override val localId: String,
    override val serverId: Int? = null,
    override val animalLocalId: String,
    override val animalServerId: Int? = null,
    override val serviceType: String = "exam",
    override val date: String,
    override val serviceCost: String? = null,
    override val paid: Boolean = false,
    override val serverCreatedAt: String? = null,
    override val serverUpdatedAt: String? = null,
    override val syncStatus: SyncStatus = SyncStatus.PENDING_CREATE,
    override val updatedAt: Long = 0L,
    val examType: String = "collect",
    val note: String = "",
    val examInConsultationId: Int? = null,
    val attachmentName: String? = null,
    val attachmentLocalPath: String? = null,
    val attachmentUrl: String? = null,
    val attachmentUploaded: Boolean = false,
) : ServiceRecord

@Entity(
    tableName = "exam_name_refs",
    primaryKeys = ["examLocalId", "examNameLocalId"],
    indices = [Index("examLocalId"), Index("examNameLocalId")],
    foreignKeys = [
        ForeignKey(
            entity = ExamEntity::class,
            parentColumns = ["localId"],
            childColumns = ["examLocalId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ExamNameEntity::class,
            parentColumns = ["localId"],
            childColumns = ["examNameLocalId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ExamNameRefEntity(
    val examLocalId: String,
    val examNameLocalId: String,
    val price: String = "0.00",
)

/** Fila unica de la historia clinica: consulta, vacuna o examen ya normalizados para la lista. */
data class TimelineRow(
    val kind: String,
    val localId: String,
    val serverId: Int? = null,
    val date: String,
    val title: String = "",
    val detail: String = "",
    val serviceCost: String? = null,
    val paid: Boolean = false,
    val syncStatus: String = "SYNCED",
)

/** Servicio clinico asociado a un animal del cliente para la pestaña Servicios. */
data class ClientServiceRow(
    val kind: String,
    val localId: String,
    val serverId: Int? = null,
    val animalLocalId: String,
    val animalName: String,
    val date: String,
    val title: String = "",
    val detail: String = "",
    val lot: String? = null,
    val boosterDate: String? = null,
    val serviceCost: String? = null,
    val paid: Boolean = false,
    val syncStatus: String = "SYNCED",
)

fun ConsultationEntity.toService() = ServiceEntity(
    localId = localId,
    serverId = serverId,
    animalLocalId = animalLocalId,
    animalServerId = animalServerId,
    serviceType = serviceType,
    date = date,
    serviceCost = serviceCost,
    paid = paid,
    serverCreatedAt = serverCreatedAt,
    serverUpdatedAt = serverUpdatedAt,
    syncStatus = syncStatus,
    updatedAt = updatedAt,
)

fun VaccineEntity.toService() = ServiceEntity(
    localId = localId,
    serverId = serverId,
    animalLocalId = animalLocalId,
    animalServerId = animalServerId,
    serviceType = serviceType,
    date = date,
    serviceCost = serviceCost,
    paid = paid,
    serverCreatedAt = serverCreatedAt,
    serverUpdatedAt = serverUpdatedAt,
    syncStatus = syncStatus,
    updatedAt = updatedAt,
)

fun ExamEntity.toService() = ServiceEntity(
    localId = localId,
    serverId = serverId,
    animalLocalId = animalLocalId,
    animalServerId = animalServerId,
    serviceType = serviceType,
    date = date,
    serviceCost = serviceCost,
    paid = paid,
    serverCreatedAt = serverCreatedAt,
    serverUpdatedAt = serverUpdatedAt,
    syncStatus = syncStatus,
    updatedAt = updatedAt,
)
