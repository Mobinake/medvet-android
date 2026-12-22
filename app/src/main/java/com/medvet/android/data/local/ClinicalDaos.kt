package com.medvet.android.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ClinicalCatalogDao {
    @Query("SELECT * FROM consultation_types ORDER BY name")
    fun observeConsultationTypes(): Flow<List<ConsultationTypeEntity>>

    @Query("SELECT * FROM consultation_types WHERE id = :id")
    suspend fun consultationType(id: Int): ConsultationTypeEntity?

    @Upsert
    suspend fun upsertConsultationTypes(items: List<ConsultationTypeEntity>)

    @Query("SELECT * FROM vaccine_types WHERE vaccineForId IS NULL OR vaccineForId = :specieId ORDER BY name")
    fun observeVaccineTypes(specieId: Int): Flow<List<VaccineTypeEntity>>

    @Query("SELECT * FROM vaccine_types WHERE id = :id")
    suspend fun vaccineType(id: Int): VaccineTypeEntity?

    @Upsert
    suspend fun upsertVaccineTypes(items: List<VaccineTypeEntity>)

    @Query("SELECT * FROM exam_categories ORDER BY name")
    fun observeExamCategories(): Flow<List<ExamCategoryEntity>>

    @Query("SELECT * FROM exam_categories WHERE id = :id")
    suspend fun examCategory(id: Int): ExamCategoryEntity?

    @Upsert
    suspend fun upsertExamCategories(items: List<ExamCategoryEntity>)

    @Query("SELECT * FROM exam_names ORDER BY name")
    fun observeExamNames(): Flow<List<ExamNameEntity>>

    @Query("SELECT * FROM exam_names WHERE categoryId = :categoryId ORDER BY name")
    fun observeExamNames(categoryId: Int): Flow<List<ExamNameEntity>>

    @Query("SELECT * FROM exam_names WHERE localId = :localId")
    suspend fun examName(localId: String): ExamNameEntity?

    @Query("SELECT * FROM exam_names WHERE localId IN (:localIds)")
    suspend fun examNames(localIds: List<String>): List<ExamNameEntity>

    @Query("SELECT * FROM exam_names WHERE serverId = :serverId LIMIT 1")
    suspend fun examNameByServerId(serverId: Int): ExamNameEntity?

    @Upsert
    suspend fun upsertExamName(item: ExamNameEntity)

    @Upsert
    suspend fun upsertExamNames(items: List<ExamNameEntity>)

    @Query("UPDATE exam_names SET serverId = :serverId WHERE localId = :localId")
    suspend fun markExamNameSynced(localId: String, serverId: Int)
}

@Dao
interface ConsultationDao {
    @Query("SELECT * FROM consultations WHERE animalLocalId = :animalLocalId ORDER BY date DESC")
    fun observeByAnimal(animalLocalId: String): Flow<List<ConsultationEntity>>

    @Query("SELECT * FROM consultations WHERE localId = :localId")
    suspend fun get(localId: String): ConsultationEntity?

    @Query("SELECT * FROM consultations WHERE serverId = :serverId LIMIT 1")
    suspend fun findByServerId(serverId: Int): ConsultationEntity?

    @Query("SELECT * FROM consultations WHERE appointmentLocalId = :appointmentLocalId LIMIT 1")
    suspend fun findByAppointment(appointmentLocalId: String): ConsultationEntity?

    @Upsert
    suspend fun upsert(item: ConsultationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<ConsultationEntity>)

    @Query("UPDATE consultations SET serverId = :serverId WHERE localId = :localId")
    suspend fun setServerId(localId: String, serverId: Int)

    @Query("UPDATE consultations SET serverId = :serverId, syncStatus = 'SYNCED' WHERE localId = :localId")
    suspend fun markSynced(localId: String, serverId: Int)

    @Query("UPDATE consultations SET syncStatus = :status WHERE localId = :localId")
    suspend fun markStatus(localId: String, status: SyncStatus)

    @Query("DELETE FROM consultations WHERE localId = :localId")
    suspend fun delete(localId: String)
}

@Dao
interface VaccineDao {
    @Query("SELECT * FROM vaccines WHERE animalLocalId = :animalLocalId ORDER BY date DESC")
    fun observeByAnimal(animalLocalId: String): Flow<List<VaccineEntity>>

    @Query("SELECT * FROM vaccines WHERE booster IS NOT NULL AND booster <> '' ORDER BY booster")
    fun observeBoosters(): Flow<List<VaccineEntity>>

    @Query("SELECT * FROM vaccines WHERE localId = :localId")
    suspend fun get(localId: String): VaccineEntity?

    @Query("SELECT * FROM vaccines WHERE serverId = :serverId LIMIT 1")
    suspend fun findByServerId(serverId: Int): VaccineEntity?

    @Upsert
    suspend fun upsert(item: VaccineEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<VaccineEntity>)

    @Query("UPDATE vaccines SET serverId = :serverId WHERE localId = :localId")
    suspend fun setServerId(localId: String, serverId: Int)

    @Query("UPDATE vaccines SET serverId = :serverId, syncStatus = 'SYNCED' WHERE localId = :localId")
    suspend fun markSynced(localId: String, serverId: Int)

    @Query("UPDATE vaccines SET syncStatus = :status WHERE localId = :localId")
    suspend fun markStatus(localId: String, status: SyncStatus)

    @Query("DELETE FROM vaccines WHERE localId = :localId")
    suspend fun delete(localId: String)
}

@Dao
interface ExamDao {
    @Query("SELECT * FROM exams WHERE animalLocalId = :animalLocalId ORDER BY date DESC")
    fun observeByAnimal(animalLocalId: String): Flow<List<ExamEntity>>

