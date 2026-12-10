package com.medvet.android.testing

import com.medvet.android.core.datastore.AgendaPreference
import com.medvet.android.core.datastore.AgendaPreferencesStorage
import com.medvet.android.core.datastore.ServerUrlStorage
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.core.session.StoredSession
import com.medvet.android.core.sync.SyncStateStore
import com.medvet.android.core.sync.SyncTrigger
import com.medvet.android.data.local.AnimalDao
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.AppointmentDao
import com.medvet.android.data.local.AppointmentEntity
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
import com.medvet.android.data.remote.dto.AppointmentCreateDto
import com.medvet.android.data.remote.dto.AppointmentDeleteResultDto
import com.medvet.android.data.remote.dto.AppointmentDto
import com.medvet.android.data.remote.dto.AppointmentPageDto
import com.medvet.android.data.remote.dto.AppointmentTransitionDto
import com.medvet.android.data.remote.dto.AppointmentUpdateDto
import com.medvet.android.data.remote.dto.BreedDto
import com.medvet.android.data.remote.dto.ChangePasswordRequestDto
import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.data.remote.dto.ClinicConfigUpdateDto
import com.medvet.android.data.remote.dto.DashboardSummaryDto
import com.medvet.android.data.remote.dto.ClientDeleteCheckDto
import com.medvet.android.data.remote.dto.ClientDto
import com.medvet.android.data.remote.dto.ClientPageDto
import com.medvet.android.data.remote.dto.ClientWriteDto
import com.medvet.android.data.remote.dto.ColorDto
import com.medvet.android.data.remote.dto.LoginRequestDto
import com.medvet.android.data.remote.dto.MeDto
import com.medvet.android.data.remote.dto.PulseDto
import com.medvet.android.data.remote.dto.RefreshRequestDto
import com.medvet.android.data.remote.dto.SearchResultDto
import com.medvet.android.data.remote.dto.SpecieDto
import com.medvet.android.data.remote.dto.TokenResponseDto
import com.medvet.android.data.remote.dto.UserCreateDto
import com.medvet.android.data.remote.dto.UserDto
import com.medvet.android.data.remote.dto.UserPageDto
import com.medvet.android.data.remote.dto.UserUpdateDto
import com.medvet.android.data.remote.dto.WhatsAppRemindersDto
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

    var appointmentPage: AppointmentPageDto = AppointmentPageDto(emptyList(), 0, 100, 0)
    var pulse: PulseDto = PulseDto("2026-12-09")
    var dashboardSummary: DashboardSummaryDto = DashboardSummaryDto("2026-12-09")
    var createdAppointment: AppointmentDto = defaultAppointment()
    var updatedAppointment: AppointmentDto = defaultAppointment()
    var transitionedAppointment: AppointmentDto = defaultAppointment()
    var appointmentCreateError: Throwable? = null
    var appointmentUpdateError: Throwable? = null
    var appointmentTransitionError: Throwable? = null
    val appointmentCreates = mutableListOf<AppointmentCreateDto>()
    val appointmentUpdates = mutableListOf<Pair<Int, AppointmentUpdateDto>>()
    val appointmentTransitions = mutableListOf<Pair<Int, AppointmentTransitionDto>>()
    val appointmentQueries = mutableListOf<Pair<String?, String>>()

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

    override suspend fun appointments(
        date: String?,
        view: String,
        status: String?,
        professionalId: Int?,
        updatedSince: String?,
        limit: Int,
        offset: Int,
    ): AppointmentPageDto {
        appointmentQueries += date to view
        return appointmentPage
    }

    override suspend fun pulse(date: String?): PulseDto = pulse

    override suspend fun dashboardSummary(date: String?): DashboardSummaryDto = dashboardSummary

    override suspend fun createAppointment(
        idempotencyKey: String,
        body: AppointmentCreateDto,
    ): AppointmentDto {
        appointmentCreates += body
        appointmentCreateError?.let { throw it }
        return createdAppointment
    }

    override suspend fun updateAppointment(
        id: Int,
        idempotencyKey: String,
        body: AppointmentUpdateDto,
    ): AppointmentDto {
        appointmentUpdates += id to body
        appointmentUpdateError?.let { throw it }
        return updatedAppointment.copy(id = id)
    }

    override suspend fun transitionAppointment(
        id: Int,
        body: AppointmentTransitionDto,
    ): AppointmentDto {
        appointmentTransitions += id to body
        appointmentTransitionError?.let { throw it }
        return transitionedAppointment.copy(id = id, status = body.status)
    }

    var deleteAppointmentCalls = 0
    val appointmentDeletes = mutableListOf<Int>()

    override suspend fun deleteAppointment(id: Int): retrofit2.Response<AppointmentDeleteResultDto> {
        deleteAppointmentCalls += 1
        appointmentDeletes += id
        return retrofit2.Response.success(AppointmentDeleteResultDto("deleted"))
    }

    var searchResult: SearchResultDto = SearchResultDto()
    var searchError: Throwable? = null
    val searchQueries = mutableListOf<String>()

    override suspend fun search(query: String): SearchResultDto {
        searchQueries += query
        searchError?.let { throw it }
        return searchResult
    }

    var remindersResult: WhatsAppRemindersDto = WhatsAppRemindersDto()
    var remindersError: Throwable? = null
    val reminderFilters = mutableListOf<Pair<Int, Int>>()

    override suspend fun whatsappReminders(
        boosterDays: Int,
        unpaidDays: Int,
    ): WhatsAppRemindersDto {
        reminderFilters += boosterDays to unpaidDays
        remindersError?.let { throw it }
        return remindersResult
    }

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
        fun defaultAppointment() = AppointmentDto(
            id = 10,
            animalId = 3,
            professionalId = null,
            consultationTypeName = "Consulta general",
            startAt = "2026-12-09T09:00:00Z",
            endAt = "2026-12-09T10:00:00Z",
            status = "pending",
        )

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

