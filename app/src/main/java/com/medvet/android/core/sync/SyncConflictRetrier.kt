package com.medvet.android.core.sync

import com.medvet.android.data.local.AnimalDao
import com.medvet.android.data.local.AppointmentDao
import com.medvet.android.data.local.ClientDao
import com.medvet.android.data.local.ConsultationDao
import com.medvet.android.data.local.ExamDao
import com.medvet.android.data.local.PendingOpDao
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.local.VaccineDao
import javax.inject.Inject
import javax.inject.Singleton

interface SyncConflictRetrier {
    suspend fun resetConflicts()
}

@Singleton
class DefaultSyncConflictRetrier @Inject constructor(
    private val pendingOpDao: PendingOpDao,
    private val clientDao: ClientDao,
    private val animalDao: AnimalDao,
    private val appointmentDao: AppointmentDao,
    private val consultationDao: ConsultationDao,
    private val vaccineDao: VaccineDao,
    private val examDao: ExamDao,
) : SyncConflictRetrier {
    override suspend fun resetConflicts() {
        pendingOpDao.all()
            .filter { it.terminal }
            .forEach { op ->
                resetEntity(op)
                pendingOpDao.clearTerminal(op.id)
            }
    }

    private suspend fun resetEntity(op: PendingSyncOpEntity) {
        when (op.entityType) {
            SyncEngine.ENTITY_CLIENT -> {
                val client = clientDao.get(op.entityLocalId)?.client ?: return
                if (client.syncStatus != SyncStatus.FAILED_CONFLICT) return
                clientDao.markStatus(client.localId, pendingStatus(client.serverId))
            }
            SyncEngine.ENTITY_ANIMAL -> {
                val animal = animalDao.get(op.entityLocalId) ?: return
                if (animal.syncStatus != SyncStatus.FAILED_CONFLICT) return
                animalDao.markStatus(animal.localId, pendingStatus(animal.serverId))
            }
            SyncEngine.ENTITY_APPOINTMENT -> {
                val appointment = appointmentDao.get(op.entityLocalId) ?: return
                if (appointment.syncStatus != SyncStatus.FAILED_CONFLICT) return
                appointmentDao.markStatus(appointment.localId, pendingStatus(appointment.serverId))
            }
            SyncEngine.ENTITY_CONSULTATION -> {
                val consultation = consultationDao.get(op.entityLocalId) ?: return
                if (consultation.syncStatus != SyncStatus.FAILED_CONFLICT) return
                consultationDao.markStatus(consultation.localId, pendingStatus(consultation.serverId))
            }
            SyncEngine.ENTITY_VACCINE -> {
                val vaccine = vaccineDao.get(op.entityLocalId) ?: return
                if (vaccine.syncStatus != SyncStatus.FAILED_CONFLICT) return
                vaccineDao.markStatus(vaccine.localId, pendingStatus(vaccine.serverId))
            }
            SyncEngine.ENTITY_EXAM -> {
                val exam = examDao.get(op.entityLocalId) ?: return
                if (exam.syncStatus != SyncStatus.FAILED_CONFLICT) return
                examDao.markStatus(exam.localId, pendingStatus(exam.serverId))
            }
        }
    }

    private fun pendingStatus(serverId: Int?): SyncStatus =
        if (serverId == null) SyncStatus.PENDING_CREATE else SyncStatus.PENDING_UPDATE
}
