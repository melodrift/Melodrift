package app.aether.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.AetherContainer
import app.aether.automix.AiApiCheckResult
import app.aether.automix.AiApiCheckState
import app.aether.automix.AiApiProvider
import app.aether.automix.AiDjAdvisorCodec
import app.aether.automix.OpenAiPreset
import app.aether.core.data.AiApiAccount
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.GlassSegments
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.player.AutomixState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal enum class AiApiDialogField {
    API_KEY,
    MODEL,
    ENDPOINT,
}

@Stable
internal class AiApiEditorState {
    var editingField by mutableStateOf<AiApiDialogField?>(null)

    fun runCheck(
        container: AetherContainer,
        scope: CoroutineScope,
        onNote: (String) -> Unit,
    ) {
        if (AutomixState.aiApiCheck.value.state == AiApiCheckState.CHECKING) return
        scope.launch {
            val result = container.aiDjApiClient.checkConnection()
            onNote(
                when (result.state) {
                    AiApiCheckState.WORKING -> "${result.providerLabel} working · ${result.latencyMs ?: 0} ms"
                    AiApiCheckState.FAILED -> result.message.ifBlank { "AI API check failed" }
                    else -> result.message
                },
            )
        }
    }

    fun applyPreset(
        container: AetherContainer,
        preset: OpenAiPreset,
        onNote: (String) -> Unit,
    ) {
        container.settings.setAiApiProvider(AiApiProvider.OPENAI.key)
        if (preset == OpenAiPreset.CUSTOM) {
            editingField = AiApiDialogField.ENDPOINT
        } else {
            container.settings.setAiApiEndpoint(preset.baseUrl)
            container.settings.setAiApiModel(preset.defaultModel)
            onNote("${preset.label} preset · ${preset.defaultModel}")
        }
    }
}

@Composable
internal fun rememberAiApiEditorState(): AiApiEditorState = remember { AiApiEditorState() }

