package com.medvet.android.testing

import com.medvet.android.core.network.ConnectivityObserver
import com.medvet.android.core.datastore.AgendaPreference
import com.medvet.android.core.datastore.AgendaPreferencesStorage
import com.medvet.android.core.datastore.ServerUrlStorage
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.core.session.SignupData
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
import com.medvet.android.data.remote.dto.EmailLogDto
import com.medvet.android.data.remote.dto.EmailLogPageDto
import com.medvet.android.data.remote.dto.SmtpConfigUpdateDto
import com.medvet.android.data.remote.dto.SmtpTestDto
import com.medvet.android.data.remote.dto.SmtpTestResultDto
import okhttp3.RequestBody
import okio.Buffer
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
import com.medvet.android.data.remote.dto.SignupRequestDto
import com.medvet.android.data.remote.dto.SignupStatusDto
import com.medvet.android.data.remote.dto.SearchResultDto
import com.medvet.android.data.remote.dto.SpecieDto
import com.medvet.android.data.remote.dto.TodoListDto
import com.medvet.android.data.remote.dto.TokenResponseDto
import com.medvet.android.data.remote.dto.UserCreateDto
import com.medvet.android.data.remote.dto.UserDto
import com.medvet.android.data.remote.dto.UserPageDto
import com.medvet.android.data.remote.dto.UserUpdateDto
import com.medvet.android.data.remote.dto.WhatsAppRemindersDto
import com.medvet.android.data.remote.dto.InvoiceDto
import com.medvet.android.data.remote.dto.InvoiceSerieDto
import com.medvet.android.data.remote.dto.InvoiceSeriePatchDto
import com.medvet.android.data.remote.dto.InvoiceSerieWriteDto
import com.medvet.android.data.remote.dto.PaymentCreateDto
import com.medvet.android.data.remote.dto.PaymentMethodDto
import com.medvet.android.data.remote.dto.PaymentMethodWriteDto
import com.medvet.android.data.remote.dto.PaymentRegisterDto
import com.medvet.android.data.remote.dto.PaymentRowDto
import com.medvet.android.data.remote.dto.PaymentServiceDto
import com.medvet.android.data.remote.dto.PaymentUpdateDto
import com.medvet.android.data.remote.dto.FinanceActivityDto
import com.medvet.android.data.remote.dto.FinanceMonthDto
import com.medvet.android.data.remote.dto.FinancePeriodDto
import com.medvet.android.data.remote.dto.FinanceSummaryDto
import com.medvet.android.data.remote.dto.UnpaidServiceDto
import com.medvet.android.data.local.PaymentAdjustmentEntity
import com.medvet.android.data.local.PaymentDao
import com.medvet.android.data.local.PaymentInstallmentEntity
import com.medvet.android.data.local.PaymentMethodEntity
import com.medvet.android.data.local.PaymentRegisterEntity
import com.medvet.android.data.local.PaymentServiceEntity
import com.medvet.android.data.local.UnpaidServiceEntity
import com.medvet.android.data.remote.dto.AttachmentDto
import com.medvet.android.data.remote.dto.BoosterDto
import com.medvet.android.data.remote.dto.ConsultationTypeDto
import com.medvet.android.data.remote.dto.ExamCategoryDto
import com.medvet.android.data.remote.dto.ExamNameDto
import com.medvet.android.data.remote.dto.ExamNameWriteDto
import com.medvet.android.data.remote.dto.SyncPullRequestDto
import com.medvet.android.data.remote.dto.SyncPullResponseDto
import com.medvet.android.data.remote.dto.SyncPushOperationDto
import com.medvet.android.data.remote.dto.SyncPushRequestDto
import com.medvet.android.data.remote.dto.SyncPushResponseDto
import com.medvet.android.data.remote.dto.SyncPushResultDto
import com.medvet.android.data.remote.dto.VaccineTypeDto
import com.medvet.android.core.sync.AttachmentStore
import com.medvet.android.data.local.ClinicalCatalogDao
import com.medvet.android.data.local.ConsultationDao
import com.medvet.android.data.local.ConsultationEntity
import com.medvet.android.data.local.ConsultationTypeEntity
import com.medvet.android.data.local.ExamCategoryEntity
import com.medvet.android.data.local.ExamDao
import com.medvet.android.data.local.ExamEntity
import com.medvet.android.data.local.ExamNameEntity
import com.medvet.android.data.local.ExamNameRefEntity
import com.medvet.android.data.local.TimelineDao
import com.medvet.android.data.local.ClientServiceRow
import com.medvet.android.data.local.TimelineRow
import com.medvet.android.data.local.VaccineDao
import com.medvet.android.data.local.VaccineEntity
import com.medvet.android.data.local.VaccineTypeEntity
import okhttp3.MultipartBody
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.HttpException

data class EmailSendCall(
    val idempotencyKey: String,
    val toEmail: String,
    val subject: String,
    val body: String,
    val kind: String,
    val hasAttachment: Boolean,
    val attachmentHeader: String?,
)

data class EmailQuery(
    val status: String?,
    val kind: String?,
    val limit: Int,
    val offset: Int,
)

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
    var periodicRequests = 0
    var periodicCancels = 0
    var syncNowCalls = 0

    override fun requestSync() {
        requests += 1
    }

    override fun requestPeriodicSync() {
        periodicRequests += 1
    }

    override fun cancelPeriodicSync() {
        periodicCancels += 1
    }

    override suspend fun syncNow() {
        syncNowCalls += 1
    }
}

