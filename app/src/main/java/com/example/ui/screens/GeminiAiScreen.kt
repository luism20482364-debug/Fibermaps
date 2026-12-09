package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaRecorder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.TicketCategory
import com.example.data.TicketPriority
import com.example.ui.theme.*
import com.example.viewmodel.*
import java.io.File

@Composable
fun GeminiAiScreen(
    aiViewModel: GeminiAiViewModel,
    networkContext: String,
    isOffline: Boolean,
    onCreateTicketFromText: (String, TicketCategory, TicketPriority, String?, String) -> Unit
) {
    val state by aiViewModel.uiState.collectAsState()
    var activeTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Chat", "Foto/Video", "Voz", "Imágenes")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        // Header
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = FiberCyan)
                    Text("Asistente IA Gemini", style = MaterialTheme.typography.headlineMedium)
                }
                if (activeTab == 0) {
                    IconButton(onClick = { aiViewModel.clearChat() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Reiniciar chat")
                    }
                }
            }

            if (isOffline) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = OpticalAmberContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.WifiOff, null, tint = OpticalAmber, modifier = Modifier.size(18.dp))
                        Text(
                            text = "Estás en modo offline. Las funciones de IA Gemini requieren conexión a internet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = OpticalAmber
                        )
                    }
                }
            }

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                tabs.forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = activeTab == idx,
                        onClick = { activeTab = idx },
                        shape = SegmentedButtonDefaults.itemShape(idx, tabs.size),
                        modifier = Modifier.testTag("ai_tab_$idx")
                    ) {
                        Text(label, maxLines = 1)
                    }
                }
            }
        }

        when (activeTab) {
            0 -> ChatSubTab(state, aiViewModel, networkContext, isOffline)
            1 -> MediaInspectionSubTab(state, aiViewModel, isOffline)
            2 -> AudioTranscriptionSubTab(state, aiViewModel, isOffline, onCreateTicketFromText)
            3 -> ImageStudioSubTab(state, aiViewModel, isOffline)
        }
    }
}

