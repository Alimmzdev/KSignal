package dev.alimmz.signalr.klient

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.http.*
import kotlin.test.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

class HardeningTest {
    private val initial = Destination(
        Url("https://example.org/hub?id=secret"), "secret",
        SocketOptions(webSocketHeaders = mapOf("Authorization" to "secret")),
    )

    @Test fun diagnosticsNeverRenderExtensionErrors() = runTest {
        val log = mutableListOf<String>()
        val failure = object : ConnectionException() { override val message = "secret" }
        val hub = HubConnection(
            { throw failure }, dispatcher = StandardTestDispatcher(testScheduler),
            diagnostics = DiagnosticLogger { _, message -> log.add(message) },
        )
        assertFailsWith<ConnectionException> { hub.start() }
        assertTrue(log.any { "Connect" in it })
        val info = DisconnectInfo(DisconnectCause.ConnectionLost, "secret", "secret", failure)
        val transport = TransportFailure(HubTransport.Custom, failure)
        assertFalse("secret" in "$log $info $transport $initial ${initial.options}")
        assertSame(failure, info.failure)
    }

    @Test fun serverCredentialOwnershipSurvivesMatchingValues() = runTest {
        val redirect = initial.redirect("https://example.org/new", "secret")
        assertFalse(redirect.useTokenFactory)
        assertFalse(redirect.redirect("https://example.org/again", null).useTokenFactory)
        assertTrue(initial.redirect("https://example.org/new", null).useTokenFactory)
        val (target, _) = negotiate(initial) {
            Json.parseToJsonElement("""{"accessToken":"secret","connectionId":"1",
                "availableTransports":[{"transport":"WebSockets","transferFormats":["Text"]}]}""").jsonObject
        }
        assertFalse(target.useTokenFactory)
    }

    @Test fun emptyRefreshCannotRestoreStaleCredentials() {
        val request = HttpRequestBuilder()
        request.configureSocket(Url("wss://example.org/hub?Access_Token=secret&id=1"),
            initial.options, null, replaceCredentials = true)
        assertNull(request.headers[HttpHeaders.Authorization])
        assertEquals("1", request.url.parameters["id"])
        assertFalse("secret" in request.url.buildString())
    }

    @Test fun invalidHubAddressesAreRejectedWithoutEchoingInput() {
        for (url in listOf("/secret", "https:///secret", "https://secret@host/hub",
            "https://host:secret/hub", "https://host/hub#secret")) {
            val error = assertFailsWith<IllegalArgumentException> { hubUrl(url) }
            assertFalse("secret" in error.toString())
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun malformedJsonDoesNotTriggerSessionReplay() = runTest {
        val first = Fake()
        var resumes = 0
        val session = StatefulSession(first, false, 1000) { resumes++; Fake() }
        val hub = HubConnection({ session }, dispatcher = StandardTestDispatcher(testScheduler))
        hub.start()
        first.receive("{")
        advanceUntilIdle()
        assertEquals(0, resumes)
        assertTrue(first.closed)
        assertEquals(HubState.Disconnected, hub.state.value)
    }
}