class FakeSessionDataWiper : com.medvet.android.core.sync.SessionDataWiper {
    var wipeCalls = 0

    override suspend fun wipe() {
        wipeCalls += 1
    }
}

class FakeSyncStateStore : SyncStateStore {
    var clients: String? = null
    var animals: String? = null
    var clinical: String? = null
    var clearCalls = 0

    override suspend fun lastClientsSync(): String? = clients

    override suspend fun setLastClientsSync(value: String) {
        clients = value
    }

    override suspend fun lastAnimalsSync(): String? = animals

    override suspend fun setLastAnimalsSync(value: String) {
        animals = value
    }

    override suspend fun lastClinicalSync(): String? = clinical

    override suspend fun setLastClinicalSync(value: String) {
        clinical = value
    }

    override suspend fun clear() {
        clients = null
        animals = null
        clinical = null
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

    var signupStatusOpen: Boolean = false
    var signupStatusError: Throwable? = null
    var signupStatusCalls = 0
    var signupError: Throwable? = null
    var signupCalls = 0
    val signupBodies = mutableListOf<SignupRequestDto>()
    var signupResponse: TokenResponseDto? = null

    var logoutCalls = 0
    val logoutTokens = mutableListOf<String>()

    var changePasswordError: Throwable? = null
    val changePasswordBodies = mutableListOf<ChangePasswordRequestDto>()

    var clinicConfig: ClinicConfigDto = ClinicConfigDto("₲", 10, "Pie de prueba")
    var clinicConfigError: Throwable? = null
    var clinicUpdateError: Throwable? = null
    var lastClinicUpdate: ClinicConfigUpdateDto? = null
    var smtpUpdateError: Throwable? = null
    var lastSmtpUpdate: SmtpConfigUpdateDto? = null
    var testSmtpError: Throwable? = null
    var testSmtpResult: SmtpTestResultDto = SmtpTestResultDto()
    val testSmtpCalls = mutableListOf<SmtpTestDto?>()
    var emailSendError: Throwable? = null
    var emailSendResult: EmailLogDto = defaultEmailLog()
    val emailSendCalls = mutableListOf<EmailSendCall>()
    var emailLogsPage: EmailLogPageDto = EmailLogPageDto()
    var emailLogsError: Throwable? = null
    val emailQueries = mutableListOf<EmailQuery>()

    var todosResult: TodoListDto = TodoListDto()
    var todosError: Throwable? = null
    var todosCalls = 0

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

    override suspend fun signupStatus(): SignupStatusDto {
        signupStatusCalls += 1
        signupStatusError?.let { throw it }
        return SignupStatusDto(signupOpen = signupStatusOpen)
    }

    override suspend fun signup(body: SignupRequestDto): TokenResponseDto {
        signupCalls += 1
        signupBodies += body
        signupError?.let { throw it }
        return signupResponse ?: TokenResponseDto(
            accessToken = "access-signup",
            refreshToken = "refresh-signup",
            user = defaultUser(body.username),
        )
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
        return clinicConfig.copy(
            currencySymbol = body.currencySymbol ?: clinicConfig.currencySymbol,
            pagination = body.pagination ?: clinicConfig.pagination,
            documentFooter = body.documentFooter ?: clinicConfig.documentFooter,
            commercialName = body.commercialName,
            legalName = body.legalName,
            taxId = body.taxId,
            address = body.address,
            phone = body.phone,
            whatsapp = body.whatsapp,
            contactEmail = body.contactEmail,
            bankName = body.bankName,
            bankAccountName = body.bankAccountName,
            bankAccountNumber = body.bankAccountNumber,
            bankIban = body.bankIban,
            bankAlias = body.bankAlias,
        )
    }

    override suspend fun todos(): TodoListDto {
        todosCalls += 1
        todosError?.let { throw it }
        return todosResult
    }

    override suspend fun updateSmtpConfig(body: SmtpConfigUpdateDto): ClinicConfigDto {
        lastSmtpUpdate = body
        smtpUpdateError?.let { throw it }
        val configured = when {
            body.smtpPassword.isNullOrEmpty() && body.smtpPassword == "" -> false
            body.smtpPassword != null -> true
            else -> clinicConfig.smtpPasswordConfigured
        }
        return clinicConfig.copy(
            smtpHost = body.smtpHost,
            smtpPort = body.smtpPort,
            smtpEncryption = body.smtpEncryption,
            smtpUser = body.smtpUser,
            smtpPasswordConfigured = configured,
            smtpFromEmail = body.smtpFromEmail,
            smtpReplyToEmail = body.smtpReplyToEmail,
        )
    }

    override suspend fun testSmtp(body: SmtpTestDto): SmtpTestResultDto {
        testSmtpCalls += body
        testSmtpError?.let { throw it }
        return testSmtpResult
    }

    override suspend fun sendEmail(
        idempotencyKey: String,
        toEmail: RequestBody,
        subject: RequestBody,
        body: RequestBody,
        kind: RequestBody,
        file: MultipartBody.Part?,
    ): EmailLogDto {
        val to = toEmail.readText()
        val subjectText = subject.readText()
        val bodyText = body.readText()
        val kindText = kind.readText()
        emailSendCalls += EmailSendCall(
            idempotencyKey = idempotencyKey,
            toEmail = to,
            subject = subjectText,
            body = bodyText,
            kind = kindText,
            hasAttachment = file != null,
            attachmentHeader = file?.headers?.get("Content-Disposition"),
        )
        emailSendError?.let { throw it }
        return emailSendResult.copy(
            toEmail = to,
            subject = subjectText,
            body = bodyText,
            kind = kindText,
        )
    }

    override suspend fun emails(
        status: String?,
        kind: String?,
        limit: Int,
        offset: Int,
    ): EmailLogPageDto {
        emailQueries += EmailQuery(status, kind, limit, offset)
        emailLogsError?.let { throw it }
        return emailLogsPage
    }

    private fun RequestBody.readText(): String = Buffer().also { writeTo(it) }.readUtf8()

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
        onUpdateAppointment?.invoke()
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

    var attendCalls = 0
    val attendBodies = mutableListOf<com.medvet.android.data.remote.dto.ConsultationWriteDto>()
    var attendError: Throwable? = null
    var attendConsultationId = 800

    override suspend fun attendAppointment(
        id: Int,
        idempotencyKey: String,
        body: com.medvet.android.data.remote.dto.ConsultationWriteDto,
    ): com.medvet.android.data.remote.dto.AppointmentAttendDto {
        attendCalls += 1
        attendBodies += body
        attendError?.let { throw it }
        return com.medvet.android.data.remote.dto.AppointmentAttendDto(
            appointment = defaultAppointment().copy(
                id = id,
                status = "attended",
                consultationId = attendConsultationId,
            ),
            consultation = com.medvet.android.data.remote.dto.ConsultationDto(
                id = attendConsultationId,
                animalId = 3,
                date = body.date,
                consultationTypeId = body.consultationTypeId,
                appointmentId = id,
            ),
        )
    }

    var deleteAppointmentCalls = 0
    val appointmentDeletes = mutableListOf<Int>()
    var deleteAppointmentResponseCode: Int? = null
    var onClients: (suspend () -> Unit)? = null
    var onUpdateClient: (suspend () -> Unit)? = null
    var onUpdateAppointment: (suspend () -> Unit)? = null
    var createdClientId = 1
    var clientList: List<ClientDto> = emptyList()

    override suspend fun deleteAppointment(id: Int): retrofit2.Response<AppointmentDeleteResultDto> {
        deleteAppointmentCalls += 1
        appointmentDeletes += id
        deleteAppointmentResponseCode?.let { code ->
            return retrofit2.Response.error(
                code,
                "{}".toResponseBody("application/json".toMediaType()),
            )
        }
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

    var unpaidRows: List<UnpaidServiceDto> = emptyList()
    var unpaidError: Throwable? = null
    val unpaidQueries = mutableListOf<Triple<String?, String?, Int?>>()

    var createdPayment: PaymentRegisterDto = defaultPaymentRegister()
    var paymentCreateError: Throwable? = null
    val paymentCreates = mutableListOf<Pair<String?, PaymentCreateDto>>()

    var paymentResult: PaymentRegisterDto = defaultPaymentRegister()
    var paymentError: Throwable? = null

    // why: deja la lectura del detalle suspendida a mitad de vuelo para probar el estado de
    // carga del ViewModel antes de que responda la red — #77
    var paymentGate: CompletableDeferred<Unit>? = null

    var paymentUpdateError: Throwable? = null
    val paymentUpdates = mutableListOf<Pair<Int, PaymentUpdateDto>>()

    var paymentMethodsList: List<PaymentMethodDto> = emptyList()
    var paymentMethodsError: Throwable? = null

    var createdPaymentMethod: PaymentMethodDto = PaymentMethodDto(1, "Efectivo")
    var createPaymentMethodError: Throwable? = null
    val createdPaymentMethodNames = mutableListOf<String>()

    var invoiceSeriesList: List<InvoiceSerieDto> = emptyList()
    var invoiceSeriesError: Throwable? = null
    var createdInvoiceSerie: InvoiceSerieDto = defaultInvoiceSerie()
    var createInvoiceSerieError: Throwable? = null
    var updateInvoiceSerieError: Throwable? = null
    var deleteInvoiceSerieError: Throwable? = null
    val createdInvoiceSerieBodies = mutableListOf<InvoiceSerieWriteDto>()
    val updatedInvoiceSeries = mutableListOf<Pair<Int, InvoiceSeriePatchDto>>()
    val deletedInvoiceSeries = mutableListOf<Int>()

    var financeActivity: FinanceActivityDto = FinanceActivityDto(
        year = 2026,
        months = (1..12).map { FinanceMonthDto(month = it) },
    )
    var financeActivityError: Throwable? = null
    val financeActivityYears = mutableListOf<Int>()

    var financeSummary: FinanceSummaryDto = FinanceSummaryDto(
        period = FinancePeriodDto(year = 2026, month = 1),
    )
    var financeSummaryError: Throwable? = null
    val financeSummaryQueries = mutableListOf<Pair<Int?, Int?>>()

    override suspend fun unpaidServices(
        dateFrom: String?,
        dateTo: String?,
        clientId: Int?,
        limit: Int,
        offset: Int,
    ): List<UnpaidServiceDto> {
        unpaidQueries += Triple(dateFrom, dateTo, clientId)
        unpaidError?.let { throw it }
        return unpaidRows
    }

    override suspend fun createPayment(
        idempotencyKey: String?,
        body: PaymentCreateDto,
    ): PaymentRegisterDto {
        paymentCreates += idempotencyKey to body
        paymentCreateError?.let { throw it }
        return createdPayment
    }

    override suspend fun payment(id: Int): PaymentRegisterDto {
        paymentGate?.await()
        paymentError?.let { throw it }
        return paymentResult.copy(id = id)
    }

    override suspend fun updatePayment(
        id: Int,
        idempotencyKey: String?,
        body: PaymentUpdateDto,
    ): PaymentRegisterDto {
        paymentUpdates += id to body
        paymentUpdateError?.let { throw it }
        return paymentResult.copy(id = id)
    }

    override suspend fun paymentMethods(): List<PaymentMethodDto> {
        paymentMethodsError?.let { throw it }
        return paymentMethodsList
    }

    override suspend fun createPaymentMethod(body: PaymentMethodWriteDto): PaymentMethodDto {
        createdPaymentMethodNames += body.name
        createPaymentMethodError?.let { throw it }
        return createdPaymentMethod
    }

    override suspend fun invoiceSeries(): List<InvoiceSerieDto> {
        invoiceSeriesError?.let { throw it }
        return invoiceSeriesList
    }

    override suspend fun invoiceSerie(id: Int): InvoiceSerieDto = defaultInvoiceSerie().copy(id = id)

    override suspend fun createInvoiceSerie(body: InvoiceSerieWriteDto): InvoiceSerieDto {
        createdInvoiceSerieBodies += body
        createInvoiceSerieError?.let { throw it }
        return createdInvoiceSerie
    }

    override suspend fun updateInvoiceSerie(
        id: Int,
        body: InvoiceSeriePatchDto,
    ): InvoiceSerieDto {
        updatedInvoiceSeries += id to body
        updateInvoiceSerieError?.let { throw it }
        return createdInvoiceSerie.copy(id = id)
    }

    override suspend fun deleteInvoiceSerie(id: Int) {
        deletedInvoiceSeries += id
        deleteInvoiceSerieError?.let { throw it }
    }

    override suspend fun financeSummary(year: Int?, month: Int?): FinanceSummaryDto {
        financeSummaryQueries += year to month
        financeSummaryError?.let { throw it }
        return financeSummary
    }

    override suspend fun financeActivity(year: Int): FinanceActivityDto {
        financeActivityYears += year
        financeActivityError?.let { throw it }
        return financeActivity.copy(year = year)
    }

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

    override suspend fun species(): List<SpecieDto> = emptyList()

    override suspend fun breeds(specieId: Int?): List<BreedDto> = emptyList()

    override suspend fun colors(specieId: Int?): List<ColorDto> = emptyList()

    override suspend fun clients(
        query: String?,
        updatedSince: String?,
        limit: Int,
        offset: Int,
    ): ClientPageDto {
        onClients?.invoke()
        return ClientPageDto(clientList.drop(offset).take(limit), clientList.size, limit, offset)
    }

    override suspend fun createClient(
        idempotencyKey: String,
        body: ClientWriteDto,
    ): ClientDto = ClientDto(id = createdClientId, name = body.name)

    override suspend fun updateClient(
        id: Int,
        idempotencyKey: String,
        body: ClientWriteDto,
    ): ClientDto {
        onUpdateClient?.invoke()
        return ClientDto(id = id, name = body.name)
    }

    override suspend fun clientDeleteCheck(id: Int): ClientDeleteCheckDto = TODO("no usado")

    override suspend fun animals(
        query: String?,
        ownerId: Int?,
        updatedSince: String?,
        limit: Int,
        offset: Int,
    ): AnimalPageDto = AnimalPageDto(emptyList(), 0, limit, offset)

    var createdAnimalId = 5
    var createAnimalCalls = 0
    val createdAnimalBodies = mutableListOf<AnimalWriteDto>()

    override suspend fun createAnimal(
        idempotencyKey: String,
        body: AnimalWriteDto,
    ): AnimalDto {
        createAnimalCalls += 1
        createdAnimalBodies += body
        return AnimalDto(
            id = createdAnimalId,
            ownerId = body.ownerId,
            specieId = body.specieId,
            breedId = body.breedId,
            name = body.name,
        )
    }

    override suspend fun updateAnimal(
        id: Int,
        idempotencyKey: String,
        body: AnimalWriteDto,
    ): AnimalDto = TODO("no usado")

    var consultationTypeList: List<ConsultationTypeDto> = emptyList()
    var vaccineTypeList: List<VaccineTypeDto> = emptyList()
    var examCategoryList: List<ExamCategoryDto> = emptyList()
    var examNameList: List<ExamNameDto> = emptyList()
    var createdExamName: ExamNameDto = ExamNameDto(id = 500, name = "Examen nuevo", price = "0.00", categoryId = 1)
    var createExamNameError: Throwable? = null
    var createExamNameCalls = 0
    val createdExamNameBodies = mutableListOf<ExamNameWriteDto>()
    var boosterList: List<BoosterDto> = emptyList()
    var pullResponse: SyncPullResponseDto = SyncPullResponseDto(serverTime = "2026-12-10T10:00:00Z")
    var pullError: Throwable? = null
    var pullCalls = 0
    val pullSince = mutableListOf<String?>()
    var pushError: Throwable? = null
    var pushResponse: ((SyncPushRequestDto) -> SyncPushResponseDto)? = null
    var nextServerId = 900
    val pushKeys = mutableListOf<String>()
    val pushOperations = mutableListOf<SyncPushOperationDto>()
    var uploadError: Throwable? = null
    val uploadedExamIds = mutableListOf<Int>()

    override suspend fun consultationTypes(): List<ConsultationTypeDto> = consultationTypeList

    override suspend fun vaccineTypes(specieId: Int?): List<VaccineTypeDto> =
        vaccineTypeList.filter { it.vaccineForId == null || it.vaccineForId == specieId }

    override suspend fun examCategories(): List<ExamCategoryDto> = examCategoryList

    override suspend fun examNames(categoryId: Int?): List<ExamNameDto> =
        examNameList.filter { categoryId == null || it.categoryId == categoryId }

    override suspend fun createExamName(body: ExamNameWriteDto): ExamNameDto {
        createExamNameCalls += 1
        createdExamNameBodies += body
        createExamNameError?.let { throw it }
        return createdExamName
    }

    override suspend fun boosters(days: Int, overdue: Boolean): List<BoosterDto> = boosterList

    override suspend fun pullClinical(body: SyncPullRequestDto): SyncPullResponseDto {
        pullCalls += 1
        pullSince += body.since
        pullError?.let { throw it }
        return pullResponse
    }

    override suspend fun pushClinical(
        idempotencyKey: String,
        body: SyncPushRequestDto,
    ): SyncPushResponseDto {
        pushKeys += idempotencyKey
        pushOperations += body.operations
        pushError?.let { throw it }
        pushResponse?.let { return it(body) }
        return SyncPushResponseDto(
            body.operations.map { operation ->
                SyncPushResultDto(
                    localId = operation.localId,
                    status = "applied",
                    serverId = nextServerId++,
                )
            },
        )
    }

    override suspend fun uploadExamAttachment(
        id: Int,
        file: MultipartBody.Part,
    ): AttachmentDto {
        uploadedExamIds += id
        uploadError?.let { throw it }
        return AttachmentDto(
            attachmentName = file.headers?.get("Content-Disposition") ?: "adjunto.jpg",
            attachmentUrl = "/api/v1/exams/$id/attachment",
        )
    }

    var attachmentBytes: ByteArray = byteArrayOf(1, 2, 3)
    var attachmentContentType: String = "application/pdf"
    var downloadError: Throwable? = null
    val downloadedExamIds = mutableListOf<Int>()

    override suspend fun downloadExamAttachment(id: Int): okhttp3.ResponseBody {
        downloadedExamIds += id
        downloadError?.let { throw it }
        return attachmentBytes.toResponseBody(attachmentContentType.toMediaType())
    }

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

        fun defaultPaymentRegister(id: Int = 100) = PaymentRegisterDto(
            id = id,
            clientId = 3,
            clientName = "Ana Vera",
            installment = 1,
            total = "100000.00",
            paidAmount = "100000.00",
            pendingAmount = "0.00",
            installmentValue = "100000.00",
            installmentValues = listOf("100000.00"),
            fullyPaid = true,
            invoice = InvoiceDto(id = 1, number = "001-0000001", totalAmount = "100000.00"),
            payments = listOf(
                PaymentRowDto(1, 1, "Efectivo", "2026-12-11", amount = "100000.00"),
            ),
            services = listOf(
                PaymentServiceDto(10, "consultation", "2026-12-10", 5, "Firulais", "100000.00"),
            ),
            createdAt = "2026-12-11T10:00:00Z",
        )

        fun defaultInvoiceSerie(id: Int = 1) = InvoiceSerieDto(
            id = id,
            timbrado = "12345678",
            serie = "001",
            name = "Serie principal",
            startNumber = 1,
            currentNumber = 10,
            validFrom = "2026-01-01",
            validUntil = "2026-12-31",
            active = true,
        )

        fun defaultEmailLog(
            id: Int = 1,
            status: String = "sent",
            error: String? = null,
        ) = EmailLogDto(
            id = id,
            createdById = 1,
            toEmail = "cliente@medvet.local",
            subject = "Documento",
            body = "",
            kind = "document",
            status = status,
            error = error,
            sentAt = if (status == "sent") "2026-12-18T10:00:00Z" else null,
            createdAt = "2026-12-18T10:00:00Z",
        )
    }
}

class FakeAuthGateway : AuthGateway {
    var changePasswordResult: Result<Unit> = Result.success(Unit)
    var overrideServerUrlResult = true
    var changePasswordCalls = 0
    var logoutCalls = 0
    var overriddenUrl: String? = null
    var signupOpenResult: Result<Boolean> = Result.success(false)
    var signupResult: Result<Unit> = Result.success(Unit)
    var signupOpenCalls = 0
    val signupAttempts = mutableListOf<SignupData>()

