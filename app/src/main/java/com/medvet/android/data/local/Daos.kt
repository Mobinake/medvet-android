package com.medvet.android.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

class Converters {
    @TypeConverter
    fun fromSyncStatus(status: SyncStatus): String = status.name

    @TypeConverter
    fun toSyncStatus(value: String): SyncStatus = SyncStatus.valueOf(value)
}

@Dao
interface CatalogDao {
    @Query("SELECT * FROM species ORDER BY name")
    fun observeSpecies(): Flow<List<SpecieEntity>>

    @Query("SELECT * FROM breeds WHERE specieId = :specieId ORDER BY name")
    fun observeBreeds(specieId: Int): Flow<List<BreedEntity>>

    @Query("SELECT * FROM colors WHERE specieId = :specieId ORDER BY name")
    fun observeColors(specieId: Int): Flow<List<ColorEntity>>

    @Upsert
    suspend fun upsertSpecies(items: List<SpecieEntity>)

    @Upsert
    suspend fun upsertBreeds(items: List<BreedEntity>)

    @Upsert
    suspend fun upsertColors(items: List<ColorEntity>)

    @Query("SELECT name FROM species WHERE id = :id")
    suspend fun specieName(id: Int): String?

    @Query("SELECT name FROM breeds WHERE id = :id")
    suspend fun breedName(id: Int): String?

    @Query("SELECT name FROM colors WHERE id = :id")
    suspend fun colorName(id: Int): String?
}

@Dao
interface ClientDao {
    @Transaction
    @Query(
        """
        SELECT * FROM clients
        WHERE (:query = '' OR name LIKE '%' || :query || '%' OR cedula LIKE '%' || :query || '%'
            OR IFNULL(email, '') LIKE '%' || :query || '%' OR phone LIKE '%' || :query || '%')
        ORDER BY name
        """,
    )
    fun observe(query: String): Flow<List<ClientWithContacts>>

    @Transaction
    @Query("SELECT * FROM clients WHERE localId = :localId")
    fun observeOne(localId: String): Flow<ClientWithContacts?>

    @Transaction
    @Query("SELECT * FROM clients WHERE localId = :localId")
    suspend fun get(localId: String): ClientWithContacts?

    @Query("SELECT * FROM clients WHERE serverId = :serverId LIMIT 1")
    suspend fun findByServerId(serverId: Int): ClientEntity?

    @Query("SELECT * FROM clients ORDER BY name")
    fun observeAllClients(): Flow<List<ClientEntity>>

    @Query("SELECT COUNT(*) FROM animals WHERE ownerLocalId = :localId")
    suspend fun animalCount(localId: String): Int

    @Query(
        "SELECT COUNT(*) FROM clients WHERE localId <> :localId AND LOWER(name) = LOWER(:name)",
    )
    suspend fun countSameName(name: String, localId: String): Int

    @Upsert
    suspend fun upsert(client: ClientEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertContacts(contacts: List<ClientContactEntity>)

    @Query("DELETE FROM client_contacts WHERE clientLocalId = :localId")
    suspend fun clearContacts(localId: String)

    @Transaction
    suspend fun replaceContacts(localId: String, contacts: List<ClientContactEntity>) {
        clearContacts(localId)
        upsertContacts(contacts)
    }

    @Query("DELETE FROM clients WHERE localId = :localId")
    suspend fun delete(localId: String)

    @Query("UPDATE clients SET serverId = :serverId WHERE localId = :localId")
    suspend fun setServerId(localId: String, serverId: Int)

    @Query("UPDATE clients SET serverId = :serverId, syncStatus = 'SYNCED' WHERE localId = :localId")
    suspend fun markSynced(localId: String, serverId: Int)

    @Query("UPDATE clients SET syncStatus = :status WHERE localId = :localId")
    suspend fun markStatus(localId: String, status: SyncStatus)
}

@Dao
interface AnimalDao {
    @Query(
        """
        SELECT * FROM animals
        WHERE (:query = '' OR name LIKE '%' || :query || '%' OR microchip LIKE '%' || :query || '%')
        ORDER BY name
        """,
    )
    fun observe(query: String): Flow<List<AnimalEntity>>

    @Query("SELECT * FROM animals WHERE ownerLocalId = :ownerLocalId ORDER BY name")
    fun observeByOwner(ownerLocalId: String): Flow<List<AnimalEntity>>

    @Query("SELECT * FROM animals WHERE localId = :localId")
    fun observeOne(localId: String): Flow<AnimalEntity?>

    @Query("SELECT * FROM animals WHERE localId = :localId")
    suspend fun get(localId: String): AnimalEntity?

    @Query("SELECT * FROM animals WHERE serverId = :serverId LIMIT 1")
    suspend fun findByServerId(serverId: Int): AnimalEntity?

    @Upsert
    suspend fun upsert(animal: AnimalEntity)

    @Query("DELETE FROM animals WHERE localId = :localId")
    suspend fun delete(localId: String)

