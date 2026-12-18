package com.medvet.android.data.local

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.core.session.SignupData
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.core.sync.SyncWindow
import com.medvet.android.data.remote.dto.ClientDto
import com.medvet.android.data.remote.dto.ContactDto
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.testing.FakeAttachmentStore
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakeSyncStateStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncEngineRoomTest {
    private lateinit var db: MedVetDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            MedVetDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun engine(api: FakeMedVetApi, auth: AuthGateway): SyncEngine = SyncEngine(
        api = api,
        catalogDao = db.catalogDao(),
        clientDao = db.clientDao(),
        animalDao = db.animalDao(),
        appointmentDao = db.appointmentDao(),
        pendingOpDao = db.pendingOpDao(),
        stateStore = FakeSyncStateStore(),
        auth = auth,
        clinicalCatalogDao = db.clinicalCatalogDao(),
        consultationDao = db.consultationDao(),
        vaccineDao = db.vaccineDao(),
        examDao = db.examDao(),
        attachmentStore = FakeAttachmentStore(),
        window = SyncWindow(),
    )

    @Test
    fun `replaceContacts es atómico y no deja contactos duplicados`() = runBlocking {
        db.clientDao().upsert(
            ClientEntity(localId = "local-1", serverId = 1, name = "Ana", syncStatus = SyncStatus.SYNCED),
        )
        db.clientDao().replaceContacts(
            "local-1",
            listOf(
                ClientContactEntity(clientLocalId = "local-1", name = "Contacto A", phone = "111"),
                ClientContactEntity(clientLocalId = "local-1", name = "Contacto B", phone = "222"),
            ),
        )
        assertEquals(2, db.clientDao().get("local-1")?.contacts?.size)

        var failed = false
        try {
            db.clientDao().replaceContacts(
                "local-1",
                listOf(
                    ClientContactEntity(clientLocalId = "local-1", name = "Contacto C", phone = "333"),
                    ClientContactEntity(clientLocalId = "cliente-inexistente", name = "Huerfano"),
                ),
            )
        } catch (error: Exception) {
            failed = error is SQLiteConstraintException || error.cause is SQLiteConstraintException
        }

        assertTrue(failed)
        val contacts = db.clientDao().get("local-1")?.contacts.orEmpty()
        assertEquals(2, contacts.size)
        assertEquals(setOf("Contacto A", "Contacto B"), contacts.map { it.name }.toSet())
    }

    @Test
    fun `pull de clientes reemplaza contactos sin duplicarlos`() = runBlocking {
        val api = FakeMedVetApi()
        api.clientList = listOf(
            ClientDto(
                id = 1,
                name = "Ana",
                contacts = listOf(
                    ContactDto(name = "Contacto A", phone = "111"),
                    ContactDto(name = "Contacto B", phone = "222"),
                ),
            ),
        )
        val engine = engine(api, RoomAuth())

        engine.pull()
        engine.pull()

        val contacts = db.clientDao().get("server-1")?.contacts.orEmpty()
        assertEquals(2, contacts.size)
    }

    @Test
    fun `borrar cliente elimina antes los animales huerfanos que bloquearian la FK`() = runBlocking {
        db.catalogDao().upsertSpecies(listOf(SpecieEntity(1, "Perro")))
        db.catalogDao().upsertBreeds(listOf(BreedEntity(1, "Mestizo", 1)))
        db.clientDao().upsert(
            ClientEntity(localId = "client-1", serverId = 50, name = "Ana", syncStatus = SyncStatus.SYNCED),
        )
        db.animalDao().upsert(
            AnimalEntity(
                localId = "animal-1",
                serverId = 7,
                ownerLocalId = "client-1",
                specieId = 1,
                breedId = 1,
                name = "Firulais",
                syncStatus = SyncStatus.SYNCED,
            ),
        )
        db.pendingOpDao().insert(
            PendingSyncOpEntity(
                id = "op-delete-client",
                entityType = SyncEngine.ENTITY_CLIENT,
                entityLocalId = "client-1",
                operation = SyncEngine.OP_DELETE,
                idempotencyKey = "key-delete-client",
                createdAt = 1L,
            ),
        )
        val api = FakeMedVetApi()
        val engine = engine(api, RoomAuth())

        engine.push()

        assertNull(db.clientDao().get("client-1"))
        assertNull(db.animalDao().get("animal-1"))
        assertEquals(1, api.deleteClientCalls)
        assertTrue(db.pendingOpDao().all().isEmpty())
    }

    private class RoomAuth : AuthGateway {
        private val _state = MutableStateFlow<SessionState>(
            SessionState.LoggedIn(
                UserAccount(
                    id = 1,
                    username = "test",
                    email = null,
                    fullName = "Test",
                    role = null,
                    isActive = true,
                    permissions = setOf("client.view_client", "animal.view_animal"),
                ),
            ),
        )
        override val state: StateFlow<SessionState> = _state

        override suspend fun bootstrap() = Unit

        override suspend fun login(username: String, password: String): Result<Unit> =
            Result.failure(UnsupportedOperationException("no usado"))

        override suspend fun signupOpen(): Result<Boolean> = Result.success(false)

        override suspend fun signup(data: SignupData): Result<Unit> =
            Result.failure(UnsupportedOperationException("no usado"))

        override suspend fun logout() = Unit

        override suspend fun changePassword(currentPassword: String, newPassword: String): Result<Unit> =
            Result.failure(UnsupportedOperationException("no usado"))

        override suspend fun refreshProfile() = Unit

        override suspend fun overrideServerUrl(url: String): Boolean = true
    }
}