    override val state: MutableStateFlow<SessionState> = MutableStateFlow(SessionState.LoggedOut)

    override suspend fun bootstrap() = Unit

    override suspend fun login(username: String, password: String): Result<Unit> = Result.success(Unit)

    override suspend fun signupOpen(): Result<Boolean> {
        signupOpenCalls += 1
        return signupOpenResult
    }

    override suspend fun signup(data: SignupData): Result<Unit> {
        signupAttempts += data
        return signupResult
    }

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

    override suspend fun setServerId(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId)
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

    override suspend fun setServerId(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId)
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

    override suspend fun deleteByOwner(ownerLocalId: String) {
        rows.entries.removeAll { (_, row) -> row.ownerLocalId == ownerLocalId }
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
    private val allOps = MutableStateFlow<List<PendingSyncOpEntity>>(emptyList())

    private fun publish() {
        count.value = rows.size
        failed.value = rows.filter { it.lastError != null }
        allOps.value = rows.toList()
    }

    override suspend fun insert(op: PendingSyncOpEntity) {
        rows.add(op)
        publish()
    }

    override suspend fun all(): List<PendingSyncOpEntity> = rows.toList()

    override fun observeAll(): Flow<List<PendingSyncOpEntity>> = allOps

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

    override suspend fun clearTerminal(id: String) {
        val index = rows.indexOfFirst { it.id == id && it.terminal }
        if (index >= 0) {
            rows[index] = rows[index].copy(attempts = 0, lastError = null, terminal = false)
            publish()
        }
    }

    override suspend fun markTerminal(id: String, error: String?) {
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0) {
            rows[index] = rows[index].copy(
                attempts = rows[index].attempts + 1,
                lastError = error,
                terminal = true,
            )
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

    override suspend fun setServerId(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId)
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

class FakeClinicalCatalogDao : ClinicalCatalogDao {
    val consultationTypes = mutableMapOf<Int, ConsultationTypeEntity>()
    val vaccineTypes = mutableMapOf<Int, VaccineTypeEntity>()
    val examCategories = mutableMapOf<Int, ExamCategoryEntity>()
    val examNames = mutableMapOf<String, ExamNameEntity>()

    override fun observeConsultationTypes(): Flow<List<ConsultationTypeEntity>> =
        flowOf(consultationTypes.values.sortedBy { it.name })

    override suspend fun consultationType(id: Int): ConsultationTypeEntity? = consultationTypes[id]

    override suspend fun upsertConsultationTypes(items: List<ConsultationTypeEntity>) {
        items.forEach { consultationTypes[it.id] = it }
    }

    override fun observeVaccineTypes(specieId: Int): Flow<List<VaccineTypeEntity>> =
        flowOf(vaccineTypes.values.filter { it.vaccineForId == null || it.vaccineForId == specieId })

    override suspend fun vaccineType(id: Int): VaccineTypeEntity? = vaccineTypes[id]

    override suspend fun upsertVaccineTypes(items: List<VaccineTypeEntity>) {
        items.forEach { vaccineTypes[it.id] = it }
    }

    override fun observeExamCategories(): Flow<List<ExamCategoryEntity>> =
        flowOf(examCategories.values.sortedBy { it.name })

    override suspend fun examCategory(id: Int): ExamCategoryEntity? = examCategories[id]

    override suspend fun upsertExamCategories(items: List<ExamCategoryEntity>) {
        items.forEach { examCategories[it.id] = it }
    }

    override fun observeExamNames(): Flow<List<ExamNameEntity>> =
        flowOf(examNames.values.sortedBy { it.name })

    override fun observeExamNames(categoryId: Int): Flow<List<ExamNameEntity>> =
        flowOf(examNames.values.filter { it.categoryId == categoryId }.sortedBy { it.name })

    override suspend fun examName(localId: String): ExamNameEntity? = examNames[localId]

    override suspend fun examNames(localIds: List<String>): List<ExamNameEntity> =
        localIds.mapNotNull { examNames[it] }

    override suspend fun examNameByServerId(serverId: Int): ExamNameEntity? =
        examNames.values.firstOrNull { it.serverId == serverId }

    override suspend fun upsertExamName(item: ExamNameEntity) {
        examNames[item.localId] = item
    }

    override suspend fun upsertExamNames(items: List<ExamNameEntity>) {
        items.forEach { examNames[it.localId] = it }
    }

    override suspend fun markExamNameSynced(localId: String, serverId: Int) {
        examNames[localId]?.let { examNames[localId] = it.copy(serverId = serverId) }
    }
}

class FakeConsultationDao : ConsultationDao {
    val rows = mutableMapOf<String, ConsultationEntity>()

    override fun observeByAnimal(animalLocalId: String): Flow<List<ConsultationEntity>> =
        flowOf(rows.values.filter { it.animalLocalId == animalLocalId }.sortedByDescending { it.date })

    override suspend fun get(localId: String): ConsultationEntity? = rows[localId]

    override suspend fun findByServerId(serverId: Int): ConsultationEntity? =
        rows.values.firstOrNull { it.serverId == serverId }

    override suspend fun findByAppointment(appointmentLocalId: String): ConsultationEntity? =
        rows.values.firstOrNull { it.appointmentLocalId == appointmentLocalId }

    override suspend fun upsert(item: ConsultationEntity) {
        rows[item.localId] = item
    }

    override suspend fun upsertAll(items: List<ConsultationEntity>) {
        items.forEach { rows[it.localId] = it }
    }

    override suspend fun markSynced(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId, syncStatus = SyncStatus.SYNCED)
    }

    override suspend fun setServerId(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId)
    }

    override suspend fun markStatus(localId: String, status: SyncStatus) {
        rows[localId] = rows.getValue(localId).copy(syncStatus = status)
    }

    override suspend fun delete(localId: String) {
        rows.remove(localId)
    }
}

class FakeVaccineDao : VaccineDao {
    val rows = mutableMapOf<String, VaccineEntity>()