/**
 * Shared OpenAI-compatible & Gemini AI configuration panel with provider presets, Base URL &
 * model selectors, optional key entry, and live API connectivity verification.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiApiConfigSection(
    editor: AiApiEditorState,
    compact: Boolean = false,
    onNote: (String) -> Unit,
) {
    val container = LocalContainer.current
    val settings = container.settings
    val scope = rememberCoroutineScope()

    val aiApiKey by container.aiApiAccount.apiKey.collectAsStateWithLifecycle()
    val providerKey by settings.aiApiProvider.collectAsStateWithLifecycle()
    val modelOverride by settings.aiApiModel.collectAsStateWithLifecycle()
    val endpointOverride by settings.aiApiEndpoint.collectAsStateWithLifecycle()
    val checkResult by AutomixState.aiApiCheck.collectAsStateWithLifecycle()

    val selectedProvider = AiApiProvider.fromKey(providerKey)
    val effectiveProvider = AiDjAdvisorCodec.detectProvider(aiApiKey.orEmpty(), selectedProvider, endpointOverride)
    val activeModel = modelOverride.ifBlank { AiDjAdvisorCodec.defaultModel(effectiveProvider) }
    val normalizedEndpoint = AiDjAdvisorCodec.resolvedEndpoint(effectiveProvider, activeModel, endpointOverride)
    val activePreset = if (effectiveProvider == AiApiProvider.OPENAI) {
        AiDjAdvisorCodec.matchingPreset(endpointOverride) ?: if (selectedProvider == AiApiProvider.OPENAI) OpenAiPreset.OPENAI else null
    } else {
        null
    }

    val rowPad = if (compact) 10.dp else 16.dp

    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(vertical = rowPad)) {
            Txt("AI DJ model provider", Type.TitleSmall)
            Spacer(Modifier.height(4.dp))
            Txt(
                "Built-in BeatThis & UMX neural mixing always runs locally with zero wait. Pair with any OpenAI-compatible API or Gemini for cloud track curation.",
                Type.Meta,
                color = Ink.Grey,
            )
            Spacer(Modifier.height(12.dp))
            val entries = AiApiProvider.entries
            GlassSegments(
                options = entries.map { it.label },
                selected = entries.indexOf(selectedProvider).coerceAtLeast(0),
                onSelect = { settings.setAiApiProvider(entries[it].key) },
            )
        }

        if (selectedProvider != AiApiProvider.GEMINI) {
            HairlineRule()
            Column(Modifier.fillMaxWidth().padding(vertical = rowPad)) {
                Txt("OpenAI-compatible presets", Type.TitleSmall)
                Spacer(Modifier.height(4.dp))
                Txt(
                    "One tap sets Base URL & model. Accepts /v1 base URLs or full /chat/completions endpoints.",
                    Type.Meta,
                    color = Ink.Grey,
                )
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (preset in OpenAiPreset.entries) {
                        GlassPill(
                            text = preset.label,
                            small = true,
                            lit = activePreset == preset,
                            onClick = { editor.applyPreset(container, preset, onNote) },
                        )
                    }
                }
            }
        }

        HairlineRule()
        ConfigActionRow(
            title = if (selectedProvider == AiApiProvider.GEMINI) "Custom endpoint" else "OpenAI Base URL",
            detail = when {
                endpointOverride.isNotBlank() && effectiveProvider == AiApiProvider.OPENAI ->
                    "$endpointOverride -> $normalizedEndpoint"
                endpointOverride.isNotBlank() -> endpointOverride
                effectiveProvider == AiApiProvider.GEMINI -> "Default Gemini API endpoint"
                else -> "Default OpenAI ($normalizedEndpoint)"
            },
            actionText = "URL",
            lit = endpointOverride.isNotBlank(),
            verticalPad = rowPad,
            onClick = { editor.editingField = AiApiDialogField.ENDPOINT },
        )

        HairlineRule()
        ConfigActionRow(
            title = "Model name",
            detail = if (modelOverride.isNotBlank()) {
                modelOverride
            } else {
                "$activeModel (provider default)"
            },
            actionText = "Model",
            lit = modelOverride.isNotBlank(),
            verticalPad = rowPad,
            onClick = { editor.editingField = AiApiDialogField.MODEL },
        )

        HairlineRule()
        ConfigActionRow(
            title = "API key",
            detail = when {
                aiApiKey != null -> "Saved (${AiApiAccount.mask(aiApiKey)}) · Sealed in Android Keystore."
                effectiveProvider == AiApiProvider.OPENAI && endpointOverride.isNotBlank() ->
                    "Optional for local Ollama / LM Studio servers, or set a provider key."
                else -> "Paste an OpenAI, Groq, OpenRouter, or Gemini key (leave blank to clear)."
            },
            actionText = if (aiApiKey != null) "Edit" else "Set Key",
            lit = aiApiKey != null,
            verticalPad = rowPad,
            onClick = { editor.editingField = AiApiDialogField.API_KEY },
        )

        HairlineRule()
        Spacer(Modifier.height(12.dp))
        ApiHealthCard(
            result = checkResult,
            activeModel = activeModel,
            normalizedEndpoint = normalizedEndpoint,
            onTest = { editor.runCheck(container, scope, onNote) },
        )
        Spacer(Modifier.height(if (compact) 4.dp else 14.dp))
        if (!compact) HairlineRule()
    }
}

@Composable
private fun ConfigActionRow(
    title: String,
    detail: String,
    actionText: String,
    lit: Boolean,
    verticalPad: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = verticalPad),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title, Type.TitleSmall)
            Spacer(Modifier.height(4.dp))
            Txt(detail, Type.Meta, color = Ink.Grey)
        }
        Spacer(Modifier.width(12.dp))
        GlassPill(
            text = actionText,
            small = true,
            lit = lit,
            onClick = onClick,
        )
    }
}

@Composable
private fun ApiHealthCard(
    result: AiApiCheckResult,
    activeModel: String,
    normalizedEndpoint: String,
    onTest: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val checking = result.state == AiApiCheckState.CHECKING
    val working = result.state == AiApiCheckState.WORKING
    val failed = result.state == AiApiCheckState.FAILED
    val statusDotColor = when (result.state) {
        AiApiCheckState.WORKING -> Ink.White
        AiApiCheckState.FAILED -> Ink.Signal
        AiApiCheckState.CHECKING -> Ink.White.copy(alpha = 0.7f)
        AiApiCheckState.IDLE -> Ink.Dim
    }
    val statusHeading = when (result.state) {
        AiApiCheckState.WORKING -> "API Working"
        AiApiCheckState.FAILED -> "API Check Failed"
        AiApiCheckState.CHECKING -> "Checking Connection…"
        AiApiCheckState.IDLE -> "Check API Connection"
    }
    val borderColor = if (working) Ink.Edge else Ink.Hairline

    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Ink.Black)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(statusDotColor),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Txt(statusHeading, Type.Label, color = if (failed) Ink.Signal else Ink.White, upper = true)
                val targetLine = result.model.ifBlank { activeModel }
                Txt(targetLine, Type.Meta, color = Ink.Grey, maxLines = 1)
            }
            Spacer(Modifier.width(10.dp))
            GlassPill(
                text = when {
                    checking -> "Testing…"
                    working -> "Re-test"
                    else -> "Check API"
                },
                icon = when {
                    checking -> Glyph.Sync
                    working -> Glyph.Check
                    else -> Glyph.Discover
                },
                small = true,
                lit = working,
                onClick = if (checking) null else onTest,
            )
        }

        Spacer(Modifier.height(8.dp))
        val detailText = when (result.state) {
            AiApiCheckState.IDLE ->
                "Sends a live test completion to $normalizedEndpoint to verify your URL, model & key."
            AiApiCheckState.CHECKING ->
                "Waiting for reply from ${result.endpoint}…"
            AiApiCheckState.WORKING -> buildString {
                append(result.message)
                if (result.replyPreview.isNotBlank()) {
                    append(" · Reply: \"")
                    append(result.replyPreview)
                    append('"')
                }
            }
            AiApiCheckState.FAILED -> result.message
        }
        Txt(
            detailText,
            Type.Meta,
            color = if (failed) Color(0xFFFFB4B4) else Ink.Grey,
        )
    }
}

@Composable
internal fun AiApiConfigDialogs(
    editor: AiApiEditorState,
    onNote: (String) -> Unit,
) {
    val container = LocalContainer.current
    val settings = container.settings
    val field = editor.editingField ?: return

    val aiApiModel by settings.aiApiModel.collectAsStateWithLifecycle()
    val aiApiEndpoint by settings.aiApiEndpoint.collectAsStateWithLifecycle()

    when (field) {
        AiApiDialogField.API_KEY -> NameDialog(
            "OpenAI / Gemini API key (blank clears)",
            "",
            onDone = { typed ->
                editor.editingField = null
                val raw = typed.trim()
                if (raw.isEmpty()) {
                    container.aiApiAccount.clear()
                    onNote("AI API key cleared")
                } else if (container.aiApiAccount.save(raw)) {
                    onNote("API key saved in Keystore · tap Check API to verify")
                } else {
                    onNote("API key contains invalid line breaks")
                }
            },
            onDismiss = { editor.editingField = null },
        )

        AiApiDialogField.MODEL -> NameDialog(
            "Model name (e.g. gpt-4o-mini, llama-3.3-70b-versatile)",
            aiApiModel,
            onDone = { typed ->
                editor.editingField = null
                settings.setAiApiModel(typed)
                onNote(if (typed.isBlank()) "Using provider default model" else "Model set to ${typed.trim()}")
            },
            onDismiss = { editor.editingField = null },
        )

        AiApiDialogField.ENDPOINT -> NameDialog(
            "OpenAI Base URL or /chat/completions endpoint",
            aiApiEndpoint,
            onDone = { typed ->
                editor.editingField = null
                settings.setAiApiEndpoint(typed)
                if (typed.isBlank()) {
                    onNote("Using default API endpoint")
                } else {
                    val normalized = AiDjAdvisorCodec.normalizeOpenAiEndpoint(typed)
                    onNote("Endpoint -> $normalized")
                }
            },
            onDismiss = { editor.editingField = null },
        )
    }
}

@Composable
private fun HairlineRule() {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(Ink.Hairline))
}
