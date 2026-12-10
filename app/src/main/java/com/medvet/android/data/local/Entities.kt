package com.medvet.android.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Embedded
import androidx.room.Relation

enum class SyncStatus { SYNCED, PENDING_CREATE, PENDING_UPDATE, FAILED_CONFLICT }

@Entity(tableName = "species")
data class SpecieEntity(
    @PrimaryKey val id: Int,
    val name: String,
)

@Entity(
    tableName = "breeds",
    indices = [Index("specieId")],
    foreignKeys = [
        ForeignKey(
            entity = SpecieEntity::class,
            parentColumns = ["id"],
            childColumns = ["specieId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class BreedEntity(
    @PrimaryKey val id: Int,
    val name: String,
    val specieId: Int,
)

@Entity(
    tableName = "colors",
    indices = [Index("specieId")],
    foreignKeys = [
        ForeignKey(
            entity = SpecieEntity::class,
            parentColumns = ["id"],
            childColumns = ["specieId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ColorEntity(
    @PrimaryKey val id: Int,
    val name: String,
    val specieId: Int,
)

@Entity(
    tableName = "clients",
    indices = [Index("serverId"), Index("name")],
)
data class ClientEntity(
    @PrimaryKey val localId: String,
    val serverId: Int? = null,
    val name: String,
    val cedula: String = "",
    val email: String? = null,
    val phone: String = "",
    val cellphone: String = "",
    val zipcode: String = "",
    val street: String = "",
    val streetComplement: String = "",
    val number: Int? = null,
    val district: String = "",
    val city: String = "",
    val state: String = "",
    val country: String = "PY",
    val note: String = "",
    val syncStatus: SyncStatus = SyncStatus.PENDING_CREATE,
    val updatedAt: Long = 0L,
)

@Entity(
    tableName = "client_contacts",
    foreignKeys = [
        ForeignKey(
            entity = ClientEntity::class,
            parentColumns = ["localId"],
            childColumns = ["clientLocalId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("clientLocalId")],
)
data class ClientContactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val clientLocalId: String,
    val name: String = "",
    val phone: String = "",
    val cellphone: String = "",
)

@Entity(
    tableName = "animals",
    indices = [
        Index("ownerLocalId"),
        Index("serverId"),
        Index("name"),
        Index("specieId"),
        Index("breedId"),
        Index("colorId"),
    ],
    foreignKeys = [
        ForeignKey(
            entity = ClientEntity::class,
            parentColumns = ["localId"],
            childColumns = ["ownerLocalId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = SpecieEntity::class,
            parentColumns = ["id"],
            childColumns = ["specieId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = BreedEntity::class,
            parentColumns = ["id"],
            childColumns = ["breedId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = ColorEntity::class,
            parentColumns = ["id"],
            childColumns = ["colorId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
)
data class AnimalEntity(
    @PrimaryKey val localId: String,
    val serverId: Int? = null,
    val ownerLocalId: String,
    val specieId: Int,
    val breedId: Int,
    val colorId: Int? = null,
    val name: String,
    val sex: String? = null,
    val fur: String? = null,
    val birthdate: String? = null,
    val spayNeuter: Boolean = false,
    val spayNeuterDate: String? = null,
    val microchip: String = "",
    val isDeceased: Boolean = false,
    val note: String = "",
    val syncStatus: SyncStatus = SyncStatus.PENDING_CREATE,
    val updatedAt: Long = 0L,
)

@Entity(
    tableName = "appointments",
    indices = [Index("serverId"), Index("startAt"), Index("status"), Index("animalLocalId")],
    foreignKeys = [
        ForeignKey(
            entity = AnimalEntity::class,
            parentColumns = ["localId"],
            childColumns = ["animalLocalId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class AppointmentEntity(
    @PrimaryKey val localId: String,
    val serverId: Int? = null,
    val animalLocalId: String,
    val animalServerId: Int? = null,
    val professionalId: Int? = null,
    val consultationTypeName: String,
    val startAt: Long,
    val endAt: Long,
    val status: String,
    val notes: String = "",
    val consultationId: Int? = null,
    val syncStatus: SyncStatus = SyncStatus.PENDING_CREATE,
    val updatedAt: Long = 0L,
)

@Entity(tableName = "pending_sync_ops", indices = [Index("entityLocalId")])
data class PendingSyncOpEntity(
    @PrimaryKey val id: String,
    val entityType: String,
    val entityLocalId: String,
    val operation: String,
    val idempotencyKey: String,
    val createdAt: Long,
    val attempts: Int = 0,
    val lastError: String? = null,
    /**
     * why: una operacion rechazada por el servidor (403/404/413/422) no puede reintentarse en cada
     * sync; queda visible con su error hasta que el usuario la reintente — #48
     */
    val terminal: Boolean = false,
)

data class ClientWithContacts(
    @Embedded val client: ClientEntity,
    @Relation(parentColumn = "localId", entityColumn = "clientLocalId")
    val contacts: List<ClientContactEntity>,
)