    override fun observeByAnimal(animalLocalId: String): Flow<List<VaccineEntity>> =
        flowOf(rows.values.filter { it.animalLocalId == animalLocalId }.sortedByDescending { it.date })

    override fun observeBoosters(): Flow<List<VaccineEntity>> =
        flowOf(rows.values.filter { !it.booster.isNullOrBlank() }.sortedBy { it.booster })

    override suspend fun get(localId: String): VaccineEntity? = rows[localId]

    override suspend fun findByServerId(serverId: Int): VaccineEntity? =
        rows.values.firstOrNull { it.serverId == serverId }

    override suspend fun upsert(item: VaccineEntity) {
        rows[item.localId] = item
    }

    override suspend fun upsertAll(items: List<VaccineEntity>) {
        items.forEach { rows[it.localId] = it }
    }

    override suspend fun markSynced(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId, syncStatus = SyncStatus.SYNCED)
    }

    override suspend fun setServerId(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId)
    }

    override suspend fun markStatus(localId: String, status: SyncStatus) {
        rows[localId] = rows.getValue(localId).copy(syncStatus = status)
    }

    override suspend fun delete(localId: String) {
        rows.remove(localId)
    }
}

class FakeExamDao : ExamDao {
    val rows = mutableMapOf<String, ExamEntity>()
    val refs = mutableMapOf<String, MutableList<ExamNameRefEntity>>()

