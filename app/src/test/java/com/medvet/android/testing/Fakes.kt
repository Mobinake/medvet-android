package com.medvet.android.testing

import com.medvet.android.core.datastore.ServerUrlStorage
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.core.session.StoredSession
import com.medvet.android.core.sync.SyncStateStore
import com.medvet.android.core.sync.SyncTrigger
import com.medvet.android.data.local.AnimalDao
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.BreedEntity
import com.medvet.android.data.local.CatalogDao
import com.medvet.android.data.local.ClientContactEntity
import com.medvet.android.data.local.ClientDao
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.ClientWithContacts
import com.medvet.android.data.local.ColorEntity
import com.medvet.android.data.local.LocalDataCleaner
import com.medvet.android.data.local.PendingOpDao
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SpecieEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.AdminPasswordDto
import com.medvet.android.data.remote.dto.AnimalDeleteCheckDto
import com.medvet.android.data.remote.dto.AnimalDto
import com.medvet.android.data.remote.dto.AnimalPageDto
import com.medvet.android.data.remote.dto.AnimalWriteDto
import com.medvet.android.data.remote.dto.BreedDto
import com.medvet.android.data.remote.dto.ChangePasswordRequestDto
import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.data.remote.dto.ClinicConfigUpdateDto
import com.medvet.android.data.remote.dto.ClientDeleteCheckDto
import com.medvet.android.data.remote.dto.ClientDto
import com.medvet.android.data.remote.dto.ClientPageDto
import com.medvet.android.data.remote.dto.ClientWriteDto
import com.medvet.android.data.remote.dto.ColorDto
import com.medvet.android.data.remote.dto.LoginRequestDto
import com.medvet.android.data.remote.dto.MeDto
import com.medvet.android.data.remote.dto.RefreshRequestDto
import com.medvet.android.data.remote.dto.SpecieDto
import com.medvet.android.data.remote.dto.TokenResponseDto
import com.medvet.android.data.remote.dto.UserCreateDto
import com.medvet.android.data.remote.dto.UserDto
import com.medvet.android.data.remote.dto.UserPageDto
import com.medvet.android.data.remote.dto.UserUpdateDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.HttpException

fun httpError(
    code: Int,
    body: String = "{}",
    url: String = "https://medvet.local/api/v1/recurso",
    headers: Map<String, String> = emptyMap(),
): HttpException {
    val raw = Response.Builder()
        .request(Request.Builder().url(url).build())
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("error")
        .apply { headers.forEach { (name, value) -> header(name, value) } }
        .build()
    return HttpException(
        retrofit2.Response.error<Any>(body.toResponseBody("application/json".toMediaType()), raw),
    )
}

class MemorySessionStorage : com.medvet.android.core.session.SessionStorage {
    var stored: StoredSession? = null
    var clearCalls = 0
    var readCalls = 0

    override suspend fun read(): StoredSession? {
        readCalls += 1
        return stored
    }

    override suspend fun write(session: StoredSession) {
        stored = session
    }

    override suspend fun updateTokens(session: StoredSession) {
        stored = session
    }

    override suspend fun clearStored() {
        stored = null
        clearCalls += 1
    }
}

class MemoryServerUrlStorage : ServerUrlStorage {
    var stored: String? = null

    override suspend fun read(): String? = stored

    override suspend fun write(url: String) {
        stored = url
    }
}

class FakeSyncTrigger : SyncTrigger {
    var requests = 0

    override fun requestSync() {
        requests += 1
    }
}

class FakeSyncStateStore : SyncStateStore {
    var clients: String? = null
    var animals: String? = null
    var clearCalls = 0

    override suspend fun lastClientsSync(): String? = clients

    override suspend fun setLastClientsSync(value: String) {
        clients = value
    }

    override suspend fun lastAnimalsSync(): String? = animals

    override suspend fun setLastAnimalsSync(value: String) {
        animals = value
    }

    override suspend fun clear() {
        clients = null
        animals = null
        clearCalls += 1
    }
}

class FakeLocalDataCleaner : LocalDataCleaner {
    var clearCalls = 0

    override suspend fun clearAll() {
        clearCalls += 1
    }
}