@Composable
private fun ChatSubTab(
    state: GeminiUiState,
    aiViewModel: GeminiAiViewModel,
    networkContext: String,
    isOffline: Boolean
) {
    var prompt by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // AI mode toggles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = state.includeNetworkContext,
                onClick = { aiViewModel.setIncludeNetworkContext(!state.includeNetworkContext) },
                label = { Text("Contexto red") },
                leadingIcon = { Icon(Icons.Rounded.Hub, null, Modifier.size(16.dp)) }
            )
            FilterChip(
                selected = state.deepThinkingEnabled,
                onClick = {
                    val next = !state.deepThinkingEnabled
                    aiViewModel.setDeepThinking(next)
                    if (next) aiViewModel.setSearchGrounding(false)
                },
                label = { Text("Pensamiento alto") },
                leadingIcon = { Icon(Icons.Rounded.Psychology, null, Modifier.size(16.dp)) }
            )
            FilterChip(
                selected = state.searchGroundingEnabled,
                onClick = {
                    val next = !state.searchGroundingEnabled
                    aiViewModel.setSearchGrounding(next)
                    if (next) aiViewModel.setDeepThinking(false)
                },
                label = { Text("Google Search") },
                leadingIcon = { Icon(Icons.Rounded.TravelExplore, null, Modifier.size(16.dp)) }
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(state.messages, key = { it.id }) { msg ->
                val align = if (msg.fromUser) Alignment.End else Alignment.Start
                val bg = if (msg.fromUser) FiberCyanContainer else MaterialTheme.colorScheme.surface
                Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = align) {
                    Surface(
                        shape = RoundedCornerShape(
                            topStart = 16.dp,
                            topEnd = 16.dp,
                            bottomStart = if (msg.fromUser) 16.dp else 4.dp,
                            bottomEnd = if (msg.fromUser) 4.dp else 16.dp
                        ),
                        color = bg,
                        modifier = Modifier
                            .widthIn(max = 340.dp)
                            .border(
                                1.dp,
                                if (msg.fromUser) FiberCyan.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(16.dp)
                            )
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (!msg.fromUser && msg.badge != null) {
                                Text(msg.badge, style = MaterialTheme.typography.labelSmall, color = FiberCyan)
                            }
                            if (msg.streaming && msg.text.isEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text(
                                        text = if (state.deepThinkingEnabled) "Razonando en profundidad…" else "Analizando…",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            } else {
                                Text(msg.text, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }

            if (state.chatError != null) {
                item {
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
                        Text(
                            text = "Error: ${state.chatError}",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }

        // Quick field suggestion chips
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                "Audita mi red actual",
                "Diagnóstico alarma LOS -28 dBm",
                "Splitter 1:8 vs 1:16 GPON"
            ).forEach { suggestion ->
                SuggestionChip(
                    onClick = { if (!state.chatBusy && !isOffline) aiViewModel.sendChatMessage(suggestion, networkContext) },
                    label = { Text(suggestion, style = MaterialTheme.typography.bodySmall) }
                )
            }
        }

        // Input row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                placeholder = { Text("Pregunta sobre fibra, OTDR o tu red…") },
                shape = RoundedCornerShape(16.dp),
                maxLines = 3,
                modifier = Modifier.weight(1f).testTag("ai_chat_input")
            )
            FilledIconButton(
                onClick = {
                    val text = prompt.trim()
                    if (text.isNotEmpty()) {
                        aiViewModel.sendChatMessage(text, networkContext)
                        prompt = ""
                    }
                },
                enabled = !state.chatBusy && !isOffline && prompt.isNotBlank(),
                modifier = Modifier.size(48.dp).testTag("ai_chat_send_button")
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Enviar")
            }
        }
    }
}

@Composable
private fun MediaInspectionSubTab(
    state: GeminiUiState,
    aiViewModel: GeminiAiViewModel,
    isOffline: Boolean
) {
    val context = LocalContext.current
    var selectedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var selectedVideoLabel by remember { mutableStateOf<String?>(null) }
    var customPrompt by remember { mutableStateOf("") }

    // Zero-permission Android Photo Picker (Google Play policy compliant)
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val bmp = BitmapFactory.decodeStream(stream)
                    if (bmp != null) {
                        selectedBitmap = bmp
                        selectedVideoLabel = null
                        aiViewModel.analyzePhoto(bmp, customPrompt)
                    }
                }
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching {
                val mime = context.contentResolver.getType(uri) ?: "video/mp4"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null) {
                    selectedBitmap = null
                    selectedVideoLabel = "Video seleccionado (${"%.1f".format(bytes.size / (1024.0 * 1024.0))} MB)"
                    aiViewModel.analyzeVideo(bytes, mime, customPrompt)
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Inspección visual de campo", style = MaterialTheme.typography.titleMedium)
        Text(
            text = "Sube una foto de una CTO, bandeja de empalmes, poste o traza OTDR — o un clip de video (máx. 18 MB) para diagnóstico automático con Gemini.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        OutlinedTextField(
            value = customPrompt,
            onValueChange = { customPrompt = it },
            label = { Text("Instrucción opcional") },
            placeholder = { Text("Ej. Revisa radio de curvatura y etiquetas") },
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                enabled = !isOffline,
                modifier = Modifier.weight(1f).height(48.dp).testTag("pick_photo_button")
            ) {
                Icon(Icons.Rounded.ImageSearch, null)
                Spacer(Modifier.width(6.dp))
                Text("Analizar Foto")
            }
            FilledTonalButton(
                onClick = { videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                enabled = !isOffline,
                modifier = Modifier.weight(1f).height(48.dp).testTag("pick_video_button")
            ) {
                Icon(Icons.Rounded.VideoLibrary, null)
                Spacer(Modifier.width(6.dp))
                Text("Analizar Video")
            }
        }

        selectedBitmap?.let { bmp ->
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Foto seleccionada para análisis",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(16.dp))
            )
        }
        selectedVideoLabel?.let { label ->
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Movie, null, tint = FiberCyan)
                    Text(label, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        MediaStateResultCard(state.mediaState)
    }
}

@Composable
private fun AudioTranscriptionSubTab(
    state: GeminiUiState,
    aiViewModel: GeminiAiViewModel,
    isOffline: Boolean,
    onCreateTicketFromText: (String, TicketCategory, TicketPriority, String?, String) -> Unit
) {
    val context = LocalContext.current
    var recording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var audioFile by remember { mutableStateOf<File?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }

    fun startRecording() {
        runCatching {
            val outFile = File(context.cacheDir, "fibermaps_note_${System.currentTimeMillis()}.m4a")
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(96_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(outFile.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            audioFile = outFile
            recording = true
            localError = null
        }.onFailure {
            localError = "No se pudo iniciar la grabación: ${it.localizedMessage}"
        }
    }

    fun stopAndTranscribe() {
        runCatching {
            recorder?.stop()
            recorder?.release()
        }
        recorder = null
        recording = false
        val file = audioFile
        if (file != null && file.exists()) {
            val bytes = file.readBytes()
            if (bytes.isNotEmpty()) {
                aiViewModel.transcribeAudio(bytes, "audio/mp4")
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { recorder?.release() }
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else localError = "Permiso de micrófono denegado."
    }

    val audioFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            runCatching {
                val mime = context.contentResolver.getType(uri) ?: "audio/mpeg"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null) aiViewModel.transcribeAudio(bytes, mime)
            }.onFailure { localError = "No se pudo leer el archivo de audio." }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Transcripción de notas de voz", style = MaterialTheme.typography.titleMedium)
        Text(
            text = "Graba un reporte rápido en campo o sube un audio. Gemini lo transcribe y puedes convertirlo en ticket de mantenimiento con un toque.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    if (recording) {
                        stopAndTranscribe()
                    } else {
                        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (ok) startRecording() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                enabled = !isOffline || recording,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (recording) OpticalCrimson else FiberCyan,
                    contentColor = if (recording) MaterialTheme.colorScheme.onError else SlateNight950
                ),
                modifier = Modifier.weight(1f).height(52.dp).testTag("record_audio_button")
            ) {
                Icon(if (recording) Icons.Rounded.Stop else Icons.Rounded.Mic, null)
                Spacer(Modifier.width(8.dp))
                Text(if (recording) "Detener y transcribir" else "Grabar voz")
            }
            OutlinedButton(
                onClick = { audioFilePicker.launch("audio/*") },
                enabled = !isOffline && !recording,
                modifier = Modifier.height(52.dp)
            ) {
                Icon(Icons.Rounded.AudioFile, null)
            }
        }

        localError?.let { err ->
            Text(err, color = OpticalCrimson, style = MaterialTheme.typography.bodySmall)
        }

        MediaStateResultCard(state.audioState)

        val transcript = (state.audioState as? MediaAnalysisState.Success)?.text
        if (!transcript.isNullOrBlank()) {
            FilledTonalButton(
                onClick = {
                    onCreateTicketFromText(
                        "Reporte de voz en campo",
                        TicketCategory.MAINTENANCE,
                        TicketPriority.MEDIUM,
                        null,
                        transcript.take(980)
                    )
                },
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Icon(Icons.Rounded.AddTask, null)
                Spacer(Modifier.width(8.dp))
                Text("Crear ticket con esta transcripción")
            }
        }
    }
}

