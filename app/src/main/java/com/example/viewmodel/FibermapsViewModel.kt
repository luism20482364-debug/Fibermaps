package com.example.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.*
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class FibermapsUiState(
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val snackbarMessage: String? = null,
    val projects: List<FiberProject> = emptyList(),
    val activeProject: FiberProject? = null,
    val nodes: List<FiberNode> = emptyList(),
    val cables: List<FiberCable> = emptyList(),
    val splices: List<FiberSplice> = emptyList(),
    val tickets: List<FieldTicket> = emptyList(),
    val pendingNodeIds: Set<String> = emptySet(),
    val pendingCableIds: Set<String> = emptySet(),
    val pendingSpliceIds: Set<String> = emptySet(),
    val pendingTicketIds: Set<String> = emptySet(),
    val pendingProjectIds: Set<String> = emptySet(),
    val fromCache: Boolean = false,
    val hasInternet: Boolean = true,
    val manualOfflineMode: Boolean = false,
    val isSyncing: Boolean = false,
    val darkTheme: Boolean = true,
    val mapStyle: MapStyleMode = MapStyleMode.DARK_NOC,
    val activeTool: MapToolMode = MapToolMode.SELECT,
    val layers: LayerVisibility = LayerVisibility(),
    val cableStartNodeId: String? = null,
    val selectedNodeId: String? = null,
    val selectedCableId: String? = null,
    val spliceEnclosureNodeId: String? = null,
    val feasibilityResult: FeasibilityResult? = null,
    val userGpsLat: Double? = null,
    val userGpsLng: Double? = null,
    val syncLogs: List<SyncLogEntry> = emptyList()
) {
    val effectiveOffline: Boolean get() = !hasInternet || manualOfflineMode
    val totalPendingWrites: Int
        get() = pendingProjectIds.size + pendingNodeIds.size + pendingCableIds.size +
            pendingSpliceIds.size + pendingTicketIds.size

    val selectedNode: FiberNode? get() = nodes.firstOrNull { it.id == selectedNodeId }
    val selectedCable: FiberCable? get() = cables.firstOrNull { it.id == selectedCableId }
    val totalFiberKm: Double get() = cables.sumOf { it.totalMeters } / 1000.0
    val totalCtoPorts: Int get() = nodes.filter { it.typeEnum == NodeType.CTO }.sumOf { it.totalPorts }
    val usedCtoPorts: Int get() = nodes.filter { it.typeEnum == NodeType.CTO }.sumOf { it.usedPorts }
    val faultCount: Int
        get() = nodes.count { it.statusEnum == ElementStatus.FAULT } +
            cables.count { it.statusEnum == ElementStatus.FAULT }
    val openTicketCount: Int get() = tickets.count { it.statusEnum != TicketStatus.RESOLVED }

    fun buildNetworkAiContext(): String {
        val proj = activeProject
        val sb = StringBuilder()
        sb.appendLine("Proyecto activo: ${proj?.name ?: "Ninguno"} (${proj?.city.orEmpty()})")
        sb.appendLine("Nodos: ${nodes.size} (OLT=${nodes.count { it.typeEnum == NodeType.OLT }}, CTO=${nodes.count { it.typeEnum == NodeType.CTO }}, CEO=${nodes.count { it.typeEnum == NodeType.CEO }}, Postes=${nodes.count { it.typeEnum == NodeType.POSTE }}, Clientes=${nodes.count { it.typeEnum == NodeType.CLIENT }})")
        sb.appendLine("Cables: ${cables.size} tramos (${"%.2f".format(totalFiberKm)} km totales incl. reservas)")
        sb.appendLine("Ocupación CTOs: $usedCtoPorts / $totalCtoPorts puertos")
        sb.appendLine("Empalmes registrados: ${splices.size}")
        sb.appendLine("Elementos con falla/LOS: $faultCount | Tickets abiertos: $openTicketCount")
        val faults = nodes.filter { it.statusEnum == ElementStatus.FAULT }
        if (faults.isNotEmpty()) {
            sb.appendLine("Nodos en falla: " + faults.joinToString { "${it.code} (${it.name}, ${it.powerDbm} dBm)" })
        }
        val openTk = tickets.filter { it.statusEnum != TicketStatus.RESOLVED }.take(5)
        if (openTk.isNotEmpty()) {
            sb.appendLine("Tickets activos: " + openTk.joinToString(" | ") { "${it.title} [${it.priorityEnum.label}]" })
        }
        return sb.toString()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class FibermapsViewModel(
    private val repository: FibermapsRepository,
    private val connectivityMonitor: ConnectivityMonitor,
    private val prefsStore: UserPrefsStore
) : ViewModel() {

    private val _localState = MutableStateFlow(FibermapsUiState())
    private val _selectedProjectId = MutableStateFlow<String?>(null)
    private var previousHasInternet: Boolean? = null

    private fun nowLabel(): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

    private fun appendLog(message: String, pending: Int = _localState.value.totalPendingWrites, synced: Boolean = true) {
        _localState.update { state ->
            val updated = listOf(SyncLogEntry(nowLabel(), message, pending, synced)) + state.syncLogs.take(19)
            state.copy(syncLogs = updated)
        }
    }

    private val projectsFlow: Flow<Result<SyncedCollection<FiberProject>>> =
        repository.observeProjects()
            .map { Result.success(it) }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                emit(Result.failure(firestoreError ?: error))
            }

    private val activeProjectIdFlow: StateFlow<String?> = _selectedProjectId.asStateFlow()

    private val nodesFlow = activeProjectIdFlow.flatMapLatest { pid ->
        if (pid.isNullOrBlank()) flowOf(Result.success(SyncedCollection<FiberNode>()))
        else repository.observeNodes(pid).map { Result.success(it) }.catch { err ->
            val fe = unwrapFirestoreError(err)
            if (fe == null && err is CancellationException) throw err
            emit(Result.failure(fe ?: err))
        }
    }

    private val cablesFlow = activeProjectIdFlow.flatMapLatest { pid ->
        if (pid.isNullOrBlank()) flowOf(Result.success(SyncedCollection<FiberCable>()))
        else repository.observeCables(pid).map { Result.success(it) }.catch { err ->
            val fe = unwrapFirestoreError(err)
            if (fe == null && err is CancellationException) throw err
            emit(Result.failure(fe ?: err))
        }
    }

    private val splicesFlow = activeProjectIdFlow.flatMapLatest { pid ->
        if (pid.isNullOrBlank()) flowOf(Result.success(SyncedCollection<FiberSplice>()))
        else repository.observeSplices(pid).map { Result.success(it) }.catch { err ->
            val fe = unwrapFirestoreError(err)
            if (fe == null && err is CancellationException) throw err
            emit(Result.failure(fe ?: err))
        }
    }

    private val ticketsFlow = activeProjectIdFlow.flatMapLatest { pid ->
        if (pid.isNullOrBlank()) flowOf(Result.success(SyncedCollection<FieldTicket>()))
        else repository.observeTickets(pid).map { Result.success(it) }.catch { err ->
            val fe = unwrapFirestoreError(err)
            if (fe == null && err is CancellationException) throw err
            emit(Result.failure(fe ?: err))
        }
    }

    val uiState: StateFlow<FibermapsUiState> = _localState.asStateFlow()

    init {
        observePreferences()
        observeConnectivityAndAutoSync()
        observeFirestoreStreams()
    }

    private fun unwrapFirestoreError(error: Throwable): FirebaseFirestoreException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()

    private fun observePreferences() {
        viewModelScope.launch {
            prefsStore.selectedProjectIdFlow.collect { savedId ->
                if (!savedId.isNullOrBlank() && _selectedProjectId.value == null) {
                    _selectedProjectId.value = savedId
                }
            }
        }
        viewModelScope.launch {
            prefsStore.manualOfflineFlow.collect { offline ->
                _localState.update { it.copy(manualOfflineMode = offline) }
                repository.setNetworkEnabled(!offline)
            }
        }
        viewModelScope.launch {
            prefsStore.darkThemeFlow.collect { dark ->
                _localState.update { it.copy(darkTheme = dark) }
            }
        }
        viewModelScope.launch {
            prefsStore.mapStyleFlow.collect { style ->
                _localState.update { it.copy(mapStyle = style) }
            }
        }
    }

    private fun observeConnectivityAndAutoSync() {
        viewModelScope.launch {
            connectivityMonitor.observeConnectivity().collect { connected ->
                val wasConnected = previousHasInternet
                previousHasInternet = connected
                _localState.update { it.copy(hasInternet = connected) }

                if (wasConnected == null) {
                    appendLog(
                        if (connected) "Conectado en tiempo real a Firestore" else "Iniciado sin conexión (caché offline activa)",
                        synced = connected
                    )
                } else if (!wasConnected && connected) {
                    if (!_localState.value.manualOfflineMode) {
                        triggerAutoSync("Conexión recuperada: sincronizando cambios…")
                    } else {
                        appendLog("Red detectada (en pausa por Modo Offline manual)", synced = false)
                    }
                } else if (wasConnected && !connected) {
                    appendLog("Conexión perdida: trabajando en caché local offline", synced = false)
                    showSnackbar("Sin conexión. Los cambios se guardarán localmente y se sincronizarán al volver.")
                }
            }
        }
    }

    private fun observeFirestoreStreams() {
        viewModelScope.launch {
            projectsFlow.collect { res ->
                res.onSuccess { synced ->
                    val currentId = _selectedProjectId.value
                    val active = synced.items.firstOrNull { it.id == currentId } ?: synced.items.firstOrNull()
                    if (active != null && active.id != currentId) {
                        _selectedProjectId.value = active.id
                        prefsStore.setSelectedProjectId(active.id)
                    } else if (synced.items.isEmpty()) {
                        _selectedProjectId.value = null
                    }
                    _localState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = null,
                            projects = synced.items,
                            activeProject = active,
                            pendingProjectIds = synced.pendingIds,
                            fromCache = synced.fromCache
                        )
                    }
                }.onFailure { err ->
                    _localState.update {
                        it.copy(isLoading = false, errorMessage = err.message ?: "Error al cargar proyectos.")
                    }
                }
            }
        }

        viewModelScope.launch {
            nodesFlow.collect { res ->
                res.onSuccess { synced ->
                    _localState.update { state ->
                        val nextEnclosure = state.spliceEnclosureNodeId?.takeIf { id ->
                            synced.items.any { it.id == id }
                        } ?: synced.items.firstOrNull { it.typeEnum == NodeType.CEO || it.typeEnum == NodeType.CTO }?.id
                        state.copy(
                            nodes = synced.items,
                            pendingNodeIds = synced.pendingIds,
                            spliceEnclosureNodeId = nextEnclosure
                        )
                    }
                }.onFailure { err ->
                    _localState.update { it.copy(errorMessage = err.message ?: "Error al cargar nodos.") }
                }
            }
        }

        viewModelScope.launch {
            cablesFlow.collect { res ->
                res.onSuccess { synced ->
                    _localState.update {
                        it.copy(cables = synced.items, pendingCableIds = synced.pendingIds)
                    }
                }.onFailure { err ->
                    _localState.update { it.copy(errorMessage = err.message ?: "Error al cargar cables.") }
                }
            }
        }

        viewModelScope.launch {
            splicesFlow.collect { res ->
                res.onSuccess { synced ->
                    _localState.update {
                        it.copy(splices = synced.items, pendingSpliceIds = synced.pendingIds)
                    }
                }.onFailure { err ->
                    _localState.update { it.copy(errorMessage = err.message ?: "Error al cargar empalmes.") }
                }
            }
        }

        viewModelScope.launch {
            ticketsFlow.collect { res ->
                res.onSuccess { synced ->
                    _localState.update {
                        it.copy(tickets = synced.items, pendingTicketIds = synced.pendingIds)
                    }
                }.onFailure { err ->
                    _localState.update { it.copy(errorMessage = err.message ?: "Error al cargar tickets.") }
                }
            }
        }
    }

    // --- Offline & Sync Controls ---

    fun toggleManualOffline(enabled: Boolean) {
        viewModelScope.launch {
            prefsStore.setManualOffline(enabled)
            _localState.update { it.copy(manualOfflineMode = enabled) }
            if (enabled) {
                repository.setNetworkEnabled(false)
                appendLog("Modo Offline manual activado", synced = false)
                showSnackbar("Modo Offline activado. Puedes editar sin internet.")
            } else {
                if (_localState.value.hasInternet) {
                    triggerAutoSync("Modo Online restaurado: sincronizando…")
                } else {
                    appendLog("Modo Offline desactivado (esperando red)", synced = false)
                    showSnackbar("Sin internet aún. Se sincronizará automáticamente al reconectar.")
                }
            }
        }
    }

    fun forceSyncNow() {
        val state = _localState.value
        if (state.manualOfflineMode) {
            showSnackbar("Desactiva el Modo Offline manual para sincronizar.")
            return
        }
        if (!state.hasInternet) {
            showSnackbar("Sin conexión a internet. Los cambios están seguros en caché local.")
            return
        }
        viewModelScope.launch {
            triggerAutoSync("Sincronización manual iniciada…")
        }
    }

    private suspend fun triggerAutoSync(startMessage: String) {
        val pendingBefore = _localState.value.totalPendingWrites
        _localState.update { it.copy(isSyncing = true) }
        appendLog(startMessage, pending = pendingBefore, synced = false)
        repository.setNetworkEnabled(true)
        val result = repository.waitForPendingWrites()
        _localState.update { it.copy(isSyncing = false) }
        if (result.isSuccess) {
            val msg = if (pendingBefore > 0) {
                "Sincronización completada ($pendingBefore cambios enviados)"
            } else {
                "Sincronizado en tiempo real con la nube"
            }
            appendLog(msg, pending = 0, synced = true)
            showSnackbar(msg)
        } else {
            appendLog("Sincronización parcial: reintentará automáticamente", synced = false)
        }
    }

    // --- UI Controls ---

    fun clearSnackbar() = _localState.update { it.copy(snackbarMessage = null) }
    fun clearError() = _localState.update { it.copy(errorMessage = null) }
    fun showSnackbar(msg: String) = _localState.update { it.copy(snackbarMessage = msg) }

    fun setDarkTheme(dark: Boolean) {
        viewModelScope.launch { prefsStore.setDarkTheme(dark) }
    }

    fun setMapStyle(style: MapStyleMode) {
        viewModelScope.launch { prefsStore.setMapStyle(style) }
    }

    fun setActiveTool(tool: MapToolMode) {
        _localState.update {
            it.copy(
                activeTool = tool,
                cableStartNodeId = null,
                feasibilityResult = if (tool != MapToolMode.FEASIBILITY) null else it.feasibilityResult
            )
        }
    }

    fun updateLayers(transform: (LayerVisibility) -> LayerVisibility) {
        _localState.update { it.copy(layers = transform(it.layers)) }
    }

    fun selectNode(nodeId: String?) {
        _localState.update { it.copy(selectedNodeId = nodeId, selectedCableId = null) }
    }

    fun selectCable(cableId: String?) {
        _localState.update { it.copy(selectedCableId = cableId, selectedNodeId = null) }
    }

    fun setSpliceEnclosure(nodeId: String) {
        _localState.update { it.copy(spliceEnclosureNodeId = nodeId) }
    }

    fun updateUserGps(lat: Double, lng: Double) {
        _localState.update { it.copy(userGpsLat = lat, userGpsLng = lng) }
    }

    fun clearFeasibility() {
        _localState.update { it.copy(feasibilityResult = null) }
    }

    fun runFeasibilityAt(lat: Double, lng: Double, radiusMeters: Double = 250.0) {
        val result = FiberGeoUtils.evaluateFeasibility(lat, lng, _localState.value.nodes, radiusMeters)
        _localState.update { it.copy(feasibilityResult = result) }
    }

    fun selectProject(projectId: String) {
        viewModelScope.launch {
            _selectedProjectId.value = projectId
            prefsStore.setSelectedProjectId(projectId)
            val found = _localState.value.projects.firstOrNull { it.id == projectId }
            _localState.update {
                it.copy(
                    activeProject = found,
                    selectedNodeId = null,
                    selectedCableId = null,
                    cableStartNodeId = null,
                    feasibilityResult = null
                )
            }
        }
    }

    // --- Map Tap Handling for Cable Routing ---

    fun handleCableNodeTap(node: FiberNode, cableType: CableType = CableType.DISTRIBUTION) {
        val startId = _localState.value.cableStartNodeId
        if (startId == null) {
            _localState.update { it.copy(cableStartNodeId = node.id) }
            showSnackbar("Origen: ${node.code}. Toca el nodo destino para trazar el cable.")
        } else if (startId == node.id) {
            _localState.update { it.copy(cableStartNodeId = null) }
        } else {
            val fromNode = _localState.value.nodes.firstOrNull { it.id == startId } ?: return
            val projectId = _localState.value.activeProject?.id ?: return
            val dist = FiberGeoUtils.haversineMeters(fromNode.lat, fromNode.lng, node.lat, node.lng)
            val nextIndex = _localState.value.cables.size + 1
            val inferredType = when {
                fromNode.typeEnum == NodeType.CLIENT || node.typeEnum == NodeType.CLIENT -> CableType.DROP
                fromNode.typeEnum == NodeType.OLT || node.typeEnum == NodeType.OLT -> CableType.FEEDER
                else -> cableType
            }
            val code = when (inferredType) {
                CableType.BACKBONE -> "BKB-${nextIndex.toString().padStart(2, '0')}"
                CableType.FEEDER -> "TRK-${nextIndex.toString().padStart(2, '0')}"
                CableType.DISTRIBUTION -> "DST-${nextIndex.toString().padStart(2, '0')}"
                CableType.DROP -> "DRP-${nextIndex.toString().padStart(2, '0')}"
            }
            val newCable = FiberCable(
                projectId = projectId,
                code = code,
                name = "${fromNode.code} → ${node.code}",
                cableType = inferredType.name,
                status = ElementStatus.ACTIVE.name,
                fromNodeId = fromNode.id,
                toNodeId = node.id,
                fiberCount = inferredType.defaultFibers,
                lengthMeters = dist,
                reserveMeters = if (inferredType == CableType.DROP) 5.0 else 15.0,
                attenuationDbPerKm = inferredType.defaultAttenDbPerKm
            )
            _localState.update { it.copy(cableStartNodeId = node.id) }
            createCable(newCable)
        }
    }

    // --- Mutations ---

    fun createProject(name: String, city: String, description: String) {
        val lat = _localState.value.userGpsLat ?: 19.4326
        val lng = _localState.value.userGpsLng ?: -99.1332
        val offline = _localState.value.effectiveOffline
        viewModelScope.launch {
            repository.createProject(name, city, description, lat, lng, offline)
                .onSuccess { newId ->
                    _selectedProjectId.value = newId
                    prefsStore.setSelectedProjectId(newId)
                    val suffix = if (offline) " (en cola offline)" else ""
                    appendLog("Proyecto '$name' creado$suffix", synced = !offline)
                    showSnackbar("Proyecto '$name' creado$suffix.")
                }
                .onFailure { err -> showSnackbar("Error: ${err.localizedMessage}") }
        }
    }

    fun deleteProject(projectId: String) {
        val offline = _localState.value.effectiveOffline
        viewModelScope.launch {
            repository.deleteProject(projectId, offline)
                .onSuccess { showSnackbar("Proyecto eliminado.") }
                .onFailure { err -> showSnackbar("Error: ${err.localizedMessage}") }
        }
    }

    fun seedDemoNetwork() {
        val lat = _localState.value.userGpsLat ?: 19.4326
        val lng = _localState.value.userGpsLng ?: -99.1332
        val offline = _localState.value.effectiveOffline
        viewModelScope.launch {
            _localState.update { it.copy(isLoading = true) }
            repository.seedDemoTopology(lat, lng, offline)
                .onSuccess { newId ->
                    _selectedProjectId.value = newId
                    prefsStore.setSelectedProjectId(newId)
                    appendLog("Red de ejemplo FTTH generada", synced = !offline)
                    showSnackbar("Red FTTH de demostración cargada.")
                }
                .onFailure { err ->
                    showSnackbar("No se pudo cargar la red de ejemplo: ${err.localizedMessage}")
                }
            _localState.update { it.copy(isLoading = false) }
        }
    }

    fun quickPlaceNode(type: NodeType, lat: Double, lng: Double) {
        val projectId = _localState.value.activeProject?.id ?: run {
            showSnackbar("Crea o selecciona un proyecto primero.")
            return
        }
        val count = _localState.value.nodes.count { it.typeEnum == type } + 1
        val code = "${type.shortLabel}-${count.toString().padStart(2, '0')}"
        val defaultPower = when (type) {
            NodeType.OLT -> 5.0
            NodeType.CEO -> 1.0
            NodeType.CTO -> -16.0
            NodeType.CLIENT -> -18.5
            NodeType.POSTE -> 0.0
        }
        val defaultSplitter = when (type) {
            NodeType.CTO -> "1:16"
            NodeType.CEO -> "1:2"
            else -> "NONE"
        }
        val node = FiberNode(
            projectId = projectId,
            code = code,
            name = "${type.label} $count",
            nodeType = type.name,
            status = ElementStatus.ACTIVE.name,
            lat = lat,
            lng = lng,
            totalPorts = type.defaultPorts,
            usedPorts = if (type == NodeType.CLIENT) 1 else 0,
            splitterRatio = defaultSplitter,
            powerDbm = defaultPower
        )
        val offline = _localState.value.effectiveOffline
        viewModelScope.launch {
            repository.createNode(node, offline)
                .onSuccess { newId ->
                    // Auto-connect CLIENT to closest feasible CTO if within 300m
                    if (type == NodeType.CLIENT) {
                        val best = FiberGeoUtils.evaluateFeasibility(lat, lng, _localState.value.nodes, 300.0).bestCandidate
                        if (best != null && best.feasible) {
                            val drop = FiberCable(
                                projectId = projectId,
                                code = "DRP-${(_localState.value.cables.size + 1).toString().padStart(2, '0')}",
                                name = "${best.node.code} → $code",
                                cableType = CableType.DROP.name,
                                status = ElementStatus.ACTIVE.name,
                                fromNodeId = best.node.id,
                                toNodeId = newId,
                                fiberCount = 1,
                                lengthMeters = best.distanceMeters,
                                reserveMeters = 5.0,
                                attenuationDbPerKm = 0.40
                            )
                            repository.createCable(drop, offline)
                            repository.updateNode(best.node.copy(usedPorts = best.node.usedPorts + 1), offline)
                            showSnackbar("$code conectado a ${best.node.code} (${"%.0f".format(best.distanceMeters)} m)")
                            return@onSuccess
                        }
                    }
                    val suffix = if (offline) " (offline)" else ""
                    appendLog("Nodo $code agregado$suffix", synced = !offline)
                    showSnackbar("$code agregado$suffix.")
                }
                .onFailure { err -> showSnackbar("Error al crear nodo: ${err.localizedMessage}") }
        }
    }

    fun updateNode(node: FiberNode) {
        val offline = _localState.value.effectiveOffline
        viewModelScope.launch {
            repository.updateNode(node, offline)
                .onSuccess {
                    val suffix = if (offline) " (offline)" else ""
                    appendLog("Nodo ${node.code} actualizado$suffix", synced = !offline)
                    showSnackbar("${node.code} actualizado$suffix.")
                }
                .onFailure { err -> showSnackbar("Error: ${err.localizedMessage}") }
        }
    }

    fun deleteNode(nodeId: String) {
        val offline = _localState.value.effectiveOffline
        val relatedCables = _localState.value.cables.filter { it.fromNodeId == nodeId || it.toNodeId == nodeId }
        viewModelScope.launch {
            relatedCables.forEach { repository.deleteCable(it.id, offline) }
            repository.deleteNode(nodeId, offline)
                .onSuccess {
                    _localState.update { it.copy(selectedNodeId = null) }
                    showSnackbar("Elemento eliminado.")
                }
                .onFailure { err -> showSnackbar("Error: ${err.localizedMessage}") }
        }
    }

    fun createCable(cable: FiberCable) {
        val offline = _localState.value.effectiveOffline
        viewModelScope.launch {
            repository.createCable(cable, offline)
                .onSuccess {
                    val suffix = if (offline) " (offline)" else ""
                    appendLog("Cable ${cable.code} (${"%.0f".format(cable.lengthMeters)}m)$suffix", synced = !offline)
                    showSnackbar("Cable ${cable.code} trazado (${"%.0f".format(cable.lengthMeters)} m)$suffix.")
                }
                .onFailure { err -> showSnackbar("Error: ${err.localizedMessage}") }
        }
    }

    fun updateCable(cable: FiberCable) {
        val offline = _localState.value.effectiveOffline
        viewModelScope.launch {
            repository.updateCable(cable, offline)
                .onSuccess { showSnackbar("Cable ${cable.code} actualizado.") }
                .onFailure { err -> showSnackbar("Error: ${err.localizedMessage}") }
        }
    }

    fun deleteCable(cableId: String) {
        val offline = _localState.value.effectiveOffline
        viewModelScope.launch {
            repository.deleteCable(cableId, offline)
                .onSuccess {
                    _localState.update { it.copy(selectedCableId = null) }
                    showSnackbar("Cable eliminado.")
                }
                .onFailure { err -> showSnackbar("Error: ${err.localizedMessage}") }
        }
    }

    fun createSplice(
        enclosureNodeId: String,
        inCableName: String,
        inStrand: Int,
        outCableName: String,
        outStrand: Int,
        spliceType: SpliceType,
        notes: String
    ) {
        val projectId = _localState.value.activeProject?.id ?: return
        val offline = _localState.value.effectiveOffline
        val splice = FiberSplice(
            projectId = projectId,
            enclosureNodeId = enclosureNodeId,
            inCableName = inCableName,
            inStrand = inStrand,
            outCableName = outCableName,
            outStrand = outStrand,
            spliceType = spliceType.name,
            lossDb = spliceType.defaultLossDb,
            notes = notes.takeIf { it.isNotBlank() }
        )
        viewModelScope.launch {
            repository.createSplice(splice, offline)
                .onSuccess {
                    val suffix = if (offline) " (offline)" else ""
                    showSnackbar("Empalme H$inStrand → H$outStrand guardado$suffix.")
                }
                .onFailure { err -> showSnackbar("Error: ${err.localizedMessage}") }
        }
    }

    fun deleteSplice(spliceId: String) {
        val offline = _localState.value.effectiveOffline
        viewModelScope.launch {
            repository.deleteSplice(spliceId, offline)
                .onSuccess { showSnackbar("Empalme eliminado.") }
                .onFailure { err -> showSnackbar("Error: ${err.localizedMessage}") }
        }
    }

    fun createTicket(
        title: String,
        category: TicketCategory,
        priority: TicketPriority,
        nodeCode: String?,
        description: String
    ) {
        val projectId = _localState.value.activeProject?.id ?: run {
            showSnackbar("Selecciona un proyecto antes de crear un ticket.")
            return
        }
        val offline = _localState.value.effectiveOffline
        val ticket = FieldTicket(
            projectId = projectId,
            title = title,
            category = category.name,
            priority = priority.name,
            status = TicketStatus.OPEN.name,
            nodeCode = nodeCode?.takeIf { it.isNotBlank() },
            description = description
        )
        viewModelScope.launch {
            repository.createTicket(ticket, offline)
                .onSuccess {
                    val suffix = if (offline) " (offline)" else ""
                    appendLog("Ticket '$title' creado$suffix", synced = !offline)
                    showSnackbar("Incidencia registrada$suffix.")
                }
                .onFailure { err -> showSnackbar("Error: ${err.localizedMessage}") }
        }
    }

    fun advanceTicket(ticket: FieldTicket) {
        val next = when (ticket.statusEnum) {
            TicketStatus.OPEN -> TicketStatus.IN_PROGRESS
            TicketStatus.IN_PROGRESS -> TicketStatus.RESOLVED
            TicketStatus.RESOLVED -> return
        }
        val offline = _localState.value.effectiveOffline
        viewModelScope.launch {
            repository.advanceTicketStatus(ticket.id, next, offline)
                .onSuccess { showSnackbar("Ticket marcado como ${next.label}.") }
                .onFailure { err -> showSnackbar("Error: ${err.localizedMessage}") }
        }
    }

    fun deleteTicket(ticketId: String) {
        val offline = _localState.value.effectiveOffline
        viewModelScope.launch {
            repository.deleteTicket(ticketId, offline)
                .onSuccess { showSnackbar("Ticket eliminado.") }
                .onFailure { err -> showSnackbar("Error: ${err.localizedMessage}") }
        }
    }

    companion object {
        fun provideFactory(context: Context): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContext = context.applicationContext
                FibermapsViewModel(
                    repository = FibermapsRepository(appContext),
                    connectivityMonitor = ConnectivityMonitor(appContext),
                    prefsStore = UserPrefsStore(appContext)
                )
            }
        }
    }
}
