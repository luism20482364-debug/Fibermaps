package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.*
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.FibermapsUiState
import com.example.viewmodel.FibermapsViewModel
import com.google.android.gms.location.LocationServices
import kotlin.math.*

@Composable
fun MapScreen(
    uiState: FibermapsUiState,
    viewModel: FibermapsViewModel,
    onOpenSpliceMatrix: (String) -> Unit,
    onNavigateToSync: () -> Unit
) {
    val context = LocalContext.current
    var showLayersSheet by remember { mutableStateOf(false) }
    var showProjectMenu by remember { mutableStateOf(false) }
    var showCreateProject by remember { mutableStateOf(false) }

    // Camera state: center lat/lng + pixels-per-degree zoom scale
    val projectCenterLat = uiState.activeProject?.centerLat ?: 19.4326
    val projectCenterLng = uiState.activeProject?.centerLng ?: -99.1332

    var camLat by remember(uiState.activeProject?.id) { mutableDoubleStateOf(projectCenterLat) }
    var camLng by remember(uiState.activeProject?.id) { mutableDoubleStateOf(projectCenterLng) }
    var zoomScale by remember(uiState.activeProject?.id) { mutableFloatStateOf(130_000f) } // px per degree

    @SuppressLint("MissingPermission")
    fun fetchRealGpsLocation() {
        val client = LocationServices.getFusedLocationProviderClient(context)
        client.lastLocation
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    viewModel.updateUserGps(loc.latitude, loc.longitude)
                    camLat = loc.latitude
                    camLng = loc.longitude
                    viewModel.showSnackbar(
                        "GPS centrado: ${"%.5f".format(loc.latitude)}, ${"%.5f".format(loc.longitude)}"
                    )
                } else {
                    viewModel.showSnackbar("No se obtuvo ubicación GPS reciente. Activa el GPS del dispositivo.")
                }
            }
            .addOnFailureListener {
                viewModel.showSnackbar("No se pudo leer la ubicación GPS.")
            }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            fetchRealGpsLocation()
        } else {
            viewModel.showSnackbar("Permiso de ubicación denegado.")
        }
    }

    val visibleNodes = remember(uiState.nodes, uiState.layers) {
        uiState.nodes.filter { n ->
            when (n.typeEnum) {
                NodeType.OLT -> uiState.layers.showOlt
                NodeType.POSTE -> uiState.layers.showPostes
                NodeType.CTO -> uiState.layers.showCto
                NodeType.CEO -> uiState.layers.showCeo
                NodeType.CLIENT -> uiState.layers.showClients
            }
        }
    }
    val nodeMap = remember(uiState.nodes) { uiState.nodes.associateBy { it.id } }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(mapBackgroundColor(uiState.mapStyle))
    ) {
        val cosLat = cos(Math.toRadians(camLat)).coerceAtLeast(0.2)

        // Interactive GIS Canvas
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .testTag("ftth_map_canvas")
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextZoom = (zoomScale * zoom).coerceIn(18_000f, 1_500_000f)
                        val cLat = cos(Math.toRadians(camLat)).coerceAtLeast(0.2)
                        camLng -= (pan.x / (nextZoom * cLat))
                        camLat += (pan.y / nextZoom)
                        zoomScale = nextZoom
                    }
                }
                .pointerInput(
                    uiState.activeTool,
                    visibleNodes,
                    uiState.cables,
                    uiState.layers.showCables,
                    uiState.activeProject?.id
                ) {
                    detectTapGestures(
                        onDoubleTap = {
                            zoomScale = (zoomScale * 1.6f).coerceAtMost(1_500_000f)
                        },
                        onTap = { tap ->
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            val cLat = cos(Math.toRadians(camLat)).coerceAtLeast(0.2)

                            fun toScreen(lat: Double, lng: Double): Offset = Offset(
                                x = w / 2f + ((lng - camLng) * zoomScale * cLat).toFloat(),
                                y = h / 2f - ((lat - camLat) * zoomScale).toFloat()
                            )

                            val tapLat = camLat - ((tap.y - h / 2f) / zoomScale)
                            val tapLng = camLng + ((tap.x - w / 2f) / (zoomScale * cLat))

                            // Check nearest node hit (52px radius for comfortable finger tap)
                            val hitNode = visibleNodes.minByOrNull { n ->
                                hypot(
                                    (toScreen(n.lat, n.lng).x - tap.x).toDouble(),
                                    (toScreen(n.lat, n.lng).y - tap.y).toDouble()
                                )
                            }?.takeIf { n ->
                                val s = toScreen(n.lat, n.lng)
                                hypot((s.x - tap.x).toDouble(), (s.y - tap.y).toDouble()) <= 56.0
                            }

                            when (uiState.activeTool) {
                                MapToolMode.SELECT -> {
                                    if (hitNode != null) {
                                        viewModel.selectNode(hitNode.id)
                                    } else if (uiState.layers.showCables) {
                                        val hitCable = uiState.cables.firstOrNull { c ->
                                            val f = nodeMap[c.fromNodeId] ?: return@firstOrNull false
                                            val t = nodeMap[c.toNodeId] ?: return@firstOrNull false
                                            pointToSegmentDist(
                                                tap,
                                                toScreen(f.lat, f.lng),
                                                toScreen(t.lat, t.lng)
                                            ) <= 32f
                                        }
                                        if (hitCable != null) viewModel.selectCable(hitCable.id)
                                        else {
                                            viewModel.selectNode(null)
                                            viewModel.selectCable(null)
                                        }
                                    }
                                }
                                MapToolMode.ADD_OLT -> viewModel.quickPlaceNode(NodeType.OLT, tapLat, tapLng)
                                MapToolMode.ADD_POSTE -> viewModel.quickPlaceNode(NodeType.POSTE, tapLat, tapLng)
                                MapToolMode.ADD_CTO -> viewModel.quickPlaceNode(NodeType.CTO, tapLat, tapLng)
                                MapToolMode.ADD_CEO -> viewModel.quickPlaceNode(NodeType.CEO, tapLat, tapLng)
                                MapToolMode.ADD_CLIENT -> viewModel.quickPlaceNode(NodeType.CLIENT, tapLat, tapLng)
                                MapToolMode.DRAW_CABLE -> {
                                    if (hitNode != null) {
                                        viewModel.handleCableNodeTap(hitNode)
                                    } else {
                                        viewModel.showSnackbar("Toca un nodo existente para iniciar o terminar el cable.")
                                    }
                                }
                                MapToolMode.FEASIBILITY -> {
                                    viewModel.runFeasibilityAt(tapLat, tapLng, 250.0)
                                }
                            }
                        }
                    )
                }
        ) {
            val w = size.width
            val h = size.height

            fun toScreen(lat: Double, lng: Double): Offset = Offset(
                x = w / 2f + ((lng - camLng) * zoomScale * cosLat).toFloat(),
                y = h / 2f - ((lat - camLat) * zoomScale).toFloat()
            )

            // 1. Cartographic Grid & Urban Street Pattern
            drawTacticalMapGrid(uiState.mapStyle, camLat, camLng, zoomScale, cosLat)

            // 2. CTO Coverage / Drop Radius Halos (~180m)
            if (uiState.layers.showCoverage) {
                val radiusPx = ((180.0 / 111_320.0) * zoomScale).toFloat()
                visibleNodes.filter { it.typeEnum == NodeType.CTO }.forEach { cto ->
                    val center = toScreen(cto.lat, cto.lng)
                    val color = when {
                        cto.statusEnum == ElementStatus.FAULT -> OpticalCrimson
                        cto.freePorts == 0 -> OpticalAmber
                        else -> OpticalEmerald
                    }
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(color.copy(alpha = 0.14f), Color.Transparent),
                            center = center,
                            radius = radiusPx.coerceAtLeast(18f)
                        ),
                        radius = radiusPx.coerceAtLeast(18f),
                        center = center
                    )
                    drawCircle(
                        color = color.copy(alpha = 0.28f),
                        radius = radiusPx.coerceAtLeast(18f),
                        center = center,
                        style = Stroke(
                            width = 1.5f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
                        )
                    )
                }
            }

            // 3. Fiber Cables
            if (uiState.layers.showCables) {
                uiState.cables.forEach { cable ->
                    val from = nodeMap[cable.fromNodeId] ?: return@forEach
                    val to = nodeMap[cable.toNodeId] ?: return@forEach
                    val p1 = toScreen(from.lat, from.lng)
                    val p2 = toScreen(to.lat, to.lng)
                    val isSelected = cable.id == uiState.selectedCableId
                    val isPending = cable.id in uiState.pendingCableIds

                    val baseColor = when {
                        cable.statusEnum == ElementStatus.FAULT -> OpticalCrimson
                        cable.statusEnum == ElementStatus.MAINTENANCE -> OpticalAmber
                        else -> when (cable.typeEnum) {
                            CableType.BACKBONE -> OpticalPink
                            CableType.FEEDER -> OpticalBlue
                            CableType.DISTRIBUTION -> FiberCyan
                            CableType.DROP -> OpticalEmerald
                        }
                    }
                    val strokeW = when (cable.typeEnum) {
                        CableType.BACKBONE -> 9f
                        CableType.FEEDER -> 7f
                        CableType.DISTRIBUTION -> 5f
                        CableType.DROP -> 3f
                    } + if (isSelected) 4f else 0f

                    val dash = if (cable.statusEnum == ElementStatus.PLANNED) {
                        PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
                    } else null

                    // Glow for active optical backbone/feeder or selected cable
                    if (isSelected || cable.typeEnum == CableType.FEEDER || cable.typeEnum == CableType.BACKBONE || cable.statusEnum == ElementStatus.FAULT) {
                        drawLine(
                            color = baseColor.copy(alpha = if (isSelected) 0.45f else 0.22f),
                            start = p1,
                            end = p2,
                            strokeWidth = strokeW * 2.4f,
                            cap = StrokeCap.Round
                        )
                    }

                    drawLine(
                        color = if (isPending) OpticalAmber else baseColor,
                        start = p1,
                        end = p2,
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round,
                        pathEffect = dash
                    )

                    // Slack reserve coil symbol at midpoint
                    val mid = Offset((p1.x + p2.x) / 2f, (p1.y + p2.y) / 2f)
                    if (uiState.layers.showReserves && cable.reserveMeters >= 15.0) {
                        drawCircle(
                            color = mapBackgroundColor(uiState.mapStyle),
                            radius = 9f,
                            center = mid
                        )
                        drawCircle(
                            color = baseColor,
                            radius = 9f,
                            center = mid,
                            style = Stroke(width = 2.5f)
                        )
                    }

                    if (uiState.layers.showLabels && zoomScale >= 85_000f) {
                        drawCanvasText(
                            text = "${cable.fiberCount}F · ${"%.0f".format(cable.lengthMeters)}m",
                            pos = Offset(mid.x, mid.y - 14f),
                            color = if (uiState.mapStyle == MapStyleMode.LIGHT_CAD) 0xFF1E293B.toInt() else 0xFFCBD5E1.toInt(),
                            textSizePx = 22f
                        )
                    }
                }
            }

            // 4. Feasibility Radar Ring & Candidate Lines
            uiState.feasibilityResult?.let { feas ->
                val target = toScreen(feas.targetLat, feas.targetLng)
                val rPx = ((feas.radiusMeters / 111_320.0) * zoomScale).toFloat()
                val ringColor = if (feas.approved) OpticalEmerald else OpticalCrimson
                drawCircle(
                    color = ringColor.copy(alpha = 0.14f),
                    radius = rPx,
                    center = target
                )
                drawCircle(
                    color = ringColor,
                    radius = rPx,
                    center = target,
                    style = Stroke(width = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
                )
                feas.candidates.take(3).forEach { cand ->
                    val cPos = toScreen(cand.node.lat, cand.node.lng)
                    drawLine(
                        color = if (cand.feasible) OpticalEmerald else OpticalAmber,
                        start = target,
                        end = cPos,
                        strokeWidth = 3.5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                    )
                }
                drawCircle(color = ringColor, radius = 12f, center = target)
                drawCircle(color = Color.White, radius = 5f, center = target)
            }

            // 5. Real User GPS Marker
            if (uiState.userGpsLat != null && uiState.userGpsLng != null) {
                val uPos = toScreen(uiState.userGpsLat, uiState.userGpsLng)
                drawCircle(color = OpticalBlue.copy(alpha = 0.25f), radius = 28f, center = uPos)
                drawCircle(color = Color.White, radius = 11f, center = uPos)
                drawCircle(color = OpticalBlue, radius = 8f, center = uPos)
            }

            // 6. Network Nodes (distinct FTTH GIS symbols)
            visibleNodes.forEach { node ->
                val p = toScreen(node.lat, node.lng)
                val isSelected = node.id == uiState.selectedNodeId || node.id == uiState.cableStartNodeId
                val isPending = node.id in uiState.pendingNodeIds
                drawFiberNodeSymbol(
                    node = node,
                    center = p,
                    isSelected = isSelected,
                    isPending = isPending,
                    showLabels = uiState.layers.showLabels,
                    lightMode = uiState.mapStyle == MapStyleMode.LIGHT_CAD
                )
            }
        }

        // --- TOP FLOATING BAR (Project Switcher + Live Sync/Offline Pill + Map Actions) ---
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Project Switcher Pill
                Box(modifier = Modifier.weight(1f)) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        tonalElevation = 6.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { showProjectMenu = true }
                            .testTag("project_selector_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Hub,
                                contentDescription = null,
                                tint = FiberCyan,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = uiState.activeProject?.name ?: "Sin proyecto",
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${uiState.nodes.size} nodos · ${"%.2f".format(uiState.totalFiberKm)} km",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.ExpandMore,
                                contentDescription = "Cambiar proyecto",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showProjectMenu,
                        onDismissRequest = { showProjectMenu = false }
                    ) {
                        uiState.projects.forEach { proj ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = proj.name,
                                        fontWeight = if (proj.id == uiState.activeProject?.id) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (proj.id == uiState.activeProject?.id) Icons.Rounded.CheckCircle else Icons.Rounded.FolderOpen,
                                        contentDescription = null,
                                        tint = if (proj.id == uiState.activeProject?.id) FiberCyan else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                onClick = {
                                    viewModel.selectProject(proj.id)
                                    showProjectMenu = false
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Nuevo proyecto FTTH") },
                            leadingIcon = { Icon(Icons.Rounded.Add, null, tint = FiberCyan) },
                            onClick = {
                                showProjectMenu = false
                                showCreateProject = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Cargar red de ejemplo") },
                            leadingIcon = { Icon(Icons.Rounded.AutoFixHigh, null, tint = OpticalEmerald) },
                            onClick = {
                                showProjectMenu = false
                                viewModel.seedDemoNetwork()
                            }
                        )
                    }
                }

                // Live Sync / Offline Status Pill
                val syncColor = when {
                    uiState.isSyncing -> FiberCyan
                    uiState.effectiveOffline -> OpticalAmber
                    uiState.totalPendingWrites > 0 -> OpticalAmber
                    else -> OpticalEmerald
                }
                val syncLabel = when {
                    uiState.isSyncing -> "Sync…"
                    uiState.manualOfflineMode -> "Offline"
                    !uiState.hasInternet -> "Sin red"
                    uiState.totalPendingWrites > 0 -> "${uiState.totalPendingWrites} pend."
                    else -> "En vivo"
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    modifier = Modifier
                        .border(1.dp, syncColor.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onNavigateToSync() }
                        .testTag("map_sync_pill")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(syncColor)
                        )
                        Text(
                            text = syncLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = syncColor,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Active Tool Guidance Chip (if placing/drawing/feasibility)
            if (uiState.activeTool != MapToolMode.SELECT) {
                val hint = when (uiState.activeTool) {
                    MapToolMode.DRAW_CABLE ->
                        if (uiState.cableStartNodeId == null) "Modo Cable: toca el nodo origen"
                        else "Origen fijado · toca el nodo destino"
                    MapToolMode.FEASIBILITY -> "Viabilidad FTTH: toca cualquier punto del mapa (radio 250m)"
                    else -> "Toca el mapa para colocar ${uiState.activeTool.label}"
                }
                Surface(
                    shape = CircleShape,
                    color = FiberCyan.copy(alpha = 0.16f),
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .border(1.dp, FiberCyan.copy(alpha = 0.6f), CircleShape)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = hint,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (uiState.mapStyle == MapStyleMode.LIGHT_CAD) BlueprintPrimary else FiberCyan
                        )
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancelar herramienta",
                            tint = if (uiState.mapStyle == MapStyleMode.LIGHT_CAD) BlueprintPrimary else FiberCyan,
                            modifier = Modifier
                                .size(16.dp)
                                .clickable { viewModel.setActiveTool(MapToolMode.SELECT) }
                        )
                    }
                }
            }
        }

        // --- RIGHT FLOATING MAP CONTROLS ---
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MapControlIconButton(
                icon = Icons.Rounded.Layers,
                contentDescription = "Capas del mapa",
                tag = "map_layers_button"
            ) { showLayersSheet = true }

            MapControlIconButton(
                icon = Icons.Rounded.Map,
                contentDescription = "Cambiar estilo de mapa",
                tag = "map_style_button"
            ) {
                val styles = MapStyleMode.entries
                val next = styles[(styles.indexOf(uiState.mapStyle) + 1) % styles.size]
                viewModel.setMapStyle(next)
                viewModel.showSnackbar("Estilo: ${next.label}")
            }

            MapControlIconButton(
                icon = Icons.Rounded.Add,
                contentDescription = "Acercar",
                tag = "map_zoom_in"
            ) { zoomScale = (zoomScale * 1.35f).coerceAtMost(1_500_000f) }

            MapControlIconButton(
                icon = Icons.Rounded.Remove,
                contentDescription = "Alejar",
                tag = "map_zoom_out"
            ) { zoomScale = (zoomScale / 1.35f).coerceAtLeast(18_000f) }

            MapControlIconButton(
                icon = Icons.Rounded.CenterFocusStrong,
                contentDescription = "Centrar proyecto",
                tag = "map_recenter"
            ) {
                camLat = projectCenterLat
                camLng = projectCenterLng
                zoomScale = 130_000f
            }

            MapControlIconButton(
                icon = Icons.Rounded.MyLocation,
                contentDescription = "Mi ubicación GPS",
                tint = OpticalBlue,
                tag = "map_gps_button"
            ) {
                val fineGranted = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                if (fineGranted) {
                    fetchRealGpsLocation()
                } else {
                    locationPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                }
            }
        }

        // --- BOTTOM AREA: Coordinates HUD + Feasibility Card + Tool Palette ---
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            uiState.feasibilityResult?.let { res ->
                FeasibilityResultCard(
                    result = res,
                    onDismiss = { viewModel.clearFeasibility() },
                    onInstallClientHere = {
                        viewModel.quickPlaceNode(NodeType.CLIENT, res.targetLat, res.targetLng)
                        viewModel.clearFeasibility()
                    }
                )
            }

            // Coordinate & Quick Offline Toggle HUD
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f)
                ) {
                    Text(
                        text = "${"%.5f".format(camLat)}, ${"%.5f".format(camLng)} · ${uiState.mapStyle.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (uiState.manualOfflineMode) OpticalAmberContainer else MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { viewModel.toggleManualOffline(!uiState.manualOfflineMode) }
                        .testTag("map_quick_offline_toggle")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (uiState.manualOfflineMode) Icons.Rounded.WifiOff else Icons.Rounded.CloudDone,
                            contentDescription = "Alternar modo offline",
                            tint = if (uiState.manualOfflineMode) OpticalAmber else OpticalEmerald,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (uiState.manualOfflineMode) "Offline ON" else "Auto-Sync",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (uiState.manualOfflineMode) OpticalAmber else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // OZmap-style Field Tool Bar
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                tonalElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ToolChip(MapToolMode.SELECT, Icons.Rounded.NearMe, uiState.activeTool, viewModel::setActiveTool)
                    ToolChip(MapToolMode.ADD_OLT, Icons.Rounded.Dns, uiState.activeTool, viewModel::setActiveTool)
                    ToolChip(MapToolMode.ADD_CEO, Icons.Rounded.AccountTree, uiState.activeTool, viewModel::setActiveTool)
                    ToolChip(MapToolMode.ADD_CTO, Icons.Rounded.Router, uiState.activeTool, viewModel::setActiveTool)
                    ToolChip(MapToolMode.ADD_POSTE, Icons.Rounded.CellTower, uiState.activeTool, viewModel::setActiveTool)
                    ToolChip(MapToolMode.ADD_CLIENT, Icons.Rounded.Home, uiState.activeTool, viewModel::setActiveTool)
                    ToolChip(MapToolMode.DRAW_CABLE, Icons.Rounded.Timeline, uiState.activeTool, viewModel::setActiveTool)
                    ToolChip(MapToolMode.FEASIBILITY, Icons.Rounded.Radar, uiState.activeTool, viewModel::setActiveTool)
                }
            }
        }

        // --- EMPTY STATE OVERLAY WHEN NO PROJECTS EXIST ---
        if (!uiState.isLoading && uiState.projects.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SlateNight950.copy(alpha = 0.65f))
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .border(1.dp, FiberCyan.copy(alpha = 0.4f), RoundedCornerShape(24.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Hub,
                            contentDescription = null,
                            tint = FiberCyan,
                            modifier = Modifier.size(48.dp)
                        )
                        Text(
                            text = "Bienvenido a Fibermaps",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = "Crea tu primer proyecto FTTH o carga una red de ejemplo con OLT, cajas CEO/CTO, cables, empalmes TIA-598 y clientes.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = { showCreateProject = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("empty_create_project_button")
                        ) {
                            Icon(Icons.Rounded.Add, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Crear proyecto nuevo")
                        }
                        OutlinedButton(
                            onClick = { viewModel.seedDemoNetwork() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("empty_seed_demo_button")
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, null, tint = OpticalEmerald)
                            Spacer(Modifier.width(8.dp))
                            Text("Cargar red FTTH de ejemplo")
                        }
                    }
                }
            }
        }
    }

    // --- Inspector Bottom Sheets & Dialogs ---
    uiState.selectedNode?.let { node ->
        NodeInspectorSheet(
            node = node,
            isPendingSync = node.id in uiState.pendingNodeIds,
            onDismiss = { viewModel.selectNode(null) },
            onSave = { updated ->
                viewModel.updateNode(updated)
                viewModel.selectNode(null)
            },
            onDelete = { viewModel.deleteNode(node.id) },
            onOpenSplices = {
                viewModel.selectNode(null)
                onOpenSpliceMatrix(node.id)
            },
            onCreateTicket = {
                viewModel.createTicket(
                    title = "Revisión en ${node.code}",
                    category = if (node.statusEnum == ElementStatus.FAULT) TicketCategory.FIBER_CUT else TicketCategory.MAINTENANCE,
                    priority = if (node.statusEnum == ElementStatus.FAULT) TicketPriority.CRITICAL else TicketPriority.MEDIUM,
                    nodeCode = node.code,
                    description = "Ticket abierto desde el mapa para ${node.name} (${node.powerDbm} dBm)."
                )
                viewModel.selectNode(null)
            }
        )
    }

    uiState.selectedCable?.let { cable ->
        CableInspectorSheet(
            cable = cable,
            isPendingSync = cable.id in uiState.pendingCableIds,
            onDismiss = { viewModel.selectCable(null) },
            onSave = { updated ->
                viewModel.updateCable(updated)
                viewModel.selectCable(null)
            },
            onDelete = { viewModel.deleteCable(cable.id) }
        )
    }

    if (showLayersSheet) {
        LayersDialog(
            layers = uiState.layers,
            onUpdate = viewModel::updateLayers,
            onDismiss = { showLayersSheet = false }
        )
    }

    if (showCreateProject) {
        CreateProjectDialog(
            onDismiss = { showCreateProject = false },
            onCreate = { name, city, desc ->
                viewModel.createProject(name, city, desc)
                showCreateProject = false
            }
        )
    }
}