class FakeServerUrlStore : ServerUrlStorage {
    private var stored: String? = null

    override suspend fun read(): String? = stored

    override suspend fun write(url: String) {
        stored = url
    }
}

class FakeMedVetApi : MedVetApi {
    var me: MeDto = defaultMe()
    var meError: Throwable? = null
    var meCalls = 0

    var loginError: Throwable? = null
    var loginCalls = 0

    var logoutCalls = 0
    val logoutTokens = mutableListOf<String>()

    var changePasswordError: Throwable? = null
    val changePasswordBodies = mutableListOf<ChangePasswordRequestDto>()

    var clinicConfig: ClinicConfigDto = ClinicConfigDto("₲", 10, "Pie de prueba")
    var clinicConfigError: Throwable? = null
    var clinicUpdateError: Throwable? = null
    var lastClinicUpdate: ClinicConfigUpdateDto? = null

    var usersPage: UserPageDto = UserPageDto(emptyList(), 0, 50, 0)
    var usersError: Throwable? = null
    val userQueries = mutableListOf<String?>()
    val includeInactiveFlags = mutableListOf<Int?>()

    var createdUser: UserDto = defaultUser()
    var createUserError: Throwable? = null
    var createUserCalls = 0

    var updatedUser: UserDto = defaultUser()
    var updateUserError: Throwable? = null
    var updatedUserId: Int? = null

    var deleteAnimalCalls = 0
    var deleteClientCalls = 0
    var animalDeleteCheckTotal: Int? = 0

    override suspend fun me(): MeDto {
        meCalls += 1
        meError?.let { throw it }
        return me
    }

    override suspend fun login(body: LoginRequestDto): TokenResponseDto {
        loginCalls += 1
        loginError?.let { throw it }
        return TokenResponseDto("access", "refresh", user = defaultUser(body.username))
    }

    override suspend fun logout(body: RefreshRequestDto) {
        logoutCalls += 1
        logoutTokens += body.refreshToken
    }

    override suspend fun changePassword(body: ChangePasswordRequestDto) {
        changePasswordBodies += body
        changePasswordError?.let { throw it }
    }

    override suspend fun clinicConfig(): ClinicConfigDto {
        clinicConfigError?.let { throw it }
        return clinicConfig
    }

    override suspend fun updateClinicConfig(body: ClinicConfigUpdateDto): ClinicConfigDto {
        lastClinicUpdate = body
        clinicUpdateError?.let { throw it }
        return clinicConfig.copy(pagination = body.pagination ?: clinicConfig.pagination)
    }

    override suspend fun users(
        query: String?,
        includeInactive: Int?,
        limit: Int,
        offset: Int,
    ): UserPageDto {
        userQueries += query
        includeInactiveFlags += includeInactive
        usersError?.let { throw it }
        return usersPage
    }

    override suspend fun createUser(body: UserCreateDto): UserDto {
        createUserCalls += 1
        createUserError?.let { throw it }
        return createdUser
    }

    override suspend fun updateUser(id: Int, body: UserUpdateDto): UserDto {
        updatedUserId = id
        updateUserError?.let { throw it }
        return updatedUser
    }

    override suspend fun deleteAnimal(id: Int) {
        deleteAnimalCalls += 1
    }

    override suspend fun deleteClient(id: Int) {
        deleteClientCalls += 1
    }

    override suspend fun animalDeleteCheck(id: Int): AnimalDeleteCheckDto =
        AnimalDeleteCheckDto(animalDeleteCheckTotal ?: 0, animalDeleteCheckTotal ?: 0)

    override suspend fun refresh(body: RefreshRequestDto): TokenResponseDto = TODO("no usado")

    override suspend fun deactivateUser(id: Int) = TODO("no usado")

    override suspend fun activateUser(id: Int): UserDto = TODO("no usado")

    override suspend fun resetUserPassword(id: Int, body: AdminPasswordDto) = TODO("no usado")

    override suspend fun species(): List<SpecieDto> = TODO("no usado")

    override suspend fun breeds(specieId: Int?): List<BreedDto> = TODO("no usado")

    override suspend fun colors(specieId: Int?): List<ColorDto> = TODO("no usado")

