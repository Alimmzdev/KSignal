package dev.alimmz.ksignal

import kotlinx.serialization.json.*

/** Encode a serializable model for use alongside primitive arguments. */
inline fun <reified T> hubArg(value: T): JsonElement = Json.encodeToJsonElement(value)

@PublishedApi
internal fun arguments(first: Any?, rest: Array<out Any?>): List<JsonElement> = buildList {
    add(toArgument(first))
    rest.forEach { add(toArgument(it)) }
}

private fun toArgument(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is String -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is List<*> -> JsonArray(value.map(::toArgument))
    is Map<*, *> -> buildJsonObject {
        for ((key, item) in value) {
            require(key is String) { "Hub argument keys must be strings" }
            put(key, toArgument(item))
        }
    }
    else -> throw IllegalArgumentException("Use hubArg(model) for serializable objects")
}
