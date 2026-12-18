package com.medvet.android.data.remote

import com.medvet.android.data.remote.dto.AdminPasswordDto
import com.medvet.android.data.remote.dto.AnimalDeleteCheckDto
import com.medvet.android.data.remote.dto.AnimalPageDto
import com.medvet.android.data.remote.dto.AnimalWriteDto
import com.medvet.android.data.remote.dto.AppointmentCreateDto
import com.medvet.android.data.remote.dto.AppointmentDeleteResultDto
import com.medvet.android.data.remote.dto.AppointmentDto
import com.medvet.android.data.remote.dto.AppointmentPageDto
import com.medvet.android.data.remote.dto.AppointmentAttendDto
import com.medvet.android.data.remote.dto.AppointmentTransitionDto
import com.medvet.android.data.remote.dto.AppointmentUpdateDto
import com.medvet.android.data.remote.dto.BreedDto
import com.medvet.android.data.remote.dto.ClientDeleteCheckDto
import com.medvet.android.data.remote.dto.ClientPageDto
import com.medvet.android.data.remote.dto.ClientWriteDto
import com.medvet.android.data.remote.dto.ColorDto
import com.medvet.android.data.remote.dto.SpecieDto
import com.medvet.android.data.remote.dto.ChangePasswordRequestDto
import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.data.remote.dto.ClinicConfigUpdateDto
import com.medvet.android.data.remote.dto.EmailLogDto
import com.medvet.android.data.remote.dto.EmailLogPageDto
import com.medvet.android.data.remote.dto.SmtpConfigUpdateDto
import com.medvet.android.data.remote.dto.SmtpTestDto
import com.medvet.android.data.remote.dto.SmtpTestResultDto
import com.medvet.android.data.remote.dto.BoosterDto
import com.medvet.android.data.remote.dto.AttachmentDto
import com.medvet.android.data.remote.dto.ConsultationTypeDto
import com.medvet.android.data.remote.dto.ConsultationWriteDto
import com.medvet.android.data.remote.dto.DashboardSummaryDto
import com.medvet.android.data.remote.dto.ExamCategoryDto
import com.medvet.android.data.remote.dto.ExamNameDto
import com.medvet.android.data.remote.dto.ExamNameWriteDto
import com.medvet.android.data.remote.dto.FinanceActivityDto
import com.medvet.android.data.remote.dto.FinanceSummaryDto
import com.medvet.android.data.remote.dto.SyncPullRequestDto
import com.medvet.android.data.remote.dto.SyncPullResponseDto
import com.medvet.android.data.remote.dto.SyncPushRequestDto
import com.medvet.android.data.remote.dto.SyncPushResponseDto
import com.medvet.android.data.remote.dto.VaccineTypeDto
import com.medvet.android.data.remote.dto.InvoiceSerieDto
import com.medvet.android.data.remote.dto.InvoiceSeriePatchDto
import com.medvet.android.data.remote.dto.InvoiceSerieWriteDto
import com.medvet.android.data.remote.dto.LoginRequestDto
import com.medvet.android.data.remote.dto.MeDto
import com.medvet.android.data.remote.dto.PaymentCreateDto
import com.medvet.android.data.remote.dto.PaymentMethodDto
import com.medvet.android.data.remote.dto.PaymentMethodWriteDto
import com.medvet.android.data.remote.dto.PaymentRegisterDto
import com.medvet.android.data.remote.dto.PaymentUpdateDto
import com.medvet.android.data.remote.dto.PulseDto
import com.medvet.android.data.remote.dto.RefreshRequestDto
import com.medvet.android.data.remote.dto.SearchResultDto
import com.medvet.android.data.remote.dto.SignupRequestDto
import com.medvet.android.data.remote.dto.SignupStatusDto
import com.medvet.android.data.remote.dto.TodoListDto
import com.medvet.android.data.remote.dto.TokenResponseDto
import com.medvet.android.data.remote.dto.UnpaidServiceDto
import com.medvet.android.data.remote.dto.WhatsAppRemindersDto
import com.medvet.android.data.remote.dto.UserCreateDto
import com.medvet.android.data.remote.dto.UserDto
import com.medvet.android.data.remote.dto.UserPageDto
import com.medvet.android.data.remote.dto.UserUpdateDto
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

