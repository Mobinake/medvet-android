package com.medvet.android.core.network

import com.medvet.android.data.remote.dto.ErrorDto
import java.io.IOException
import retrofit2.HttpException

sealed class ApiFailure(message: String? = null, cause: Throwable? = null) : Exception(message, cause) {
    class InvalidCredentials : ApiFailure("Credenciales inválidas")

    class LockedOut(val retryAfterSeconds: Int?) : ApiFailure("Cuenta bloqueada por intentos fallidos")

    class Unauthorized : ApiFailure("Sesión vencida")

    class Forbidden(val detail: String? = null) : ApiFailure(detail ?: "Permiso insuficiente")

    class Conflict(val detail: String? = null) : ApiFailure(detail ?: "Conflicto de datos")

    class NotFound(val detail: String? = null) : ApiFailure(detail ?: "Recurso inexistente")

    class Validation(val detail: String? = null) : ApiFailure(detail ?: "Datos inválidos")

    class Server(val statusCode: Int, val detail: String? = null) : ApiFailure(detail ?: "Error $statusCode")

    class Network(cause: Throwable) : ApiFailure("Sin conexión con el servidor", cause)
}

fun Throwable.toApiFailure(): ApiFailure {
    if (this is ApiFailure) return this
    return when (this) {
        is HttpException -> fromHttp(this)
        is IOException -> ApiFailure.Network(this)
        else -> ApiFailure.Server(0, message)
    }
}

private fun fromHttp(error: HttpException): ApiFailure {
    val detail = runCatching {
        error.response()?.errorBody()?.string()
            ?.let { body -> kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString<ErrorDto>(body).detail }
    }.getOrNull()
    return when (error.code()) {
        401 -> ApiFailure.Unauthorized()
        403 -> ApiFailure.Forbidden(detail)
        404 -> ApiFailure.NotFound(detail)
        409 -> ApiFailure.Conflict(detail)
        422 -> ApiFailure.Validation(detail)
        429 -> ApiFailure.LockedOut(error.response()?.headers()?.get("Retry-After")?.toIntOrNull())
        else -> ApiFailure.Server(error.code(), detail)
    }
}
