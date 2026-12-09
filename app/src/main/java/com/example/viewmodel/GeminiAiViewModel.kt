package com.example.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ImageSize
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private const val TAG = "GeminiAiViewModel"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val DEEP_THINK_TIMEOUT_MS = 55_000L
private const val IMAGE_GEN_TIMEOUT_MS = 60_000L
private const val MAX_INLINE_BYTES = 18 * 1024 * 1024 // keep safely under 20MB inline limit

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable", "overloaded", "high demand", "resource exhausted",
    "resource_exhausted", "quota", "rate limit", "too many requests", "deadline exceeded"
)

data class ChatMessage(
    val id: String,
    val fromUser: Boolean,
    val text: String,
    val streaming: Boolean = false,
    val badge: String? = null
)

sealed interface MediaAnalysisState {
    data object Idle : MediaAnalysisState
    data object Loading : MediaAnalysisState
    data class Streaming(val text: String) : MediaAnalysisState
    data class Success(val text: String) : MediaAnalysisState
    data class Error(val message: String) : MediaAnalysisState
}

sealed interface ImageGenState {
    data object Idle : ImageGenState
    data object Loading : ImageGenState
    data class Success(val bitmap: Bitmap, val caption: String? = null) : ImageGenState
    data class Error(val message: String) : ImageGenState
}

enum class AspectRatioOption(val label: String, val sdkValue: AspectRatio) {
    SQUARE("1:1", AspectRatio.SQUARE_1x1),
    PORTRAIT_3_4("3:4", AspectRatio.PORTRAIT_3x4),
    LANDSCAPE_4_3("4:3", AspectRatio.LANDSCAPE_4x3),
    PORTRAIT_9_16("9:16", AspectRatio.PORTRAIT_9x16),
    LANDSCAPE_16_9("16:9", AspectRatio.LANDSCAPE_16x9)
}

enum class ImageSizeOption(val label: String, val sdkValue: ImageSize) {
    SIZE_1K("1K", ImageSize.SIZE_1K),
    SIZE_2K("2K", ImageSize.SIZE_2K),
    SIZE_4K("4K", ImageSize.SIZE_4K)
}

data class GeminiUiState(
    val messages: List<ChatMessage> = listOf(
        ChatMessage(
            id = "welcome",
            fromUser = false,
            text = "Hola, soy el ingeniero asistente de **Fibermaps** impulsado por Gemini. Puedo ayudarte a diagnosticar fallas LOS, calcular presupuestos ópticos GPON/XGS-PON, planificar splitters, revisar tu red activa o buscar normativas FTTH en tiempo real.",
            badge = "Gemini 4 Hydrogen"
        )
    ),
    val chatBusy: Boolean = false,
    val chatError: String? = null,
    val deepThinkingEnabled: Boolean = false,
    val searchGroundingEnabled: Boolean = false,
    val includeNetworkContext: Boolean = true,
    val mediaState: MediaAnalysisState = MediaAnalysisState.Idle,
    val audioState: MediaAnalysisState = MediaAnalysisState.Idle,
    val imageGenState: ImageGenState = ImageGenState.Idle,
    val selectedAspectRatio: AspectRatioOption = AspectRatioOption.LANDSCAPE_16_9,
    val selectedImageSize: ImageSizeOption = ImageSizeOption.SIZE_1K
)

class GeminiAiViewModel : ViewModel() {

    private val ftthSystemInstruction = content {
        text(
            "Eres un ingeniero senior experto en redes de fibra óptica FTTH, planta externa (OSP), " +
                "estándares GPON / XGS-PON, código de colores TIA-598-C, empalmes por fusión, " +
                "mediciones OTDR y plataformas GIS tipo OZmap. Responde siempre en español de forma clara, " +
                "técnica, precisa y accionable para técnicos de campo y operadores NOC."
        )
    }