interface MedVetApi {
    @POST("api/v1/auth/login")
    suspend fun login(@Body body: LoginRequestDto): TokenResponseDto

    @GET("api/v1/auth/signup/status")
    suspend fun signupStatus(): SignupStatusDto

    @POST("api/v1/auth/signup")
    suspend fun signup(@Body body: SignupRequestDto): TokenResponseDto

    @POST("api/v1/auth/refresh")
    suspend fun refresh(@Body body: RefreshRequestDto): TokenResponseDto

    @POST("api/v1/auth/logout")
    suspend fun logout(@Body body: RefreshRequestDto)

    @POST("api/v1/auth/change-password")
    suspend fun changePassword(@Body body: ChangePasswordRequestDto)

    @GET("api/v1/auth/me")
    suspend fun me(): MeDto

    @GET("api/v1/users")
    suspend fun users(
        @Query("q") query: String? = null,
        @Query("inactivos") includeInactive: Int? = null,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0,
    ): UserPageDto

    @POST("api/v1/users")
    suspend fun createUser(@Body body: UserCreateDto): UserDto

    @PATCH("api/v1/users/{id}")
    suspend fun updateUser(@Path("id") id: Int, @Body body: UserUpdateDto): UserDto

    @DELETE("api/v1/users/{id}")
    suspend fun deactivateUser(@Path("id") id: Int)

    @POST("api/v1/users/{id}/activate")
    suspend fun activateUser(@Path("id") id: Int): UserDto

    @POST("api/v1/users/{id}/password")
    suspend fun resetUserPassword(@Path("id") id: Int, @Body body: AdminPasswordDto)

    @GET("api/v1/config/clinic")
    suspend fun clinicConfig(): ClinicConfigDto

    @PATCH("api/v1/config/clinic")
    suspend fun updateClinicConfig(@Body body: ClinicConfigUpdateDto): ClinicConfigDto

    @PATCH("api/v1/config/clinic")
    suspend fun updateSmtpConfig(@Body body: SmtpConfigUpdateDto): ClinicConfigDto

    @POST("api/v1/config/clinic/test-smtp")
    suspend fun testSmtp(@Body body: SmtpTestDto): SmtpTestResultDto

    @Multipart
    @POST("api/v1/emails/send")
    suspend fun sendEmail(
        @Header("Idempotency-Key") idempotencyKey: String,
        @Part("to_email") toEmail: RequestBody,
        @Part("subject") subject: RequestBody,
        @Part("body") body: RequestBody,
        @Part("kind") kind: RequestBody,
        @Part file: MultipartBody.Part? = null,
    ): EmailLogDto

    @GET("api/v1/emails")
    suspend fun emails(
        @Query("status") status: String? = null,
        @Query("kind") kind: String? = null,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0,
    ): EmailLogPageDto

    @GET("api/v1/todos")
    suspend fun todos(): TodoListDto

    @GET("api/v1/catalogs/species")
    suspend fun species(): List<SpecieDto>

    @GET("api/v1/catalogs/breeds")
    suspend fun breeds(@Query("specie_id") specieId: Int? = null): List<BreedDto>

    @GET("api/v1/catalogs/colors")
    suspend fun colors(@Query("specie_id") specieId: Int? = null): List<ColorDto>

    @GET("api/v1/catalogs/consultation-types")
    suspend fun consultationTypes(): List<ConsultationTypeDto>

    @GET("api/v1/catalogs/vaccine-types")
    suspend fun vaccineTypes(@Query("specie_id") specieId: Int? = null): List<VaccineTypeDto>

