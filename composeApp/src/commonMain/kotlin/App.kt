package dev.alimmz.demo

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.alimmz.signalr.klient.*
import io.ktor.client.HttpClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@Composable
fun App(createClient: () -> HttpClient) {
    var address by remember { mutableStateOf("http://127.0.0.1:39518/hub") }
    var active by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("Hello from Kotlin") }
    var reply by remember { mutableStateOf("Connect and send a message to see the response.") }
    var state by remember { mutableStateOf(HubState.Disconnected) }
    var connection by remember { mutableStateOf<HubConnection?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        val client = createClient()
        val hub = HubConnectionBuilder.create(address.trim()).withHttpClient(client)
            .withAutomaticReconnect(RetryPolicy.flutterDefault())
            .withInvocationTimeout(8_000).build()
        connection = hub
        try {
            coroutineScope {
                val watcher = launch { hub.state.collect { state = it } }
                hub.start()
                hub.state.first { it == HubState.Disconnected }
                watcher.cancel()
                reply = "Connection closed."
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            reply = "Could not connect. Check the hub URL and server."
        } finally {
            withContext(NonCancellable) {
                hub.stop()
                client.close()
                connection = null
                active = false
                state = HubState.Disconnected
            }
        }
    }

    MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xff3450b6))) {
        Surface(Modifier.fillMaxSize(), color = Color(0xfff4f6fc)) {
            Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("SignalR Klient", style = MaterialTheme.typography.headlineMedium)
                    Text(state.name, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(),
                        enabled = !active && connection == null, label = { Text("Hub URL") }, singleLine = true)
                    Button(onClick = { active = !active }, enabled = active || (address.isNotBlank() && connection == null)) {
                        Text(if (active) "Disconnect" else "Connect")
                    }
                    HorizontalDivider()
                    OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(), label = { Text("Message") })
                    Button(enabled = state == HubState.Connected && !busy && draft.isNotBlank(), onClick = {
                        val hub = connection ?: return@Button
                        val message = draft
                        scope.launch {
                            busy = true
                            try {
                                val result = hub.invoke<String>("Echo", message)
                                if (connection === hub) reply = result
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                if (connection === hub) reply = "Echo failed. Check the hub method."
                            } finally { busy = false }
                        }
                    }) { Text(if (busy) "Sending…" else "Send echo") }
                    Text("Server reply", style = MaterialTheme.typography.titleMedium)
                    Text(reply)
                }
            }
        }
    }
}
