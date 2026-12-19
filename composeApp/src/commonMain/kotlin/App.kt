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
    var address by remember { mutableStateOf("http://127.0.0.1:39518/chat") }
    var active by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    val messages = remember { mutableStateListOf<Pair<String, String>>() }
    var reply by remember { mutableStateOf("") }
    var state by remember { mutableStateOf(HubState.Disconnected) }
    var connection by remember { mutableStateOf<HubConnection?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        val client = createClient()
        try {
            val hub = HubConnectionBuilder.create(address.trim()).withHttpClient(client)
                .withAutomaticReconnect(RetryPolicy.flutterDefault())
                .withInvocationTimeout(8_000).build()
            connection = hub
            reply = ""
            messages.clear()
            coroutineScope {
                val watcher = launch { hub.state.collect { state = it } }
                val chat = launch(start = CoroutineStart.UNDISPATCHED) {
                    hub.onPair<String, String>("ReceiveMessage").collect {
                        if (messages.size == 100) messages.removeAt(0)
                        messages.add(it)
                    }
                }
                hub.start()
                hub.state.first { it == HubState.Disconnected }
                watcher.cancel()
                chat.cancel()
                reply = "Connection closed."
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            reply = "Could not connect. Check the hub URL and server."
        } finally {
            withContext(NonCancellable) {
                connection?.stop()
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
                    Text("SignalR Klient · Chat", style = MaterialTheme.typography.headlineMedium)
                    Text(state.name, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(),
                        enabled = !active && connection == null, label = { Text("Hub URL") }, singleLine = true)
                    OutlinedTextField(name, { name = it.take(24) }, Modifier.fillMaxWidth(),
                        enabled = !active && connection == null, label = { Text("Display name") }, singleLine = true)
                    Button(onClick = { active = !active },
                        enabled = active || (address.isNotBlank() && name.isNotBlank() && connection == null)) {
                        Text(if (active) "Disconnect" else "Connect")
                    }
                    HorizontalDivider()
                    OutlinedTextField(draft, { draft = it.take(500) }, Modifier.fillMaxWidth(), enabled = !busy, label = { Text("Message") })
                    Button(enabled = state == HubState.Connected && !busy && draft.isNotBlank(), onClick = {
                        val hub = connection ?: return@Button
                        val message = draft
                        scope.launch {
                            busy = true
                            try {
                                hub.invoke<Unit>("SendMessage", name.trim(), message.trim())
                                if (connection === hub) {
                                    draft = ""
                                    reply = ""
                                }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                if (connection === hub) reply = "Delivery unconfirmed. Check the chat before retrying."
                            } finally { busy = false }
                        }
                    }) { Text(if (busy) "Sending…" else "Send") }
                    if (reply.isNotEmpty()) Text(reply)
                    Text("Chat · newest first", style = MaterialTheme.typography.titleMedium)
                    for ((sender, body) in messages.asReversed()) {
                        val mine = sender == name.trim()
                        Surface(
                            modifier = Modifier.align(if (mine) Alignment.End else Alignment.Start),
                            shape = MaterialTheme.shapes.medium,
                            color = if (mine) Color(0xffdfe6ff) else Color.White
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(sender, style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary)
                                Text(body)
                            }
                        }
                    }
                }
            }
        }
    }
}