    @Query("DELETE FROM animals WHERE ownerLocalId = :ownerLocalId")
    suspend fun deleteByOwner(ownerLocalId: String)

    @Query("UPDATE animals SET serverId = :serverId WHERE localId = :localId")
    suspend fun setServerId(localId: String, serverId: Int)

    @Query("UPDATE animals SET serverId = :serverId, syncStatus = 'SYNCED' WHERE localId = :localId")
    suspend fun markSynced(localId: String, serverId: Int)

    @Query("UPDATE animals SET syncStatus = :status WHERE localId = :localId")
    suspend fun markStatus(localId: String, status: SyncStatus)

    @Query("UPDATE animals SET ownerLocalId = :ownerLocalId WHERE localId = :localId")
    suspend fun reassignOwner(localId: String, ownerLocalId: String)
}

@Dao
interface AppointmentDao {
    @Query(
        "SELECT * FROM appointments WHERE startAt >= :startAt AND startAt < :endAt ORDER BY startAt",
    )
    fun observeRange(startAt: Long, endAt: Long): Flow<List<AppointmentEntity>>

    @Query(
        "SELECT * FROM appointments WHERE startAt >= :fromAt AND status IN ('pending', 'confirmed') " +
            "ORDER BY startAt LIMIT :limit",
    )
    fun observeNext(fromAt: Long, limit: Int): Flow<List<AppointmentEntity>>

    @Query("SELECT * FROM appointments WHERE localId = :localId")
    fun observeOne(localId: String): Flow<AppointmentEntity?>

    @Query("SELECT * FROM appointments WHERE localId = :localId")
    suspend fun get(localId: String): AppointmentEntity?

    @Query("SELECT * FROM appointments WHERE serverId = :serverId LIMIT 1")
    suspend fun findByServerId(serverId: Int): AppointmentEntity?

    @Query("SELECT * FROM appointments WHERE syncStatus <> 'SYNCED' ORDER BY startAt")
    fun observePending(): Flow<List<AppointmentEntity>>

    @Upsert
    suspend fun upsert(appointment: AppointmentEntity)

    @Query("DELETE FROM appointments WHERE localId = :localId")
    suspend fun delete(localId: String)

    @Query("UPDATE appointments SET serverId = :serverId WHERE localId = :localId")
    suspend fun setServerId(localId: String, serverId: Int)

    @Query("UPDATE appointments SET serverId = :serverId, syncStatus = 'SYNCED' WHERE localId = :localId")
    suspend fun markSynced(localId: String, serverId: Int)

    @Query("UPDATE appointments SET syncStatus = :status WHERE localId = :localId")
    suspend fun markStatus(localId: String, status: SyncStatus)

    @Query("UPDATE appointments SET status = :status, syncStatus = 'SYNCED' WHERE localId = :localId")
    suspend fun markSyncedStatus(localId: String, status: String)

    @Query(
        "DELETE FROM appointments WHERE startAt >= :startAt AND startAt < :endAt " +
            "AND syncStatus = 'SYNCED' AND serverId NOT IN (:keepServerIds)",
    )
    suspend fun deleteSyncedNotIn(startAt: Long, endAt: Long, keepServerIds: List<Int>)
}

@Dao
interface PendingOpDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(op: PendingSyncOpEntity)

    @Query("SELECT * FROM pending_sync_ops ORDER BY createdAt")
    suspend fun all(): List<PendingSyncOpEntity>

    @Query("SELECT * FROM pending_sync_ops ORDER BY createdAt")
    fun observeAll(): Flow<List<PendingSyncOpEntity>>

    @Query("SELECT * FROM pending_sync_ops WHERE entityLocalId = :localId")
    suspend fun forEntity(localId: String): List<PendingSyncOpEntity>

    @Query("DELETE FROM pending_sync_ops WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM pending_sync_ops WHERE entityLocalId = :localId")
    suspend fun deleteForEntity(localId: String)

    @Query("UPDATE pending_sync_ops SET attempts = attempts + 1, lastError = :error WHERE id = :id")
    suspend fun markAttempt(id: String, error: String?)

    @Query(
        "UPDATE pending_sync_ops SET attempts = attempts + 1, lastError = :error, terminal = 1 WHERE id = :id",
    )
    suspend fun markTerminal(id: String, error: String?)

    @Query(
        "UPDATE pending_sync_ops SET attempts = 0, lastError = NULL, terminal = 0 WHERE id = :id AND terminal = 1",
    )
    suspend fun clearTerminal(id: String)

    @Query("SELECT COUNT(*) FROM pending_sync_ops")
    fun observePendingCount(): Flow<Int>

    @Query(
        "SELECT * FROM pending_sync_ops WHERE entityType = :entityType AND lastError IS NOT NULL ORDER BY createdAt DESC",
    )
    fun observeFailedOps(entityType: String): Flow<List<PendingSyncOpEntity>>
}
