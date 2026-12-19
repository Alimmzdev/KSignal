package dev.alimmz.signalr.klient

import kotlinx.serialization.json.*

/** Encode a serializable model for use alongside primitive arguments. */
public inline fun <reified T> hubArg(value: T): JsonElement = Json.encodeToJsonElement(value)

@PublishedApi
internal fun arguments(first: Any?, rest: Array<out Any?>, binary: Boolean): List<JsonElement> = buildList {
    add(toArgument(first, binary))
    rest.forEach { add(toArgument(it, binary)) }
}

private fun toArgument(value: Any?, binary: Boolean): JsonElement =
    (if (binary) specialValue(value) else null) ?: when (value) {
        null -> JsonNull
        is JsonElement -> value
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is List<*> -> JsonArray(value.map { toArgument(it, binary) })
        is Map<*, *> -> buildJsonObject {
            for ((key, item) in value) {
                require(key is String) { "Hub argument keys must be strings" }
                put(key, toArgument(item, binary))
            }
        }
        else -> throw IllegalArgumentException("Use hubArg(model) for serializable objects")
    }
