package dev.alimmz.signalr.klient

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalCoroutinesApi::class)
class MultiStreamTest {
    private val socket = Fake()
    private fun messages() = socket.sent.drop(1).map {
        Json.parseToJsonElement(it.dropLast(1)).jsonObject
    }

    private suspend fun TestScope.connected(block: suspend (HubConnection) -> Unit) {
        val hub = HubConnection({ socket }, dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        try { block(hub) } finally { hub.stop() }
    }

    @Test fun independentInputsKeepTheirOwnOrder() = runTest {
        connected { hub ->
            val gate = CompletableDeferred<Unit>()
            val result = async {
                hub.upload<Int>("Join", hubInput(flow { gate.await(); emit(1); emit(2) }),
                    hubInput(flowOf("x", "y")), args = listOf(hubArg("label")))
            }
            runCurrent()
            val sent = messages()
            assertEquals(Json.parseToJsonElement("""["2","3"]"""), sent.first()["streamIds"])
            assertEquals(Json.parseToJsonElement("""["label"]"""), sent.first()["arguments"])
            assertEquals(listOf("x", "y"), sent.mapNotNull { it["item"]?.jsonPrimitive?.content })
            assertEquals(uploadCompletion("3"), sent.last())
            gate.complete(Unit)
            runCurrent()
            assertEquals(listOf(uploadItem("2", JsonPrimitive(1)), uploadItem("2", JsonPrimitive(2)),
                uploadCompletion("2")), messages().takeLast(3))
            socket.receive("""{"type":3,"invocationId":"1","result":4}""")
            assertEquals(4, result.await())
        }
    }

    @Test fun earlyResultCancelsEveryProducer() = runTest {
        connected { hub ->
            var stopped = 0
            val source = hubInput(flow<Int> { try { awaitCancellation() } finally { stopped++ } })
            val result = async { hub.upload<Unit>("Finish", source, source) }
            runCurrent()
            socket.receive("""{"type":3,"invocationId":"1"}""")
            result.await()
            assertEquals(2, stopped)
            assertEquals(1, messages().size)
        }
    }

    @Test fun failureCancelsSiblingAndRedactsBothErrors() = runTest {
        connected { hub ->
            var stopped = false
            val slow = hubInput(flow<Int> { try { awaitCancellation() } finally { stopped = true } })
            val broken = hubInput(flow<String> { error("secret") })
            val failure = assertFailsWith<IllegalStateException> { hub.upload<Unit>("Join", slow, broken) }
            assertEquals("secret", failure.message)
            assertTrue(stopped)
            assertTrue(socket.sent.none { "secret" in it })
            assertEquals(listOf(uploadCompletion("2", true), uploadCompletion("3", true)), messages().drop(1))
        }
    }

    @Test fun duplexIsColdAndTakeStopsBothDirections() = runTest {
        connected { hub ->
            var stopped = 0
            val source = hubInput(flow<Int> { try { emit(1); awaitCancellation() } finally { stopped++ } })
            val output = hub.duplex<Int>("Pair", source, source)
            assertTrue(messages().isEmpty())
            val first = async { output.first() }
            runCurrent()
            assertEquals(JsonPrimitive(4), messages().first()["type"])
            socket.receive("""{"type":2,"invocationId":"1","item":7}""")
            assertEquals(7, first.await())
            assertEquals(2, stopped)
            assertEquals(cancelInvocation("1"), messages().last())
            val again = async { output.toList() }
            runCurrent()
            socket.receive("""{"type":3,"invocationId":"4"}""")
            assertTrue(again.await().isEmpty())
            assertEquals(4, stopped)
        }
    }

    @Test fun selfCancellationCannotLeaveAnInvocationWaiting() = runTest {
        connected { hub ->
            val source = hubInput(flow<Int> { currentCoroutineContext().cancel() })
            val job = async { hub.upload<Unit>("Store", source) }
            runCurrent()
            assertTrue(job.isCancelled)
            assertEquals(uploadCompletion("2", true), messages().last())
        }
    }
}
