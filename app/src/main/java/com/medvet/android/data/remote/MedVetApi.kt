package com.medvet.android.data.remote

import com.medvet.android.data.remote.dto.AdminPasswordDto
import com.medvet.android.data.remote.dto.ChangePasswordRequestDto
import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.data.remote.dto.ClinicConfigUpdateDto
import com.medvet.android.data.remote.dto.LoginRequestDto
import com.medvet.android.data.remote.dto.MeDto
import com.medvet.android.data.remote.dto.RefreshRequestDto
import com.medvet.android.data.remote.dto.TokenResponseDto
import com.medvet.android.data.remote.dto.UserCreateDto
import com.medvet.android.data.remote.dto.UserDto
import com.medvet.android.data.remote.dto.UserPageDto
import com.medvet.android.data.remote.dto.UserUpdateDto
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface MedVetApi {
    @POST("api/v1/auth/login")
    suspend fun login(@Body body: LoginRequestDto): TokenResponseDto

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
}
