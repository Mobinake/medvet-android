package com.medvet.android.testing

import androidx.lifecycle.SavedStateHandle
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.serializer

private val routeJson = Json { encodeDefaults = true }

/**
 * Arma el [SavedStateHandle] que Compose Navigation entrega al destino de [route]: una entrada por
 * argumento serializado, con el nombre de la propiedad como clave y el valor tipado.
 *
 * why: los ViewModel deserializan con `toRoute()`, que busca los nombres declarados en la ruta; un
 * handle escrito a mano con otras claves puede acompañar el error en vez de detectarlo — #72
 */
inline fun <reified T : Any> savedStateHandleFor(route: T): SavedStateHandle =
    savedStateHandleFrom(serializer<T>(), route)

fun <T : Any> savedStateHandleFrom(serializer: KSerializer<T>, route: T): SavedStateHandle =
    SavedStateHandle(
        routeJson.encodeToJsonElement(serializer, route).jsonObject
            .mapNotNull { (name, value) -> value.toArgument(name)?.let { argument -> name to argument } }
            .toMap(),
    )

/** Traduce el valor serializado de un argumento al tipo Kotlin que guarda Navigation en el handle. */
private fun JsonElement.toArgument(name: String): Any? = when (this) {
    is JsonNull -> null
    is JsonPrimitive -> when {
        isString -> content
        booleanOrNull != null -> boolean
        intOrNull != null -> int
        longOrNull != null -> long
        doubleOrNull != null -> double
        else -> throw IllegalArgumentException("Argumento $name sin tipo soportado: $this")
    }

    else -> throw IllegalArgumentException("El argumento $name de una ruta debe ser escalar: $this")
}