    override suspend fun clients(
        query: String?,
        updatedSince: String?,
        limit: Int,
        offset: Int,
    ): ClientPageDto = TODO("no usado")

    override suspend fun createClient(
        idempotencyKey: String,
        body: ClientWriteDto,
    ): ClientDto = TODO("no usado")

    override suspend fun updateClient(
        id: Int,
        idempotencyKey: String,
        body: ClientWriteDto,
    ): ClientDto = TODO("no usado")

    override suspend fun clientDeleteCheck(id: Int): ClientDeleteCheckDto = TODO("no usado")

    override suspend fun animals(
        query: String?,
        ownerId: Int?,
        updatedSince: String?,
        limit: Int,
        offset: Int,
    ): AnimalPageDto = TODO("no usado")

    override suspend fun createAnimal(
        idempotencyKey: String,
        body: AnimalWriteDto,
    ): AnimalDto = TODO("no usado")

    override suspend fun updateAnimal(
        id: Int,
        idempotencyKey: String,
        body: AnimalWriteDto,
    ): AnimalDto = TODO("no usado")

    companion object {
        fun defaultMe() = MeDto(
            id = 1,
            username = "admin",
            email = "admin@medvet.local",
            fullName = "Administrador",
            role = "admin",
            permissions = listOf("user.view_user"),
        )

        fun defaultUser(username: String = "admin") = UserDto(
            id = 1,
            username = username,
            email = "admin@medvet.local",
            fullName = "Administrador",
            role = "admin",
        )
    }
}

class FakeAuthGateway : AuthGateway {
    var changePasswordResult: Result<Unit> = Result.success(Unit)
    var overrideServerUrlResult = true
    var changePasswordCalls = 0
    var logoutCalls = 0
    var overriddenUrl: String? = null

    override val state: MutableStateFlow<SessionState> = MutableStateFlow(SessionState.LoggedOut)

    override suspend fun bootstrap() = Unit

    override suspend fun login(username: String, password: String): Result<Unit> = Result.success(Unit)

    override suspend fun logout() {
        logoutCalls += 1
    }

    override suspend fun changePassword(currentPassword: String, newPassword: String): Result<Unit> {
        changePasswordCalls += 1
        return changePasswordResult
    }

    override suspend fun refreshProfile() = Unit

    override suspend fun overrideServerUrl(url: String): Boolean {
        overriddenUrl = url
        return overrideServerUrlResult
    }
}

class FakeClientDao : ClientDao {
    val rows = mutableMapOf<String, ClientEntity>()
    val contactRows = mutableMapOf<String, List<ClientContactEntity>>()
    var sameNameCount = 0
    var animalCount = 0
    private val published = MutableStateFlow<Map<String, ClientEntity>>(emptyMap())

    private fun publish() {
        published.value = rows.toMap()
    }

    override suspend fun get(localId: String): ClientWithContacts? = rows[localId]?.let {
        ClientWithContacts(it, contactRows[localId].orEmpty())
    }

    override suspend fun findByServerId(serverId: Int): ClientEntity? =
        rows.values.firstOrNull { it.serverId == serverId }

    override suspend fun upsert(client: ClientEntity) {
        rows[client.localId] = client
        publish()
    }

    override suspend fun clearContacts(localId: String) {
        contactRows[localId] = emptyList()
    }

    override suspend fun upsertContacts(contacts: List<ClientContactEntity>) {
        contacts.groupBy { it.clientLocalId }.forEach { (clientId, items) ->
            contactRows[clientId] = contactRows[clientId].orEmpty() + items
        }
    }

    override suspend fun markSynced(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId, syncStatus = SyncStatus.SYNCED)
        publish()
    }

    override suspend fun markStatus(localId: String, status: SyncStatus) {
        rows[localId] = rows.getValue(localId).copy(syncStatus = status)
        publish()
    }

    override suspend fun delete(localId: String) {
        rows.remove(localId)
        publish()
    }

    override suspend fun animalCount(localId: String): Int = animalCount

    override suspend fun countSameName(name: String, localId: String): Int = sameNameCount

    override fun observe(query: String): Flow<List<ClientWithContacts>> = published.map { all ->
        all.values
            .filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
            .map { ClientWithContacts(it, contactRows[it.localId].orEmpty()) }
    }

    override fun observeOne(localId: String): Flow<ClientWithContacts?> = published.map { all ->
        all[localId]?.let { ClientWithContacts(it, contactRows[localId].orEmpty()) }
    }

    override fun observeAllClients(): Flow<List<ClientEntity>> = published.map { it.values.toList() }
}