    override fun observeByAnimal(animalLocalId: String): Flow<List<ExamEntity>> =
        flowOf(rows.values.filter { it.animalLocalId == animalLocalId }.sortedByDescending { it.date })

    override suspend fun get(localId: String): ExamEntity? = rows[localId]

    override suspend fun findByServerId(serverId: Int): ExamEntity? =
        rows.values.firstOrNull { it.serverId == serverId }

    override suspend fun upsert(item: ExamEntity) {
        rows[item.localId] = item
    }

    override suspend fun upsertAll(items: List<ExamEntity>) {
        items.forEach { rows[it.localId] = it }
    }

    override suspend fun markSynced(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId, syncStatus = SyncStatus.SYNCED)
    }

    override suspend fun setServerId(localId: String, serverId: Int) {
        rows[localId] = rows.getValue(localId).copy(serverId = serverId)
    }

    override suspend fun markStatus(localId: String, status: SyncStatus) {
        rows[localId] = rows.getValue(localId).copy(syncStatus = status)
    }

    override suspend fun markAttachmentUploaded(localId: String, name: String, url: String) {
        rows[localId] = rows.getValue(localId).copy(
            attachmentUploaded = true,
            attachmentName = name,
            attachmentUrl = url,
        )
    }

    override suspend fun delete(localId: String) {
        rows.remove(localId)
    }

    override suspend fun insertRefs(refs: List<ExamNameRefEntity>) {
        refs.groupBy { it.examLocalId }.forEach { (examId, items) ->
            this.refs.getOrPut(examId) { mutableListOf() }.addAll(items)
        }
    }

    override suspend fun clearRefs(examLocalId: String) {
        refs[examLocalId]?.clear()
    }

    override suspend fun nameLocalIds(examLocalId: String): List<String> =
        refs[examLocalId].orEmpty().map { it.examNameLocalId }
}