    @GET("api/v1/catalogs/exam-categories")
    suspend fun examCategories(): List<ExamCategoryDto>

    @GET("api/v1/catalogs/exam-names")
    suspend fun examNames(@Query("category_id") categoryId: Int? = null): List<ExamNameDto>

    @POST("api/v1/catalogs/exam-names")
    suspend fun createExamName(@Body body: ExamNameWriteDto): ExamNameDto

    @GET("api/v1/vaccines/boosters")
    suspend fun boosters(
        @Query("days") days: Int = 30,
        @Query("overdue") overdue: Boolean = true,
    ): List<BoosterDto>

    @POST("api/v1/sync/pull")
    suspend fun pullClinical(@Body body: SyncPullRequestDto): SyncPullResponseDto

    @POST("api/v1/sync/push")
    suspend fun pushClinical(
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body body: SyncPushRequestDto,
    ): SyncPushResponseDto

    @Multipart
    @POST("api/v1/exams/{id}/attachment")
    suspend fun uploadExamAttachment(
        @Path("id") id: Int,
        @Part file: MultipartBody.Part,
    ): AttachmentDto

    /** Descarga del adjunto remoto; se escribe por streaming en filesDir/attachments. */
    @Streaming
    @GET("api/v1/exams/{id}/attachment")
    suspend fun downloadExamAttachment(@Path("id") id: Int): ResponseBody

    @GET("api/v1/clients")
    suspend fun clients(
        @Query("q") query: String? = null,
        @Query("updated_since") updatedSince: String? = null,
        @Query("limit") limit: Int = 200,
        @Query("offset") offset: Int = 0,
    ): ClientPageDto

    @POST("api/v1/clients")
    suspend fun createClient(
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body body: ClientWriteDto,
    ): com.medvet.android.data.remote.dto.ClientDto

    @PATCH("api/v1/clients/{id}")
    suspend fun updateClient(
        @Path("id") id: Int,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body body: ClientWriteDto,
    ): com.medvet.android.data.remote.dto.ClientDto

    @DELETE("api/v1/clients/{id}")
    suspend fun deleteClient(@Path("id") id: Int)

    @GET("api/v1/clients/{id}/delete-check")
    suspend fun clientDeleteCheck(@Path("id") id: Int): ClientDeleteCheckDto

    @GET("api/v1/animals")
    suspend fun animals(
        @Query("q") query: String? = null,
        @Query("owner_id") ownerId: Int? = null,
        @Query("updated_since") updatedSince: String? = null,
        @Query("limit") limit: Int = 200,
        @Query("offset") offset: Int = 0,
    ): AnimalPageDto

    @POST("api/v1/animals")
    suspend fun createAnimal(
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body body: AnimalWriteDto,
    ): com.medvet.android.data.remote.dto.AnimalDto

    @PATCH("api/v1/animals/{id}")
    suspend fun updateAnimal(
        @Path("id") id: Int,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body body: AnimalWriteDto,
    ): com.medvet.android.data.remote.dto.AnimalDto

    @DELETE("api/v1/animals/{id}")
    suspend fun deleteAnimal(@Path("id") id: Int)

    @GET("api/v1/animals/{id}/delete-check")
    suspend fun animalDeleteCheck(@Path("id") id: Int): AnimalDeleteCheckDto

    @GET("api/v1/appointments")
    suspend fun appointments(
        @Query("date") date: String? = null,
        @Query("view") view: String = "day",
        @Query("status") status: String? = null,
        @Query("professional_id") professionalId: Int? = null,
        @Query("updated_since") updatedSince: String? = null,
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0,
    ): AppointmentPageDto

    @GET("api/v1/appointments/pulse")
    suspend fun pulse(@Query("date") date: String? = null): PulseDto

    @GET("api/v1/dashboard/summary")
    suspend fun dashboardSummary(@Query("date") date: String? = null): DashboardSummaryDto

