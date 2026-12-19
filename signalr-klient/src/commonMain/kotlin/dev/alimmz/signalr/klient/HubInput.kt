package dev.alimmz.signalr.klient

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement

/** One typed input parameter. The connection selects the serializer when the call starts. */
public class HubInput @PublishedApi internal constructor(
    internal val encode: (HubConnection) -> Flow<JsonElement>,
)

public inline fun <reified T> hubInput(items: Flow<T>): HubInput =
    HubInput { hub -> items.map { hub.encodeValue<T>(it) } }