class FakeTimelineDao : TimelineDao {
    val rows = mutableListOf<TimelineRow>()
    val clientServices = MutableStateFlow<Map<String, List<ClientServiceRow>>>(emptyMap())
    var observeClientServicesCalls: Int = 0

    override fun observeTimeline(animalLocalId: String): Flow<List<TimelineRow>> =
        flowOf(rows.sortedWith(compareByDescending<TimelineRow> { it.date }.thenByDescending { it.serverId ?: -1 }))

    override fun observeClientServices(ownerLocalId: String): Flow<List<ClientServiceRow>> {
        observeClientServicesCalls += 1
        return clientServices.map { byOwner ->
            byOwner[ownerLocalId].orEmpty()
                .sortedWith(compareByDescending<ClientServiceRow> { it.date }.thenByDescending { it.serverId ?: -1 })
        }
    }
}

class FakePaymentDao : PaymentDao {
    var failClearUnpaid: Boolean = false
    var failUpsertPayment: Boolean = false

    // why: simula el fallo de Room de la escritura de cache del refresco de metodos de pago — #14
    var failReplaceMethods: Boolean = false
    val methods = mutableMapOf<Int, PaymentMethodEntity>()
    val unpaid = mutableListOf<UnpaidServiceEntity>()
    val payments = mutableMapOf<Int, PaymentRegisterEntity>()
    val installments = mutableMapOf<Int, MutableList<PaymentInstallmentEntity>>()
    val adjustments = mutableMapOf<Int, MutableList<PaymentAdjustmentEntity>>()
    val services = mutableMapOf<Int, MutableList<PaymentServiceEntity>>()

