package dev.alimmz.signalr.klient

import kotlinx.serialization.json.*

private val messageFields = setOf("type", "target", "invocationId", "streamIds", "arguments", "item", "result")
private val sensitiveKeys = setOf(
    "authorization", "proxyauthorization", "cookie", "setcookie", "headers", "apikey",
    "password", "secret", "clientsecret", "credential", "credentials",
)

private fun JsonElement.forLog(depth: Int = 0): JsonElement {
    if (depth >= 32) return JsonPrimitive("[depth limit]")
    return when (this) {
        is JsonPrimitive -> this
        is JsonArray -> JsonArray(map { it.forLog(depth + 1) })
        is JsonObject -> JsonObject(mapValues { (key, value) ->
            val name = key.filter { it.isLetterOrDigit() }.lowercase()
            if (name in sensitiveKeys || name.endsWith("token")) JsonPrimitive("[redacted]")
            else value.forLog(depth + 1)
        })
    }
}

/** Only logical hub messages reach this point. Never render transport data or server errors. */
internal fun DiagnosticLogger.recordContent(direction: String, message: JsonObject) {
    if (message["type"]?.jsonPrimitive?.intOrNull !in 1..5) return
    runCatching {
        val fields = message.filterKeys { it in messageFields }
        val safe = buildJsonObject {
            fields.forEach { (key, value) -> put(key, value.forLog()) }
            if ("error" in message) put("error", "[redacted]")
        }
        log(LogLevel.Debug, "$direction hub message $safe")
    }
}
