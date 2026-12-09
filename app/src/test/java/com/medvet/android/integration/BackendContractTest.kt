package com.medvet.android.integration

import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.LoginRequestDto
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Contrato real contra el backend de `server/`.
 * Se ejecuta solo si MEDVET_API_URL, MEDVET_API_USER y MEDVET_API_PASSWORD están definidos.
 */
class BackendContractTest {
    private val baseUrl: String = System.getenv("MEDVET_API_URL").orEmpty()
    private val username: String = System.getenv("MEDVET_API_USER").orEmpty()
    private val password: String = System.getenv("MEDVET_API_PASSWORD").orEmpty()

    @Before
    fun requireBackend() {
        assumeTrue(
            "Definí MEDVET_API_URL, MEDVET_API_USER y MEDVET_API_PASSWORD para correr el contrato",
            baseUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank(),
        )
    }

    private fun api(token: String? = null): MedVetApi {
        val client = OkHttpClient.Builder()
            .apply {
                if (token != null) {
                    addInterceptor { chain ->
                        chain.proceed(
                            chain.request().newBuilder()
                                .header("Authorization", "Bearer $token")
                                .build(),
                        )
                    }
                }
            }
            .build()
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(MedVetApi::class.java)
    }

    @Test
    fun `login real, me con permisos, usuarios y config clinica`() = runBlocking {
        val anonymous = api()

        val tokens = anonymous.login(LoginRequestDto(username, password))
        assertTrue(tokens.accessToken.isNotBlank())
        assertTrue(tokens.refreshToken.isNotBlank())

        val authenticated = api(tokens.accessToken)
        val me = authenticated.me()
        assertEquals(username, me.username)
        assertTrue(me.permissions.contains("custom_user.view_user"))

        val page = authenticated.users()
        assertTrue(page.total >= 1)
        assertTrue(page.items.any { it.username == username })

        val config = authenticated.clinicConfig()
        assertEquals("₲", config.currencySymbol)
        assertEquals(10, config.pagination)

        val rotated = anonymous.refresh(
            com.medvet.android.data.remote.dto.RefreshRequestDto(tokens.refreshToken),
        )
        assertTrue(rotated.accessToken.isNotBlank())

        val reuso = runCatching {
            anonymous.refresh(com.medvet.android.data.remote.dto.RefreshRequestDto(tokens.refreshToken))
        }
        assertTrue(reuso.exceptionOrNull() is HttpException)

        val malaClave = runCatching {
            anonymous.login(LoginRequestDto(username, "clave-incorrecta-$password"))
        }
        assertEquals(401, (malaClave.exceptionOrNull() as HttpException).code())
    }
}
