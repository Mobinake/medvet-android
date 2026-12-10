package com.medvet.android.data.local

import androidx.room.Dao
import androidx.room.Query

data class ClientSearchRow(
    val localId: String,
    val serverId: Int?,
    val name: String,
    val cedula: String,
    val email: String?,
    val phone: String,
    val cellphone: String,
    val city: String,
)

data class AnimalSearchRow(
    val localId: String,
    val serverId: Int?,
    val name: String,
    val ownerName: String,
    val specieName: String,
    val breedName: String,
)

data class AppointmentSearchRow(
    val localId: String,
    val serverId: Int?,
    val consultationTypeName: String,
    val startAt: Long,
    val animalName: String,
    val ownerName: String,
)

@Dao
interface SearchDao {
    @Query(
        """
        SELECT localId, serverId, name, cedula, email, phone, cellphone, city
        FROM clients
        WHERE name LIKE ('%' || :term || '%')
            OR cedula LIKE ('%' || :term || '%')
            OR IFNULL(email, '') LIKE ('%' || :term || '%')
        ORDER BY name
        LIMIT :limit
        """,
    )
    suspend fun clients(term: String, limit: Int): List<ClientSearchRow>

    @Query(
        """
        SELECT a.localId AS localId, a.serverId AS serverId, a.name AS name,
            c.name AS ownerName, s.name AS specieName, b.name AS breedName
        FROM animals a
        JOIN clients c ON c.localId = a.ownerLocalId
        JOIN species s ON s.id = a.specieId
        JOIN breeds b ON b.id = a.breedId
        WHERE a.name LIKE ('%' || :term || '%')
            OR a.microchip LIKE ('%' || :term || '%')
            OR c.name LIKE ('%' || :term || '%')
            OR c.cedula LIKE ('%' || :term || '%')
        ORDER BY a.name
        LIMIT :limit
        """,
    )
    suspend fun animals(term: String, limit: Int): List<AnimalSearchRow>

    @Query(
        """
        SELECT ap.localId AS localId, ap.serverId AS serverId,
            ap.consultationTypeName AS consultationTypeName, ap.startAt AS startAt,
            an.name AS animalName, c.name AS ownerName
        FROM appointments ap
        JOIN animals an ON an.localId = ap.animalLocalId
        JOIN clients c ON c.localId = an.ownerLocalId
        WHERE ap.consultationTypeName LIKE ('%' || :term || '%')
            OR an.name LIKE ('%' || :term || '%')
            OR c.name LIKE ('%' || :term || '%')
            OR c.cedula LIKE ('%' || :term || '%')
        ORDER BY ap.startAt DESC
        LIMIT :limit
        """,
    )
    suspend fun appointments(term: String, limit: Int): List<AppointmentSearchRow>

    @Query("SELECT localId FROM clients WHERE serverId = :serverId")
    suspend fun clientLocalId(serverId: Int): String?

    @Query("SELECT localId FROM animals WHERE serverId = :serverId")
    suspend fun animalLocalId(serverId: Int): String?

    @Query("SELECT localId FROM appointments WHERE serverId = :serverId")
    suspend fun appointmentLocalId(serverId: Int): String?
}
