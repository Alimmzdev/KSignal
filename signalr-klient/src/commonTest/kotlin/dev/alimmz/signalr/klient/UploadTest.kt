package dev.alimmz.signalr.klient

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalCoroutinesApi::class)
class UploadTest {
    private val socket = Fake()
    private suspend fun TestScope.connected(block: suspend (HubConnection) -> Unit) {
        val hub = HubConnection({ socket }, dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        try { block(hub) } finally { hub.stop() }
    }

    private fun frame(index: Int) = Json.parseToJsonElement(socket.sent[index].removeSuffix(RS.toString())).jsonObject

    @Test fun uploadSeparatesStreamAndCallCompletion() = runTest {
        connected { hub ->
            val result = async {
                hub.upload<Int?, Int>("Sum", flowOf(3, null), listOf(JsonPrimitive("group")))
            }
            runCurrent()
            assertEquals(Json.parseToJsonElement(
                """{"type":1,"target":"Sum","arguments":["group"],"invocationId":"1","streamIds":["2"]}"""
            ), frame(1))
            assertEquals(Json.parseToJsonElement("""{"type":2,"invocationId":"2","item":3}"""), frame(2))
            assertEquals(JsonNull, frame(3)["item"])
            assertEquals(Json.parseToJsonElement("""{"type":3,"invocationId":"2"}"""), frame(4))
            assertFalse(result.isCompleted)
            socket.receive("""{"type":3,"invocationId":"1","result":3}""")
            assertEquals(3, result.await())
        }
    }

    @Test fun emptyUploadCanReturnUnit() = runTest {
        connected { hub ->
            val call = async { hub.upload<String, Unit>("Store", emptyFlow()) }
            runCurrent()
            assertEquals(JsonPrimitive(3), frame(2)["type"])
            socket.receive("""{"type":3,"invocationId":"1"}""")
            call.await()
        }
    }

    @Test fun producerFailureStaysLocal() = runTest {
        connected { hub ->
            val error = assertFailsWith<IllegalStateException> {
                hub.upload<Int, Unit>("Store", flow { emit(1); error("private detail") })
            }
            assertEquals("private detail", error.message)
            assertTrue(socket.sent.none { "private detail" in it })
            assertNotNull(frame(3)["error"])
            assertEquals(HubState.Connected, hub.state.value)
        }
    }

    @Test fun cancellationEndsOnlyTheInputStream() = runTest {
        connected { hub ->
            val job = launch { hub.upload<Int, Unit>("Store", flow { awaitCancellation() }) }
            runCurrent()
            job.cancelAndJoin()
            assertEquals(JsonPrimitive("2"), frame(2)["invocationId"])
            assertNotNull(frame(2)["error"])
            val next = async { hub.invoke<Int>("Count") }
            runCurrent()
            socket.receive("""{"type":3,"invocationId":"1","error":"late"}""")
            socket.receive("""{"type":3,"invocationId":"3","result":9}""")
            assertEquals(9, next.await())
        }
    }

    @Test fun earlyHubErrorStopsProducer() = runTest {
        connected { hub ->
            var stopped = false
            val call = async {
                assertFailsWith<CompletionException> {
                    hub.upload<Int, Unit>("Store", flow {
                        try { awaitCancellation() } finally { stopped = true }
                    })
                }
            }
            runCurrent()
            socket.receive("""{"type":3,"invocationId":"1","error":"rejected"}""")
            assertEquals("rejected", call.await().serverError)
            assertTrue(stopped)
            assertEquals(2, socket.sent.size)
        }
    }

    @Test fun disconnectStopsSuspendedProducer() = runTest {
        connected { hub ->
            var stopped = false
            val call = async {
                assertFailsWith<ConnectionException> {
                    hub.upload<Int, Unit>("Store", flow {
                        try { awaitCancellation() } finally { stopped = true }
                    })
                }
            }
            runCurrent()
            socket.receive("""{"type":7}""")
            call.await()
            assertTrue(stopped)
        }
    }
}