    @Query("SELECT * FROM exams WHERE localId = :localId")
    suspend fun get(localId: String): ExamEntity?

    @Query("SELECT * FROM exams WHERE serverId = :serverId LIMIT 1")
    suspend fun findByServerId(serverId: Int): ExamEntity?

    @Upsert
    suspend fun upsert(item: ExamEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<ExamEntity>)

    @Query("UPDATE exams SET serverId = :serverId WHERE localId = :localId")
    suspend fun setServerId(localId: String, serverId: Int)

    @Query("UPDATE exams SET serverId = :serverId, syncStatus = 'SYNCED' WHERE localId = :localId")
    suspend fun markSynced(localId: String, serverId: Int)

    @Query("UPDATE exams SET syncStatus = :status WHERE localId = :localId")
    suspend fun markStatus(localId: String, status: SyncStatus)

    @Query(
        "UPDATE exams SET attachmentUploaded = 1, attachmentName = :name, attachmentUrl = :url " +
            "WHERE localId = :localId",
    )
    suspend fun markAttachmentUploaded(localId: String, name: String, url: String)

    @Query("DELETE FROM exams WHERE localId = :localId")
    suspend fun delete(localId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRefs(refs: List<ExamNameRefEntity>)

    @Query("DELETE FROM exam_name_refs WHERE examLocalId = :examLocalId")
    suspend fun clearRefs(examLocalId: String)

    @Query("SELECT examNameLocalId FROM exam_name_refs WHERE examLocalId = :examLocalId")
    suspend fun nameLocalIds(examLocalId: String): List<String>
}

@Dao
interface TimelineDao {
    @Query(
        """
        SELECT 'consultation' AS kind, localId AS localId, serverId AS serverId, date AS date,
            CASE WHEN title <> '' THEN title ELSE consultationTypeName END AS title,
            CASE WHEN indications <> '' THEN indications ELSE additionalFindings END AS detail,
            serviceCost AS serviceCost, paid AS paid, syncStatus AS syncStatus
        FROM consultations WHERE animalLocalId = :animalLocalId
        UNION ALL
        SELECT 'vaccine', localId, serverId, date, vaccineTypeName,
            CASE
                WHEN lot <> '' AND booster IS NOT NULL AND booster <> ''
                    THEN 'Lote ' || lot || ' · Refuerzo ' || booster
                WHEN booster IS NOT NULL AND booster <> '' THEN 'Refuerzo ' || booster
                WHEN lot <> '' THEN 'Lote ' || lot
                ELSE note END,
            serviceCost, paid, syncStatus
        FROM vaccines WHERE animalLocalId = :animalLocalId
        UNION ALL
        SELECT 'exam', localId, serverId, date,
            COALESCE(
                (SELECT GROUP_CONCAT(n.name, ', ') FROM exam_name_refs r
                    JOIN exam_names n ON n.localId = r.examNameLocalId
                    WHERE r.examLocalId = exams.localId),
                'Examen'
            ),
            CASE WHEN note <> '' THEN note ELSE examType END,
            serviceCost, paid, syncStatus
        FROM exams WHERE animalLocalId = :animalLocalId
        ORDER BY date DESC, serverId DESC, localId DESC
        """,
    )
    fun observeTimeline(animalLocalId: String): Flow<List<TimelineRow>>

    @Query(
        """
        SELECT 'consultation' AS kind, c.localId AS localId, c.serverId AS serverId,
            a.localId AS animalLocalId, a.name AS animalName, c.date AS date,
            CASE WHEN c.title <> '' THEN c.title ELSE c.consultationTypeName END AS title,
            CASE WHEN c.indications <> '' THEN c.indications ELSE c.additionalFindings END AS detail,
            c.serviceCost AS serviceCost, c.paid AS paid, c.syncStatus AS syncStatus
        FROM consultations c
        JOIN animals a ON a.localId = c.animalLocalId
        WHERE a.ownerLocalId = :ownerLocalId
        UNION ALL
        SELECT 'vaccine', v.localId, v.serverId,
            a.localId, a.name, v.date,
            v.vaccineTypeName,
            CASE
                WHEN v.lot <> '' AND v.booster IS NOT NULL AND v.booster <> ''
                    THEN 'Lote ' || v.lot || ' · Refuerzo ' || v.booster
                WHEN v.booster IS NOT NULL AND v.booster <> '' THEN 'Refuerzo ' || v.booster
                WHEN v.lot <> '' THEN 'Lote ' || v.lot
                ELSE v.note END,
            v.serviceCost, v.paid, v.syncStatus
        FROM vaccines v
        JOIN animals a ON a.localId = v.animalLocalId
        WHERE a.ownerLocalId = :ownerLocalId
        UNION ALL
        SELECT 'exam', e.localId, e.serverId,
            a.localId, a.name, e.date,
            COALESCE(
                (SELECT GROUP_CONCAT(n.name, ', ') FROM exam_name_refs r
                    JOIN exam_names n ON n.localId = r.examNameLocalId
                    WHERE r.examLocalId = e.localId),
                'Examen'
            ),
            CASE WHEN e.note <> '' THEN e.note ELSE e.examType END,
            e.serviceCost, e.paid, e.syncStatus
        FROM exams e
        JOIN animals a ON a.localId = e.animalLocalId
        WHERE a.ownerLocalId = :ownerLocalId
        ORDER BY date DESC, serverId DESC, localId DESC
        """,
    )
    fun observeClientServices(ownerLocalId: String): Flow<List<ClientServiceRow>>
}