class FakeAnimalDao : AnimalDao {
    val rows = mutableMapOf<String, AnimalEntity>()
    private val published = MutableStateFlow<Map<String, AnimalEntity>>(emptyMap())

    private fun publish() {
        published.value = rows.toMap()
    }

    override suspend fun get(localId: String): AnimalEntity? = rows[localId]

    override suspend fun findByServerId(serverId: Int): AnimalEntity? =
        rows.values.firstOrNull { it.serverId == serverId }

    override suspend fun upsert(animal: AnimalEntity) {
        rows[animal.localId] = animal
        publish()
    }

    override suspend fun markSynced(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId, syncStatus = SyncStatus.SYNCED)
        publish()
    }

    override suspend fun markStatus(localId: String, status: SyncStatus) {
        rows[localId] = rows.getValue(localId).copy(syncStatus = status)
        publish()
    }

    override suspend fun delete(localId: String) {
        rows.remove(localId)
        publish()
    }

    override suspend fun reassignOwner(localId: String, ownerLocalId: String) {
        rows[localId] = rows.getValue(localId).copy(ownerLocalId = ownerLocalId)
        publish()
    }

    override fun observe(query: String): Flow<List<AnimalEntity>> = published.map { all ->
        all.values.filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
    }

    override fun observeByOwner(ownerLocalId: String): Flow<List<AnimalEntity>> = published.map { all ->
        all.values.filter { it.ownerLocalId == ownerLocalId }
    }

    override fun observeOne(localId: String): Flow<AnimalEntity?> = published.map { it[localId] }
}

class FakePendingOpDao : PendingOpDao {
    val rows = mutableListOf<PendingSyncOpEntity>()
    private val count = MutableStateFlow(0)
    private val failed = MutableStateFlow<List<PendingSyncOpEntity>>(emptyList())

    private fun publish() {
        count.value = rows.size
        failed.value = rows.filter { it.lastError != null }
    }

    override suspend fun insert(op: PendingSyncOpEntity) {
        rows.add(op)
        publish()
    }

    override suspend fun all(): List<PendingSyncOpEntity> = rows.toList()

    override suspend fun forEntity(localId: String): List<PendingSyncOpEntity> =
        rows.filter { it.entityLocalId == localId }

    override suspend fun delete(id: String) {
        rows.removeAll { it.id == id }
        publish()
    }

    override suspend fun deleteForEntity(localId: String) {
        rows.removeAll { it.entityLocalId == localId }
        publish()
    }

    override suspend fun markAttempt(id: String, error: String?) {
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0) {
            rows[index] = rows[index].copy(attempts = rows[index].attempts + 1, lastError = error)
            publish()
        }
    }

    override fun observePendingCount(): Flow<Int> = count

    override fun observeFailedOps(entityType: String): Flow<List<PendingSyncOpEntity>> = failed.map { ops ->
        ops.filter { it.entityType == entityType }
    }
}

class FakeCatalogDao : CatalogDao {
    override suspend fun upsertSpecies(items: List<SpecieEntity>) = Unit

    override suspend fun upsertBreeds(items: List<BreedEntity>) = Unit

    override suspend fun upsertColors(items: List<ColorEntity>) = Unit

    override suspend fun specieName(id: Int): String? = null

    override suspend fun breedName(id: Int): String? = null

    override suspend fun colorName(id: Int): String? = null

    override fun observeSpecies(): Flow<List<SpecieEntity>> = flowOf(emptyList())

    override fun observeBreeds(specieId: Int): Flow<List<BreedEntity>> = flowOf(emptyList())

    override fun observeColors(specieId: Int): Flow<List<ColorEntity>> = flowOf(emptyList())
}