    @POST("api/v1/appointments")
    suspend fun createAppointment(
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body body: AppointmentCreateDto,
    ): AppointmentDto

    @PATCH("api/v1/appointments/{id}")
    suspend fun updateAppointment(
        @Path("id") id: Int,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body body: AppointmentUpdateDto,
    ): AppointmentDto

    @POST("api/v1/appointments/{id}/transition")
    suspend fun transitionAppointment(
        @Path("id") id: Int,
        @Body body: AppointmentTransitionDto,
    ): AppointmentDto

    /**
     * Atiende la cita creando su consulta en una sola transaccion del servidor.
     * why: evita el 409 APPOINTMENT_REQUIRES_CONSULTATION de transicionar antes de que exista — #48
     */
    @POST("api/v1/appointments/{id}/attend")
    suspend fun attendAppointment(
        @Path("id") id: Int,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body body: ConsultationWriteDto,
    ): AppointmentAttendDto

    @DELETE("api/v1/appointments/{id}")
    suspend fun deleteAppointment(@Path("id") id: Int): Response<AppointmentDeleteResultDto>

    @GET("api/v1/search")
    suspend fun search(@Query("q") query: String): SearchResultDto

    @GET("api/v1/reminders/whatsapp")
    suspend fun whatsappReminders(
        @Query("booster_days") boosterDays: Int,
        @Query("unpaid_days") unpaidDays: Int,
    ): WhatsAppRemindersDto

    // --- Cobros y facturacion (contrato 2.13, online-only) — #14 ---

    @GET("api/v1/payments/unpaid")
    suspend fun unpaidServices(
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to") dateTo: String? = null,
        @Query("client_id") clientId: Int? = null,
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0,
    ): List<UnpaidServiceDto>

    @POST("api/v1/payments")
    suspend fun createPayment(
        @Header("Idempotency-Key") idempotencyKey: String?,
        @Body body: PaymentCreateDto,
    ): PaymentRegisterDto

    @GET("api/v1/payments/{id}")
    suspend fun payment(@Path("id") id: Int): PaymentRegisterDto

    @PATCH("api/v1/payments/{id}")
    suspend fun updatePayment(
        @Path("id") id: Int,
        @Header("Idempotency-Key") idempotencyKey: String?,
        @Body body: PaymentUpdateDto,
    ): PaymentRegisterDto

    @GET("api/v1/payment-methods")
    suspend fun paymentMethods(): List<PaymentMethodDto>

    @POST("api/v1/payment-methods")
    suspend fun createPaymentMethod(@Body body: PaymentMethodWriteDto): PaymentMethodDto

    @GET("api/v1/invoicing/series")
    suspend fun invoiceSeries(): List<InvoiceSerieDto>

    @GET("api/v1/invoicing/series/{id}")
    suspend fun invoiceSerie(@Path("id") id: Int): InvoiceSerieDto

    @POST("api/v1/invoicing/series")
    suspend fun createInvoiceSerie(@Body body: InvoiceSerieWriteDto): InvoiceSerieDto

    @PATCH("api/v1/invoicing/series/{id}")
    suspend fun updateInvoiceSerie(
        @Path("id") id: Int,
        @Body body: InvoiceSeriePatchDto,
    ): InvoiceSerieDto

    @DELETE("api/v1/invoicing/series/{id}")
    suspend fun deleteInvoiceSerie(@Path("id") id: Int)

    // --- Finanzas anuales (contrato 2.15, solo lectura, online-only) — #145 ---

    @GET("api/v1/finance/summary")
    suspend fun financeSummary(
        @Query("year") year: Int? = null,
        @Query("month") month: Int? = null,
    ): FinanceSummaryDto

    @GET("api/v1/finance/activity/{year}")
    suspend fun financeActivity(@Path("year") year: Int): FinanceActivityDto
}
