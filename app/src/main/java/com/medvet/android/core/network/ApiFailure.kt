package com.medvet.android.core.network

import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import retrofit2.HttpException

sealed class ApiFailure(message: String? = null, cause: Throwable? = null) : Exception(message, cause) {
    class InvalidCredentials : ApiFailure("Credenciales inválidas")

    class LockedOut(val retryAfterSeconds: Int?) : ApiFailure("Cuenta bloqueada por intentos fallidos")

    class Unauthorized : ApiFailure("Sesión vencida")

    class Forbidden(val detail: String? = null) : ApiFailure(detail ?: "Permiso insuficiente")

    class SignupClosed(val detail: String? = null) : ApiFailure(detail ?: "El registro público está cerrado")

    class Conflict(
        val detail: String? = null,
        val code: String? = null,
    ) : ApiFailure(detail ?: "Conflicto de datos")

    class NotFound(val detail: String? = null) : ApiFailure(detail ?: "Recurso inexistente")

    class Validation(
        val detail: String? = null,
        val code: String? = null,
    ) : ApiFailure(detail ?: "Datos inválidos")

    class BadRequest(val detail: String? = null) : ApiFailure(detail ?: "Solicitud inválida")

    class Server(
        val statusCode: Int,
        val detail: String? = null,
        val code: String? = null,
    ) : ApiFailure(detail ?: "Error $statusCode")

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
    // why: el body solo se puede leer una vez; detail y code salen del mismo string — #14
    val body = error.response()?.errorBody()?.string()
    val detail = body?.let(::parseDetail)
    val code = body?.let(::parseCode)
    return when (error.code()) {
        400 -> ApiFailure.BadRequest(detail)
        401 -> ApiFailure.Unauthorized()
        403 -> if (code == "SIGNUP_CLOSED") ApiFailure.SignupClosed(detail) else ApiFailure.Forbidden(detail)
        404 -> ApiFailure.NotFound(detail)
        409 -> ApiFailure.Conflict(detail, code)
        422 -> ApiFailure.Validation(detail, code)
        429 -> ApiFailure.LockedOut(error.response()?.headers()?.get("Retry-After")?.toIntOrNull())
        else -> ApiFailure.Server(error.code(), detail, code)
    }
}

/** Codigo de dominio que el servidor agrega junto a `detail` (`PAYMENT_INVALID`, etc.). */
fun parseCode(body: String): String? {
    val root = runCatching { detailJson.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
    return (root["code"] as? JsonPrimitive)?.contentOrNull
}

private val detailJson = Json { ignoreUnknownKeys = true; isLenient = true }

fun parseDetail(body: String): String? {
    val root = runCatching { detailJson.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
    return when (val detail = root["detail"]) {
        is JsonPrimitive -> detail.contentOrNull
        is JsonArray -> detail.mapNotNull(::itemMessage).joinToString("; ").ifBlank { null }
        else -> null
    }
}

private fun itemMessage(item: kotlinx.serialization.json.JsonElement): String? {
    val obj = item as? JsonObject ?: return (item as? JsonPrimitive)?.contentOrNull
    val message = obj["msg"]?.jsonPrimitive?.contentOrNull ?: return null
    val field = obj["loc"]?.jsonArray
        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
        ?.filterNot { it == "body" }
        ?.joinToString(".")
    return if (field.isNullOrBlank()) message else "$field: $message"
}