@Composable
private fun MapControlIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        tonalElevation = 4.dp,
        modifier = Modifier
            .size(48.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(imageVector = icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun ToolChip(
    mode: MapToolMode,
    icon: ImageVector,
    activeMode: MapToolMode,
    onSelect: (MapToolMode) -> Unit
) {
    val selected = mode == activeMode
    val bg = if (selected) FiberCyan else Color.Transparent
    val fg = if (selected) SlateNight950 else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable { onSelect(mode) }
            .padding(horizontal = 12.dp)
            .testTag("tool_${mode.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(imageVector = icon, contentDescription = mode.label, tint = fg, modifier = Modifier.size(18.dp))
        Text(
            text = mode.label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

private fun mapBackgroundColor(style: MapStyleMode): Color = when (style) {
    MapStyleMode.DARK_NOC -> SlateNight950
    MapStyleMode.TOPO -> Color(0xFF0F1F1D)
    MapStyleMode.LIGHT_CAD -> Color(0xFFEEF3FA)
}

private fun DrawScope.drawTacticalMapGrid(
    style: MapStyleMode,
    camLat: Double,
    camLng: Double,
    zoomScale: Float,
    cosLat: Double
) {
    val gridStepDeg = when {
        zoomScale > 300_000f -> 0.0005
        zoomScale > 90_000f -> 0.001
        zoomScale > 35_000f -> 0.0025
        else -> 0.005
    }
    val minorColor = when (style) {
        MapStyleMode.DARK_NOC -> Color(0xFF152238)
        MapStyleMode.TOPO -> Color(0xFF1B332F)
        MapStyleMode.LIGHT_CAD -> Color(0xFFD5DFEC)
    }
    val majorColor = when (style) {
        MapStyleMode.DARK_NOC -> Color(0xFF1E3252)
        MapStyleMode.TOPO -> Color(0xFF284B44)
        MapStyleMode.LIGHT_CAD -> Color(0xFFB5C4D8)
    }

    val halfLngSpan = (size.width / 2f) / (zoomScale * cosLat)
    val halfLatSpan = (size.height / 2f) / zoomScale

    val startLng = floor((camLng - halfLngSpan) / gridStepDeg) * gridStepDeg
    val endLng = camLng + halfLngSpan
    var lng = startLng
    var colIdx = 0
    while (lng <= endLng && colIdx < 80) {
        val x = size.width / 2f + ((lng - camLng) * zoomScale * cosLat).toFloat()
        val isMajor = (round(lng / gridStepDeg).toLong() % 4L) == 0L
        drawLine(
            color = if (isMajor) majorColor else minorColor,
            start = Offset(x, 0f),
            end = Offset(x, size.height),
            strokeWidth = if (isMajor) 2.2f else 1f
        )
        lng += gridStepDeg
        colIdx++
    }

    val startLat = floor((camLat - halfLatSpan) / gridStepDeg) * gridStepDeg
    val endLat = camLat + halfLatSpan
    var lat = startLat
    var rowIdx = 0
    while (lat <= endLat && rowIdx < 80) {
        val y = size.height / 2f - ((lat - camLat) * zoomScale).toFloat()
        val isMajor = (round(lat / gridStepDeg).toLong() % 4L) == 0L
        drawLine(
            color = if (isMajor) majorColor else minorColor,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = if (isMajor) 2.2f else 1f
        )
        lat += gridStepDeg
        rowIdx++
    }
}

private fun DrawScope.drawFiberNodeSymbol(
    node: FiberNode,
    center: Offset,
    isSelected: Boolean,
    isPending: Boolean,
    showLabels: Boolean,
    lightMode: Boolean
) {
    val statusColor = when (node.statusEnum) {
        ElementStatus.ACTIVE -> when (node.typeEnum) {
            NodeType.OLT -> FiberCyan
            NodeType.CEO -> OpticalPurple
            NodeType.CTO -> if (node.freePorts == 0) OpticalAmber else OpticalEmerald
            NodeType.POSTE -> Color(0xFF94A3B8)
            NodeType.CLIENT -> OpticalBlue
        }
        ElementStatus.PLANNED -> Color(0xFF60A5FA)
        ElementStatus.MAINTENANCE -> OpticalAmber
        ElementStatus.FAULT -> OpticalCrimson
    }

    if (isSelected) {
        drawCircle(color = FiberCyan.copy(alpha = 0.28f), radius = 34f, center = center)
        drawCircle(color = FiberCyan, radius = 29f, center = center, style = Stroke(width = 3f))
    }
    if (isPending) {
        drawCircle(
            color = OpticalAmber,
            radius = 25f,
            center = center,
            style = Stroke(width = 2.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)))
        )
    }

    when (node.typeEnum) {
        NodeType.OLT -> {
            // Bold hexagon for POP / OLT
            val path = Path()
            val r = 22f
            for (i in 0..5) {
                val angle = Math.toRadians(60.0 * i - 30.0)
                val x = center.x + (r * cos(angle)).toFloat()
                val y = center.y + (r * sin(angle)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, color = statusColor)
            drawPath(path, color = Color.White, style = Stroke(width = 3f))
        }
        NodeType.CEO -> {
            // Rounded horizontal splice dome box
            drawRoundRect(
                color = statusColor,
                topLeft = Offset(center.x - 19f, center.y - 13f),
                size = Size(38f, 26f),
                cornerRadius = CornerRadius(10f, 10f)
            )
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(center.x - 19f, center.y - 13f),
                size = Size(38f, 26f),
                cornerRadius = CornerRadius(10f, 10f),
                style = Stroke(width = 2.5f)
            )
        }
        NodeType.CTO -> {
            // Square NAP box
            drawRoundRect(
                color = statusColor,
                topLeft = Offset(center.x - 16f, center.y - 16f),
                size = Size(32f, 32f),
                cornerRadius = CornerRadius(6f, 6f)
            )
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(center.x - 16f, center.y - 16f),
                size = Size(32f, 32f),
                cornerRadius = CornerRadius(6f, 6f),
                style = Stroke(width = 2.5f)
            )
        }
        NodeType.POSTE -> {
            drawCircle(color = statusColor, radius = 10f, center = center)
            drawCircle(color = Color.White, radius = 4f, center = center)
        }
        NodeType.CLIENT -> {
            // Diamond ONT marker
            val r = 12f
            val path = Path().apply {
                moveTo(center.x, center.y - r)
                lineTo(center.x + r, center.y)
                lineTo(center.x, center.y + r)
                lineTo(center.x - r, center.y)
                close()
            }
            drawPath(path, color = statusColor)
            drawPath(path, color = Color.White, style = Stroke(width = 2f))
        }
    }

    if (showLabels) {
        val label = if (node.typeEnum == NodeType.CTO) "${node.code} (${node.usedPorts}/${node.totalPorts})" else node.code
        val textColor = if (lightMode) 0xFF0E1A2B.toInt() else 0xFFEAF2FF.toInt()
        drawCanvasText(
            text = label,
            pos = Offset(center.x, center.y + if (node.typeEnum == NodeType.POSTE) 28f else 38f),
            color = textColor,
            textSizePx = if (node.typeEnum == NodeType.OLT) 26f else 22f
        )
    }
}

private fun DrawScope.drawCanvasText(
    text: String,
    pos: Offset,
    color: Int,
    textSizePx: Float
) {
    val paint = android.graphics.Paint().apply {
        isAntiAlias = true
        this.color = color
        textSize = textSizePx
        textAlign = android.graphics.Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        setShadowLayer(4f, 0f, 1f, 0xCC000000.toInt())
    }
    drawContext.canvas.nativeCanvas.drawText(text, pos.x, pos.y, paint)
}

private fun pointToSegmentDist(p: Offset, a: Offset, b: Offset): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val lenSq = dx * dx + dy * dy
    if (lenSq == 0f) return hypot((p.x - a.x).toDouble(), (p.y - a.y).toDouble()).toFloat()
    val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
    val projX = a.x + t * dx
    val projY = a.y + t * dy
    return hypot((p.x - projX).toDouble(), (p.y - projY).toDouble()).toFloat()
}