class FakeAppointmentDao : AppointmentDao {
    val rows = mutableMapOf<String, AppointmentEntity>()
    private val published = MutableStateFlow<Map<String, AppointmentEntity>>(emptyMap())

    private fun publish() {
        published.value = rows.toMap()
    }

    override fun observeRange(startAt: Long, endAt: Long): Flow<List<AppointmentEntity>> =
        published.map { all ->
            all.values
                .filter { it.startAt in startAt until endAt }
                .sortedBy { it.startAt }
        }

    override fun observeNext(fromAt: Long, limit: Int): Flow<List<AppointmentEntity>> =
        published.map { all ->
            all.values
                .filter {
                    it.startAt >= fromAt &&
                        it.status in setOf(
                            com.medvet.android.domain.model.AppointmentStatus.PENDING,
                            com.medvet.android.domain.model.AppointmentStatus.CONFIRMED,
                        )
                }
                .sortedBy { it.startAt }
                .take(limit)
        }

    override fun observeOne(localId: String): Flow<AppointmentEntity?> = published.map { it[localId] }

    override suspend fun get(localId: String): AppointmentEntity? = rows[localId]

    override suspend fun findByServerId(serverId: Int): AppointmentEntity? =
        rows.values.firstOrNull { it.serverId == serverId }

    override fun observePending(): Flow<List<AppointmentEntity>> = published.map { all ->
        all.values.filter { it.syncStatus != SyncStatus.SYNCED }
    }

    override suspend fun upsert(appointment: AppointmentEntity) {
        rows[appointment.localId] = appointment
        publish()
    }

    override suspend fun delete(localId: String) {
        rows.remove(localId)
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

    override suspend fun markSyncedStatus(localId: String, status: String) {
        rows[localId] = rows.getValue(localId).copy(status = status, syncStatus = SyncStatus.SYNCED)
        publish()
    }

    override suspend fun deleteSyncedNotIn(startAt: Long, endAt: Long, keepServerIds: List<Int>) {
        rows.entries.removeAll { (_, row) ->
            row.startAt in startAt until endAt &&
                row.syncStatus == SyncStatus.SYNCED &&
                row.serverId !in keepServerIds
        }
        publish()
    }
}

class FakeAgendaPreferencesStorage : AgendaPreferencesStorage {
    var stored: AgendaPreference = AgendaPreference()

    override suspend fun read(): AgendaPreference = stored

    override suspend fun write(view: String, dateEpochDay: Long) {
        stored = AgendaPreference(view, dateEpochDay)
    }
}