    private val methodsFlow = MutableStateFlow<List<PaymentMethodEntity>>(emptyList())
    private val unpaidFlow = MutableStateFlow<List<UnpaidServiceEntity>>(emptyList())
    private val paymentsFlow = MutableStateFlow<Map<Int, PaymentRegisterEntity>>(emptyMap())
    private val installmentsFlow = MutableStateFlow<Map<Int, List<PaymentInstallmentEntity>>>(emptyMap())
    private val adjustmentsFlow = MutableStateFlow<Map<Int, List<PaymentAdjustmentEntity>>>(emptyMap())
    private val servicesFlow = MutableStateFlow<Map<Int, List<PaymentServiceEntity>>>(emptyMap())

    private fun publishMethods() {
        methodsFlow.value = methods.values.sortedBy { it.name }
    }

    private fun publishUnpaid() {
        unpaidFlow.value = unpaid.sortedWith(compareBy({ it.date }, { it.serviceId }))
    }

    private fun publishPayments() {
        paymentsFlow.value = payments.toMap()
    }

    private fun publishInstallments() {
        installmentsFlow.value = installments.mapValues { it.value.toList() }
    }

    private fun publishAdjustments() {
        adjustmentsFlow.value = adjustments.mapValues { it.value.toList() }
    }

    private fun publishServices() {
        servicesFlow.value = services.mapValues { it.value.toList() }
    }