    // Lazy models with explicit thinkingConfig (NEVER MINIMAL on gemini-4-hydrogen -> HTTP 400!)
    private val primaryChatModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            },
            systemInstruction = ftthSystemInstruction
        )
    }

    private val primarySearchModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            },
            tools = listOf(Tool.googleSearch()),
            systemInstruction = ftthSystemInstruction
        )
    }

    // High thinking mode: no maxOutputTokens cap so reasoning completes cleanly
    private val deepThinkingModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.HIGH
                }
            },
            systemInstruction = ftthSystemInstruction
        )
    }

    private val fallbackModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            },
            systemInstruction = ftthSystemInstruction
        )
    }

    private val history = mutableListOf<Content>()

    private val _uiState = MutableStateFlow(GeminiUiState())
    val uiState: StateFlow<GeminiUiState> = _uiState.asStateFlow()

    fun setDeepThinking(enabled: Boolean) {
        _uiState.update { it.copy(deepThinkingEnabled = enabled) }
    }

    fun setSearchGrounding(enabled: Boolean) {
        _uiState.update { it.copy(searchGroundingEnabled = enabled) }
    }

    fun setIncludeNetworkContext(enabled: Boolean) {
        _uiState.update { it.copy(includeNetworkContext = enabled) }
    }

    fun setAspectRatio(option: AspectRatioOption) {
        _uiState.update { it.copy(selectedAspectRatio = option) }
    }

    fun setImageSize(option: ImageSizeOption) {
        _uiState.update { it.copy(selectedImageSize = option) }
    }

    fun clearChat() {
        history.clear()
        _uiState.update {
            it.copy(
                messages = listOf(
                    ChatMessage(
                        id = "welcome_${System.currentTimeMillis()}",
                        fromUser = false,
                        text = "Conversación reiniciada. ¿Qué consulta de fibra óptica o planta externa revisamos?",
                        badge = "Gemini 4 Hydrogen"
                    )
                ),
                chatError = null
            )
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel = primaryChatModel,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        block: suspend (GenerativeModel) -> T
    ): Pair<T, String> {
        try {
            return withTimeout(primaryTimeoutMs) { block(primary) } to "Gemini 4 Hydrogen"
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${primaryTimeoutMs}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) } to "Gemini 3.5 Flash-Lite"
    }

    // --- 1. Multi-Turn Streaming Chatbot ---

    fun sendChatMessage(rawPrompt: String, networkContext: String) {
        val trimmed = rawPrompt.trim()
        if (trimmed.isEmpty() || _uiState.value.chatBusy) return

        val stateSnapshot = _uiState.value
        val fullPrompt = if (stateSnapshot.includeNetworkContext && networkContext.isNotBlank()) {
            "[Contexto actual de mi red Fibermaps]\n$networkContext\n\n[Consulta del técnico]\n$trimmed"
        } else {
            trimmed
        }

        val userMsgId = "u_${System.currentTimeMillis()}"
        val botMsgId = "b_${System.currentTimeMillis() + 1}"
        val modeBadge = when {
            stateSnapshot.deepThinkingEnabled -> "Pensamiento Alto"
            stateSnapshot.searchGroundingEnabled -> "Búsqueda Google"
            else -> "Gemini 4 Hydrogen"
        }

        _uiState.update {
            it.copy(
                chatBusy = true,
                chatError = null,
                messages = it.messages +
                    ChatMessage(id = userMsgId, fromUser = true, text = trimmed) +
                    ChatMessage(id = botMsgId, fromUser = false, text = "", streaming = true, badge = modeBadge)
            )
        }

        viewModelScope.launch {
            try {
                val chosenPrimary = when {
                    stateSnapshot.deepThinkingEnabled -> deepThinkingModel
                    stateSnapshot.searchGroundingEnabled -> primarySearchModel
                    else -> primaryChatModel
                }
                val timeoutMs = if (stateSnapshot.deepThinkingEnabled) DEEP_THINK_TIMEOUT_MS else PRIMARY_TIMEOUT_MS

                val (reply, usedModel) = runWithFallback(primary = chosenPrimary, primaryTimeoutMs = timeoutMs) { model ->
                    val chat = model.startChat(history = history.toList())
                    val acc = StringBuilder()
                    chat.sendMessageStream(fullPrompt).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            acc.append(delta)
                            updateBotMessage(botMsgId, acc.toString(), streaming = true, badge = modeBadge)
                        }
                    }
                    acc.toString()
                }

                if (reply.isNotBlank()) {
                    history.add(content("user") { text(fullPrompt) })
                    history.add(content("model") { text(reply) })
                    val finalBadge = if (usedModel.contains("Lite")) usedModel else modeBadge
                    updateBotMessage(botMsgId, reply, streaming = false, badge = finalBadge)
                } else {
                    removeMessage(botMsgId)
                    _uiState.update { it.copy(chatError = "El modelo devolvió una respuesta vacía.") }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Chat timed out", e)
                removeMessage(botMsgId)
                _uiState.update { it.copy(chatError = "Tiempo de espera agotado. Intenta de nuevo.") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Chat failed", e)
                removeMessage(botMsgId)
                _uiState.update { it.copy(chatError = e.localizedMessage ?: "Error al consultar Gemini.") }
            } finally {
                _uiState.update { it.copy(chatBusy = false) }
            }
        }
    }

    private fun updateBotMessage(id: String, text: String, streaming: Boolean, badge: String?) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { m ->
                    if (m.id == id) m.copy(text = text, streaming = streaming, badge = badge) else m
                }
            )
        }
    }

    private fun removeMessage(id: String) {
        _uiState.update { state ->
            state.copy(messages = state.messages.filterNot { it.id == id })
        }
    }

    // --- 2. Multimodal Image & Video Inspection ---

    fun analyzePhoto(bitmap: Bitmap, customPrompt: String) {
        val promptText = customPrompt.trim().ifEmpty {
            "Inspecciona esta foto de infraestructura de fibra óptica / planta externa. " +
                "Identifica tipo de equipo (CTO/CEO/poste/OTDR/empalme), estado físico, " +
                "posibles problemas (radio de curvatura, etiquetado, humedad, suciedad en conectores, riesgos de seguridad) " +
                "y da recomendaciones concretas."
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(mediaState = MediaAnalysisState.Loading)
            try {
                val input = content {
                    image(bitmap)
                    text(promptText)
                }
                val (result, _) = runWithFallback { model ->
                    val acc = StringBuilder()
                    model.generateContentStream(input).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            acc.append(delta)
                            _uiState.update { it.copy(mediaState = MediaAnalysisState.Streaming(acc.toString())) }
                        }
                    }
                    acc.toString()
                }
                _uiState.update {
                    it.copy(
                        mediaState = if (result.isNotBlank()) MediaAnalysisState.Success(result)
                        else MediaAnalysisState.Error("No se obtuvo diagnóstico de la imagen.")
                    )
                }
            } catch (e: TimeoutCancellationException) {
                _uiState.update { it.copy(mediaState = MediaAnalysisState.Error("Tiempo de espera agotado analizando la foto.")) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Photo analysis failed", e)
                _uiState.update { it.copy(mediaState = MediaAnalysisState.Error(e.localizedMessage ?: "Error analizando imagen.")) }
            }
        }
    }

    fun analyzeVideo(videoBytes: ByteArray, mimeType: String, customPrompt: String) {
        if (videoBytes.size > MAX_INLINE_BYTES) {
            _uiState.update {
                it.copy(mediaState = MediaAnalysisState.Error("El video supera el límite de 18 MB para análisis en línea. Selecciona un clip más corto."))
            }
            return
        }
        val promptText = customPrompt.trim().ifEmpty {
            "Analiza este video de inspección de campo de red de fibra óptica. " +
                "Resume los hallazgos clave con marca de tiempo aproximada, anomalías de cableado/cajas/postes " +
                "y lista de acciones correctivas prioritarias."
        }
        viewModelScope.launch {
            _uiState.update { it.copy(mediaState = MediaAnalysisState.Loading) }
            try {
                val input = content {
                    inlineData(videoBytes, mimeType)
                    text(promptText)
                }
                val (result, _) = runWithFallback(primaryTimeoutMs = 40_000L) { model ->
                    val acc = StringBuilder()
                    model.generateContentStream(input).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            acc.append(delta)
                            _uiState.update { it.copy(mediaState = MediaAnalysisState.Streaming(acc.toString())) }
                        }
                    }
                    acc.toString()
                }
                _uiState.update {
                    it.copy(
                        mediaState = if (result.isNotBlank()) MediaAnalysisState.Success(result)
                        else MediaAnalysisState.Error("No se obtuvo análisis del video.")
                    )
                }
            } catch (e: TimeoutCancellationException) {
                _uiState.update { it.copy(mediaState = MediaAnalysisState.Error("Tiempo agotado analizando el video.")) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Video analysis failed", e)
                _uiState.update { it.copy(mediaState = MediaAnalysisState.Error(e.localizedMessage ?: "Error analizando video.")) }
            }
        }
    }

    // --- 3. Audio Transcription & Field Report ---

    fun transcribeAudio(audioBytes: ByteArray, mimeType: String) {
        if (audioBytes.size > MAX_INLINE_BYTES) {
            _uiState.update {
                it.copy(audioState = MediaAnalysisState.Error("El archivo de audio supera los 18 MB."))
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(audioState = MediaAnalysisState.Loading) }
            try {
                val input = content {
                    inlineData(audioBytes, mimeType)
                    text(
                        "Transcribe fielmente este audio de un técnico de fibra óptica en español. " +
                            "Después agrega una sección breve 'Resumen técnico' con: nodo mencionado (si aplica), " +
                            "síntoma/falla, mediciones ópticas mencionadas y prioridad sugerida."
                    )
                }
                val (result, _) = runWithFallback { model ->
                    val acc = StringBuilder()
                    model.generateContentStream(input).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            acc.append(delta)
                            _uiState.update { it.copy(audioState = MediaAnalysisState.Streaming(acc.toString())) }
                        }
                    }
                    acc.toString()
                }
                _uiState.update {
                    it.copy(
                        audioState = if (result.isNotBlank()) MediaAnalysisState.Success(result)
                        else MediaAnalysisState.Error("No se pudo transcribir el audio.")
                    )
                }
            } catch (e: TimeoutCancellationException) {
                _uiState.update { it.copy(audioState = MediaAnalysisState.Error("Tiempo agotado transcribiendo el audio.")) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Audio transcription failed", e)
                _uiState.update { it.copy(audioState = MediaAnalysisState.Error(e.localizedMessage ?: "Error transcribiendo audio.")) }
            }
        }
    }

    // --- 4. Runtime Image Generation & Editing (Nano Banana 2.1) ---

    fun generateOrEditImage(prompt: String, referenceBitmap: Bitmap?) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) return
        val ratio = _uiState.value.selectedAspectRatio.sdkValue
        val size = _uiState.value.selectedImageSize.sdkValue

        viewModelScope.launch {
            _uiState.update { it.copy(imageGenState = ImageGenState.Loading) }
            try {
                val imageModel = Firebase.ai.generativeModel(
                    modelName = "gemini-nano-banana-2.1",
                    generationConfig = generationConfig {
                        responseModalities = listOf(ResponseModality.IMAGE)
                        imageConfig = ImageConfig.builder()
                            .setAspectRatio(ratio)
                            .setImageSize(size)
                            .build()
                    }
                )
                val bitmap = withTimeout(IMAGE_GEN_TIMEOUT_MS) {
                    val response = if (referenceBitmap != null) {
                        imageModel.generateContent(
                            content {
                                image(referenceBitmap)
                                text(cleanPrompt)
                            }
                        )
                    } else {
                        imageModel.generateContent(cleanPrompt)
                    }
                    response.candidates.firstOrNull()
                        ?.content?.parts?.filterIsInstance<ImagePart>()
                        ?.firstOrNull()?.image
                }
                if (bitmap != null) {
                    _uiState.update { it.copy(imageGenState = ImageGenState.Success(bitmap, cleanPrompt)) }
                } else {
                    _uiState.update {
                        it.copy(imageGenState = ImageGenState.Error("El modelo no devolvió ninguna imagen."))
                    }
                }
            } catch (e: TimeoutCancellationException) {
                _uiState.update {
                    it.copy(imageGenState = ImageGenState.Error("La generación superó los 60 segundos. Intenta con 1K."))
                }
            } catch (e: QuotaExceededException) {
                _uiState.update {
                    it.copy(imageGenState = ImageGenState.Error("Cuota excedida. La generación de imágenes requiere plan Blaze en Firebase."))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image generation failed", e)
                _uiState.update {
                    it.copy(imageGenState = ImageGenState.Error(e.localizedMessage ?: "Error al generar la imagen."))
                }
            }
        }
    }
}