@Composable
private fun ImageStudioSubTab(
    state: GeminiUiState,
    aiViewModel: GeminiAiViewModel,
    isOffline: Boolean
) {
    val context = LocalContext.current
    var prompt by remember { mutableStateOf("") }
    var refBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val refPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { s ->
                    refBitmap = BitmapFactory.decodeStream(s)
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Generación y edición con IA (Nano Banana)", style = MaterialTheme.typography.titleMedium)
        Text(
            text = "Crea diagramas FTTH, esquemas de postes o edita una foto de campo con Gemini. Requiere plan Blaze en Firebase.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it },
            label = { Text("Describe el diagrama o edición") },
            placeholder = { Text("Ej. Diagrama isométrico técnico de una red FTTH GPON con OLT, CEO y CTO") },
            minLines = 2,
            modifier = Modifier.fillMaxWidth().testTag("image_gen_prompt_input")
        )

        Text("Relación de aspecto", style = MaterialTheme.typography.labelMedium)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AspectRatioOption.entries.forEach { opt ->
                FilterChip(
                    selected = state.selectedAspectRatio == opt,
                    onClick = { aiViewModel.setAspectRatio(opt) },
                    label = { Text(opt.label) }
                )
            }
        }

        Text("Resolución", style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ImageSizeOption.entries.forEach { opt ->
                FilterChip(
                    selected = state.selectedImageSize == opt,
                    onClick = { aiViewModel.setImageSize(opt) },
                    label = { Text(opt.label) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = { refPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.height(48.dp)
            ) {
                Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (refBitmap == null) "Foto base" else "Cambiar foto")
            }
            Button(
                onClick = { aiViewModel.generateOrEditImage(prompt, refBitmap) },
                enabled = !isOffline && prompt.isNotBlank() && state.imageGenState !is ImageGenState.Loading,
                modifier = Modifier.weight(1f).height(48.dp).testTag("generate_image_button")
            ) {
                Icon(Icons.Rounded.AutoAwesome, null)
                Spacer(Modifier.width(6.dp))
                Text(if (refBitmap == null) "Generar" else "Editar foto")
            }
        }

        if (refBitmap != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Image(
                    bitmap = refBitmap!!.asImageBitmap(),
                    contentDescription = "Imagen base",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(56.dp).clip(RoundedCornerShape(10.dp))
                )
                Text("Imagen de referencia adjunta", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { refBitmap = null }) { Text("Quitar") }
            }
        }

        when (val imgState = state.imageGenState) {
            is ImageGenState.Idle -> {}
            is ImageGenState.Loading -> {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().height(220.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(color = FiberCyan)
                        Spacer(Modifier.height(12.dp))
                        Text("Sintetizando imagen (${state.selectedImageSize.label})… puede tardar 30-60s", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            is ImageGenState.Success -> {
                Image(
                    bitmap = imgState.bitmap.asImageBitmap(),
                    contentDescription = "Imagen generada por Gemini",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, FiberCyan.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                )
            }
            is ImageGenState.Error -> {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
                    Text(
                        text = "Error: ${imgState.message}",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaStateResultCard(state: MediaAnalysisState) {
    when (state) {
        is MediaAnalysisState.Idle -> {}
        is MediaAnalysisState.Loading -> {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp, color = FiberCyan)
                    Text("Procesando con Gemini…", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        is MediaAnalysisState.Streaming -> {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Text(state.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
            }
        }
        is MediaAnalysisState.Success -> {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().border(1.dp, OpticalEmerald.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Resultado Gemini", style = MaterialTheme.typography.labelSmall, color = OpticalEmerald, fontWeight = FontWeight.Bold)
                    Text(state.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        is MediaAnalysisState.Error -> {
            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Error: ${state.message}",
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}