    override fun observePaymentMethods(): Flow<List<PaymentMethodEntity>> = methodsFlow

    override suspend fun replacePaymentMethods(items: List<PaymentMethodEntity>) {
        if (failReplaceMethods) throw IllegalStateException("fallo de Room simulado")
        clearPaymentMethods()
        upsertPaymentMethods(items)
    }

    override suspend fun upsertPaymentMethods(items: List<PaymentMethodEntity>) {
        items.forEach { methods[it.id] = it }
        publishMethods()
    }

    override suspend fun clearPaymentMethods() {
        methods.clear()
        publishMethods()
    }

    override fun observeUnpaid(
        dateFrom: String?,
        dateTo: String?,
        clientId: Int?,
    ): Flow<List<UnpaidServiceEntity>> = unpaidFlow.map { rows ->
        rows.filter { row ->
            (dateFrom == null || row.date >= dateFrom) &&
                (dateTo == null || row.date <= dateTo) &&
                (clientId == null || row.clientId == clientId)
        }
    }

    override suspend fun insertUnpaid(items: List<UnpaidServiceEntity>) {
        items.forEach { item ->
            unpaid.removeAll { it.serviceId == item.serviceId }
            unpaid += item
        }
        publishUnpaid()
    }

    override suspend fun clearUnpaid() {
        // why: permite simular un fallo de Room en el refresco best-effort — #14
        if (failClearUnpaid) throw IllegalStateException("fallo de Room simulado")
        unpaid.clear()
        publishUnpaid()
    }

    override fun observePayment(id: Int): Flow<PaymentRegisterEntity?> = paymentsFlow.map { it[id] }

    override suspend fun payment(id: Int): PaymentRegisterEntity? = payments[id]

    override fun observePayments(): Flow<List<PaymentRegisterEntity>> =
        paymentsFlow.map { it.values.toList() }

    override suspend fun upsertPayment(register: PaymentRegisterEntity) {
        // why: permite simular un fallo de Room al cachear una operación ya confirmada — #14
        if (failUpsertPayment) throw IllegalStateException("fallo de Room simulado")
        payments[register.id] = register
        publishPayments()
    }

    override fun observeInstallments(paymentId: Int): Flow<List<PaymentInstallmentEntity>> =
        installmentsFlow.map { it[paymentId].orEmpty() }

    override fun observeAdjustments(paymentId: Int): Flow<List<PaymentAdjustmentEntity>> =
        adjustmentsFlow.map { it[paymentId].orEmpty() }

    override fun observePaymentServices(paymentId: Int): Flow<List<PaymentServiceEntity>> =
        servicesFlow.map { it[paymentId].orEmpty() }

    override suspend fun clearInstallments(paymentId: Int) {
        installments.remove(paymentId)
        publishInstallments()
    }

    override suspend fun insertInstallments(items: List<PaymentInstallmentEntity>) {
        items.forEach { item ->
            installments.getOrPut(item.paymentId) { mutableListOf() }.add(item)
        }
        publishInstallments()
    }

    override suspend fun clearAdjustments(paymentId: Int) {
        adjustments.remove(paymentId)
        publishAdjustments()
    }

    override suspend fun insertAdjustments(items: List<PaymentAdjustmentEntity>) {
        items.forEach { item ->
            adjustments.getOrPut(item.paymentId) { mutableListOf() }.add(item)
        }
        publishAdjustments()
    }

    override suspend fun clearPaymentServices(paymentId: Int) {
        services.remove(paymentId)
        publishServices()
    }

    override suspend fun insertPaymentServices(items: List<PaymentServiceEntity>) {
        items.forEach { item ->
            services.getOrPut(item.paymentId) { mutableListOf() }.add(item)
        }
        publishServices()
    }
}

class FakeAttachmentStore : AttachmentStore {
    val files = mutableMapOf<String, ByteArray>()
    var clearCalls = 0

    override fun read(path: String): ByteArray? = files[path]

    override fun fileName(path: String): String = path.substringAfterLast('/').ifBlank { "adjunto" }

    override fun clear() {
        clearCalls += 1
        files.clear()
    }
}

class FakeConnectivityObserver(online: Boolean = true) : ConnectivityObserver {
    val online = MutableStateFlow(online)
    override val isOnline: StateFlow<Boolean> = this.online
}

