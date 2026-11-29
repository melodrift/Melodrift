@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.aether.ui.dj

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.data.DjAiSettings
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.GlassSegments
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.ui.common.LocalContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun DjAiPanel() {
    val container = LocalContainer.current
    val dj = container.playback.dj
    val context = LocalContext.current.applicationContext
    val store = remember { DjAiSettings(context) }
    val saved = remember { runCatching { JSONObject(store.read() ?: "{}") }.getOrDefault(JSONObject()) }
    var claude by remember { mutableStateOf(saved.optBoolean("claude", false)) }
    var endpoint by remember { mutableStateOf(saved.optString("endpoint", "https://api.openai.com/v1")) }
    var model by remember { mutableStateOf(saved.optString("model", "")) }
    var key by remember { mutableStateOf(saved.optString("key", "")) }
    var prompt by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Tell the DJ what to do, or start autopilot with your mixing instructions.") }
    var job by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var checkingApi by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val client = remember { DjAiClient() }
    val automix by container.settings.automix.collectAsStateWithLifecycle()
    val liked by container.library.liked.collectAsStateWithLifecycle(emptyList())
    val local by container.local.songs.collectAsStateWithLifecycle()
    val latestLiked by rememberUpdatedState(liked)
    val latestLocal by rememberUpdatedState(local)

    val latestBusy by rememberUpdatedState(busy && !checkingApi)
    DisposableEffect(dj) {
        onDispose {
            if (latestBusy) {
                dj.cancelAutoBlend()
                dj.setCueAction(app.aether.player.dj.DeckId.A, false)
                dj.setCueAction(app.aether.player.dj.DeckId.B, false)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        busy = false
        if (!checkingApi) {
            dj.cancelAutoBlend()
            dj.setCueAction(app.aether.player.dj.DeckId.A, false)
            dj.setCueAction(app.aether.player.dj.DeckId.B, false)
        }
        status = if (checkingApi) "API check cancelled." else "AI stopped. Manual controls are yours."
        checkingApi = false
    }
    LaunchedEffect(dj) {
        dj.state.map { it.resetGeneration }.distinctUntilChanged().drop(1).collect {
            stop()
            status = "DJ reset. AI stopped; decks paused and controls restored."
        }
    }

    fun start(autopilot: Boolean, testOnly: Boolean = false) {
        if (busy) return
        if (model.isBlank() || key.isBlank() || (!testOnly && prompt.isBlank())) {
            status = if (testOnly) "Enter a base URL, model and API key first." else "Enter a model, API key and DJ instructions first."
            return
        }
        val config = DjAiConfig(claude, endpoint, model, key)
        val instruction = prompt
        checkingApi = testOnly
        busy = true
        job = scope.launch(start = CoroutineStart.LAZY) {
            val runningJob = currentCoroutineContext()[Job]
            var dispatched = 0
            try {
                store.save(JSONObject().put("claude", claude).put("endpoint", endpoint)
                    .put("model", model).put("key", key).toString())
                if (testOnly) {
                    status = "Checking API key, model and JSON response…"
                    val began = System.nanoTime()
                    client.checkApi(config)
                    ensureActive()
                    val elapsedMs = (System.nanoTime() - began) / 1_000_000
                    status = "API ready · ${config.model} · ${elapsedMs} ms. Settings saved. No DJ commands sent."
                    return@launch
                }
                do {
                    ensureActive()
                    dispatched = 0
                    val before = dj.state.value
                    if (autopilot && before.autoBlendActive) { delay(1000); continue }
                    check(before.active) { "Open the DJ Desk first." }
                    val tracks = (container.playback.state.value.queue + latestLiked + latestLocal.orEmpty().map { it.track })
                        .distinctBy { it.id }.take(100)
                    val catalog = JSONArray()
                    tracks.forEachIndexed { i, t -> catalog.put(JSONObject().put("index", i).put("title", t.title).put("artist", t.artistLine)) }
                    status = if (autopilot) "Autopilot is listening to deck state…" else "Planning your DJ commands…"
                    val result = client.ask(config, JSONObject().put("request", instruction).put("autopilot", autopilot)
                        .put("A", deckContext(before.deckA)).put("B", deckContext(before.deckB))
                        .put("crossfader", before.crossfader).put("master", before.masterDeck.name)
                        .put("blendActive", before.autoBlendActive).put("tracks", catalog))
                    ensureActive()
                    val now = dj.state.value
                    check(now.active && now.resetGeneration == before.resetGeneration && now.deckA.track?.id == before.deckA.track?.id && now.deckB.track?.id == before.deckB.track?.id &&
                        now.crossfader == before.crossfader && now.deckA.isPlaying == before.deckA.isPlaying && now.deckB.isPlaying == before.deckB.isPlaying &&
                        now.masterDeck == before.masterDeck && now.autoBlendActive == before.autoBlendActive &&
                        deckControlSnapshot(now.deckA) == deckControlSnapshot(before.deckA) &&
                        deckControlSnapshot(now.deckB) == deckControlSnapshot(before.deckB) &&
                        !deckSeekChanged(before.deckA, now.deckA) && !deckSeekChanged(before.deckB, now.deckB)) {
                        "Decks changed while AI was thinking. Send the request again."
                    }
                    val actions = result.getJSONArray("actions")
                    val commands = prepareDjActions(actions, dj, tracks, container.settings::setAutomix)
                    dispatched = 0
                    commands.forEach { command -> ensureActive(); command(); dispatched++ }
                    status = "${result.optString("message", "Commands dispatched.")}\n$dispatched commands sent."
                    if (autopilot) delay(15000)
                } while (autopilot)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = "${error.message?.replace(config.key, "[hidden]")?.take(240) ?: "AI request failed."}" +
                    if (testOnly) "\nAPI check failed. No DJ commands sent." else "\n$dispatched commands sent before stopping."
            } finally {
                if (job === runningJob) { busy = false; checkingApi = false; job = null }
            }
        }
        job?.start()
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Txt("AI DJ", Type.Label)
        Txt("Sends your instructions, deck state and up to 100 queue/library track names to your chosen provider. Keys are encrypted on this device. Autopilot checks every 15 seconds after each reply and stops when you leave this tab.", Type.Meta, color = Ink.Grey)
        GlassPill(if (automix) "Queue Automix: On" else "Queue Automix: Off", small = true, lit = automix,
            onClick = { container.settings.setAutomix(!automix) })
        Txt("Queue Automix resumes when you close the DJ Desk. AI autopilot runs the open booth.", Type.Meta, color = Ink.Grey)
        GlassSegments(listOf("OpenAI / Third-party", "Claude"), if (claude) 1 else 0, onSelect = {
            if (!busy) {
                claude = it == 1
                endpoint = if (claude) "https://api.anthropic.com/v1" else "https://api.openai.com/v1"
                model = ""
                key = ""
            }
        })
        Txt("Third-party providers: enter their base URL, API key and model ID. Select the API format they support. Full endpoints also work.", Type.Meta, color = Ink.Grey)
        AiField("HTTPS base URL", endpoint, { endpoint = it }, enabled = !busy)
        runCatching { djApiUrl(DjAiConfig(claude, endpoint, model, key)).toString() }.getOrNull()?.let {
            Txt("Request URL: $it", Type.Meta, color = Ink.Grey)
        }
        AiField("Model ID", model, { model = it }, enabled = !busy)
        AiField("Provider API key", key, { key = it }, secret = true, enabled = !busy)
        AiField("DJ instructions", prompt, { prompt = it }, enabled = !busy)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (busy) GlassPill(if (checkingApi) "Cancel check" else "Stop AI", small = true, onClick = ::stop)
            else {
                GlassPill("Check API", small = true, onClick = { start(false, testOnly = true) })
                GlassPill("Send", small = true, onClick = { start(false) })
                GlassPill("Autopilot", small = true, onClick = { start(true) })
                GlassPill("Forget key", small = true, onClick = { store.clear(); key = ""; status = "Saved AI configuration cleared." })
            }
        }
        Txt("Check API makes one small model request; your provider may charge for it. Reset DJ pauses both decks, clears cues and restores the mixer while keeping tracks loaded.", Type.Meta, color = Ink.Grey)
        Txt(status, Type.Meta)
    }
}

@Composable
private fun AiField(label: String, value: String, onChange: (String) -> Unit, secret: Boolean = false, enabled: Boolean = true) {
    Column {
        Txt(label, Type.Meta, color = Ink.Grey)
        BasicTextField(value, onChange, Modifier.fillMaxWidth().background(Ink.Black).padding(8.dp),
            enabled = enabled, textStyle = Type.Label.copy(color = Ink.White), cursorBrush = SolidColor(Ink.White),
            singleLine = label != "DJ instructions",
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
    }
}
