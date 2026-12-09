package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.*
import com.example.ui.theme.*
import com.example.viewmodel.FibermapsUiState
import com.example.viewmodel.FibermapsViewModel

@Composable
fun NetworkScreen(
    uiState: FibermapsUiState,
    viewModel: FibermapsViewModel,
    initialSubTab: Int = 0,
    onJumpToMapNode: (String) -> Unit
) {
    var subTab by remember(initialSubTab) { mutableIntStateOf(initialSubTab) }
    val tabs = listOf("Inventario", "Empalmes", "Óptica & Tickets")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        // Header + KPI strip
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Gestión de Red", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        text = uiState.activeProject?.name ?: "Selecciona un proyecto",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (uiState.totalPendingWrites > 0) {
                    AssistChip(
                        onClick = { viewModel.forceSyncNow() },
                        label = { Text("${uiState.totalPendingWrites} offline") },
                        leadingIcon = { Icon(Icons.Rounded.CloudOff, null, tint = OpticalAmber, modifier = Modifier.size(16.dp)) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MiniKpiCard("Fibra", "${"%.2f".format(uiState.totalFiberKm)} km", FiberCyan, Modifier.weight(1f))
                MiniKpiCard("Puertos CTO", "${uiState.usedCtoPorts}/${uiState.totalCtoPorts}", OpticalEmerald, Modifier.weight(1f))
                MiniKpiCard("Fallas", "${uiState.faultCount}", if (uiState.faultCount > 0) OpticalCrimson else OpticalEmerald, Modifier.weight(0.8f))
            }

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                tabs.forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = subTab == idx,
                        onClick = { subTab = idx },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = tabs.size),
                        modifier = Modifier.testTag("network_subtab_$idx")
                    ) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        when (subTab) {
            0 -> InventorySubTab(uiState, onJumpToMapNode)
            1 -> SpliceMatrixSubTab(uiState, viewModel)
            2 -> OpticsAndTicketsSubTab(uiState, viewModel)
        }
    }
}

@Composable
private fun MiniKpiCard(title: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(2.dp))
            Text(value, style = MaterialTheme.typography.titleMedium, color = accent, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun InventorySubTab(
    uiState: FibermapsUiState,
    onJumpToMapNode: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("ALL") }

    val filteredNodes = remember(uiState.nodes, query, filter) {
        uiState.nodes.filter { n ->
            val matchType = filter == "ALL" || filter == n.nodeType
            val matchQ = query.isBlank() ||
                n.code.contains(query, ignoreCase = true) ||
                n.name.contains(query, ignoreCase = true)
            matchType && matchQ
        }
    }
    val showCables = filter == "ALL" || filter == "CABLES"
    val filteredCables = remember(uiState.cables, query, showCables) {
        if (!showCables) emptyList()
        else uiState.cables.filter { c ->
            query.isBlank() || c.code.contains(query, true) || c.name.contains(query, true)
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Buscar código, CTO, cable o cliente…") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().testTag("inventory_search_input")
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("ALL" to "Todos", "OLT" to "OLT", "CEO" to "CEO", "CTO" to "CTO", "POSTE" to "Postes", "CLIENT" to "Clientes", "CABLES" to "Cables")
                    .forEach { (key, label) ->
                        FilterChip(
                            selected = filter == key,
                            onClick = { filter = key },
                            label = { Text(label) }
                        )
                    }
            }
        }

        if (filteredNodes.isEmpty() && filteredCables.isEmpty()) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No hay elementos que coincidan.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        items(filteredNodes, key = { "n_${it.id}" }) { node ->
            val pending = node.id in uiState.pendingNodeIds
            val statusColor = when (node.statusEnum) {
                ElementStatus.ACTIVE -> OpticalEmerald
                ElementStatus.PLANNED -> OpticalBlue
                ElementStatus.MAINTENANCE -> OpticalAmber
                ElementStatus.FAULT -> OpticalCrimson
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onJumpToMapNode(node.id) }
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(statusColor))
                            Text(node.code, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("· ${node.typeEnum.shortLabel}", style = MaterialTheme.typography.labelSmall, color = FiberCyan)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (pending) {
                                Icon(Icons.Rounded.CloudOff, contentDescription = "Pendiente", tint = OpticalAmber, modifier = Modifier.size(16.dp))
                            }
                            Text(
                                text = if (node.typeEnum != NodeType.POSTE) "${"%.1f".format(node.powerDbm)} dBm" else node.statusEnum.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (node.powerDbm <= -26.0 && node.typeEnum != NodeType.POSTE) OpticalCrimson else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(node.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (node.totalPorts > 0 && (node.typeEnum == NodeType.CTO || node.typeEnum == NodeType.CEO || node.typeEnum == NodeType.OLT)) {
                        val ratio = (node.usedPorts.toFloat() / node.totalPorts.coerceAtLeast(1)).coerceIn(0f, 1f)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            LinearProgressIndicator(
                                progress = { ratio },
                                color = when {
                                    ratio >= 0.95f -> OpticalCrimson
                                    ratio >= 0.75f -> OpticalAmber
                                    else -> OpticalEmerald
                                },
                                modifier = Modifier.weight(1f).height(6.dp).clip(CircleShape)
                            )
                            Text("${node.usedPorts}/${node.totalPorts} pts", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        items(filteredCables, key = { "c_${it.id}" }) { cable ->
            val pending = cable.id in uiState.pendingCableIds
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.Timeline, null, tint = FiberCyan, modifier = Modifier.size(18.dp))
                            Text(cable.code, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text("(${cable.fiberCount}F)", style = MaterialTheme.typography.labelSmall, color = OpticalBlue)
                            if (pending) Icon(Icons.Rounded.CloudOff, null, tint = OpticalAmber, modifier = Modifier.size(14.dp))
                        }
                        Text(cable.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${"%.0f".format(cable.totalMeters)} m", style = MaterialTheme.typography.titleSmall)
                        Text("${"%.2f".format(cable.estimatedLossDb)} dB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun SpliceMatrixSubTab(
    uiState: FibermapsUiState,
    viewModel: FibermapsViewModel
) {
    val enclosures = remember(uiState.nodes) {
        uiState.nodes.filter { it.typeEnum == NodeType.CEO || it.typeEnum == NodeType.CTO }
    }
    val activeEnclosure = enclosures.firstOrNull { it.id == uiState.spliceEnclosureNodeId } ?: enclosures.firstOrNull()
    val enclosureSplices = remember(uiState.splices, activeEnclosure?.id) {
        if (activeEnclosure == null) emptyList()
        else uiState.splices.filter { it.enclosureNodeId == activeEnclosure.id }
    }

    var showAddSplice by remember { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Enclosure selector
        item {
            if (enclosures.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                ) {
                    Text(
                        text = "Agrega una caja CTO o CEO en el mapa para gestionar sus empalmes TIA-598.",
                        modifier = Modifier.padding(20.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Text("Caja seleccionada", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    enclosures.forEach { enc ->
                        FilterChip(
                            selected = enc.id == activeEnclosure?.id,
                            onClick = { viewModel.setSpliceEnclosure(enc.id) },
                            label = { Text("${enc.code} (${enc.typeEnum.shortLabel})") }
                        )
                    }
                }
            }
        }

        // TIA-598-C visual 12-color reference legend
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Código de colores TIA-598-C (12 hilos)", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Tia598Colors.forEachIndexed { idx, (name, color) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(color)
                                        .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${idx + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (name in listOf("Blanco", "Amarillo", "Agua")) Color.Black else Color.White
                                    )
                                }
                                Text(name.take(3), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }

        if (activeEnclosure != null) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Bandeja ${activeEnclosure.code} (${enclosureSplices.size} fusiones)",
                        style = MaterialTheme.typography.titleMedium
                    )
                    FilledTonalButton(
                        onClick = { showAddSplice = true },
                        modifier = Modifier.testTag("add_splice_button")
                    ) {
                        Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Fusionar")
                    }
                }
            }

            if (enclosureSplices.isEmpty()) {
                item {
                    Text(
                        text = "Sin empalmes registrados en ${activeEnclosure.code}. Toca 'Fusionar' para añadir uno.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }

            items(enclosureSplices, key = { it.id }) { spl ->
                val inColor = Tia598Colors[(spl.inStrand - 1).coerceAtLeast(0) % 12]
                val outColor = Tia598Colors[(spl.outStrand - 1).coerceAtLeast(0) % 12]
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                            Box(Modifier.size(16.dp).clip(CircleShape).background(inColor.second).border(1.dp, Color.White, CircleShape))
                            Column {
                                Text("${spl.inCableName} · H${spl.inStrand}", style = MaterialTheme.typography.labelLarge)
                                Text(inColor.first, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Rounded.East, null, tint = FiberCyan, modifier = Modifier.size(16.dp))
                            Box(Modifier.size(16.dp).clip(CircleShape).background(outColor.second).border(1.dp, Color.White, CircleShape))
                            Column {
                                Text("${spl.outCableName} · H${spl.outStrand}", style = MaterialTheme.typography.labelLarge)
                                Text("${spl.typeEnum.label} · ${"%.2f".format(spl.lossDb)} dB", style = MaterialTheme.typography.labelSmall, color = OpticalEmerald)
                            }
                        }
                        IconButton(onClick = { viewModel.deleteSplice(spl.id) }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Eliminar empalme", tint = OpticalCrimson)
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }

    if (showAddSplice && activeEnclosure != null) {
        var inCable by remember { mutableStateOf("TRK-48F-01") }
        var inStrand by remember { mutableStateOf("1") }
        var outCable by remember { mutableStateOf("DST-12F-01") }
        var outStrand by remember { mutableStateOf("1") }
        var spliceType by remember { mutableStateOf(SpliceType.FUSION) }

        AlertDialog(
            onDismissRequest = { showAddSplice = false },
            title = { Text("Nuevo empalme en ${activeEnclosure.code}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(inCable, { inCable = it.take(40) }, label = { Text("Cable IN") }, singleLine = true, modifier = Modifier.weight(0.68f))
                        OutlinedTextField(inStrand, { inStrand = it.filter(Char::isDigit).take(3) }, label = { Text("Hilo") }, singleLine = true, modifier = Modifier.weight(0.32f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(outCable, { outCable = it.take(40) }, label = { Text("Cable OUT") }, singleLine = true, modifier = Modifier.weight(0.68f))
                        OutlinedTextField(outStrand, { outStrand = it.filter(Char::isDigit).take(3) }, label = { Text("Hilo") }, singleLine = true, modifier = Modifier.weight(0.32f))
                    }
                    Text("Tipo de unión", style = MaterialTheme.typography.labelMedium)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SpliceType.entries.forEach { t ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable { spliceType = t }
                            ) {
                                RadioButton(selected = spliceType == t, onClick = { spliceType = t })
                                Text("${t.label} (${t.defaultLossDb} dB)", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.createSplice(
                        enclosureNodeId = activeEnclosure.id,
                        inCableName = inCable,
                        inStrand = (inStrand.toIntOrNull() ?: 1).coerceIn(1, 144),
                        outCableName = outCable,
                        outStrand = (outStrand.toIntOrNull() ?: 1).coerceIn(1, 144),
                        spliceType = spliceType,
                        notes = ""
                    )
                    showAddSplice = false
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { showAddSplice = false }) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun OpticsAndTicketsSubTab(
    uiState: FibermapsUiState,
    viewModel: FibermapsViewModel
) {
    // Optical power budget calculator state
    var txDbm by remember { mutableFloatStateOf(5.0f) } // GPON C+ typical +5 dBm
    var distanceKm by remember { mutableFloatStateOf(3.2f) }
    var split1Loss by remember { mutableFloatStateOf(3.7f) } // 1:2
    var split2Loss by remember { mutableFloatStateOf(13.8f) } // 1:16
    var fusions by remember { mutableIntStateOf(6) }
    var connectors by remember { mutableIntStateOf(4) }

    val fiberLoss = distanceKm * 0.35f
    val totalLoss = fiberLoss + split1Loss + split2Loss + (fusions * 0.05f) + (connectors * 0.30f)
    val rxDbm = txDbm - totalLoss
    val budgetStatusColor = when {
        rxDbm >= -24.0f -> OpticalEmerald
        rxDbm >= -27.5f -> OpticalAmber
        else -> OpticalCrimson
    }
    val budgetVerdict = when {
        rxDbm >= -24.0f -> "ÓPTIMO (GPON B+/C+)"
        rxDbm >= -27.5f -> "LÍMITE (Revisar atenuación)"
        else -> "FUERA DE RANGO (LOS)"
    }

    var showNewTicket by remember { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Optical Power Budget Calculator Card
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, budgetStatusColor.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Calculadora Óptica GPON", style = MaterialTheme.typography.titleMedium)
                            Text(budgetVerdict, style = MaterialTheme.typography.labelSmall, color = budgetStatusColor)
                        }
                        Surface(shape = RoundedCornerShape(12.dp), color = budgetStatusColor.copy(alpha = 0.16f)) {
                            Text(
                                text = "${"%.2f".format(rxDbm)} dBm",
                                style = MaterialTheme.typography.titleLarge,
                                color = budgetStatusColor,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }

                    Text("Potencia TX OLT: +${"%.1f".format(txDbm)} dBm", style = MaterialTheme.typography.labelMedium)
                    Slider(value = txDbm, onValueChange = { txDbm = it }, valueRange = 1f..9f)

                    Text("Distancia fibra (1310nm · 0.35 dB/km): ${"%.1f".format(distanceKm)} km (${"%.2f".format(fiberLoss)} dB)", style = MaterialTheme.typography.labelMedium)
                    Slider(value = distanceKm, onValueChange = { distanceKm = it }, valueRange = 0.1f..20f)

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("1:2" to 3.7f, "1:4" to 7.2f, "1:8" to 10.5f).forEach { (label, loss) ->
                            FilterChip(
                                selected = split1Loss == loss,
                                onClick = { split1Loss = loss },
                                label = { Text("N1 $label") },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("1:8" to 10.5f, "1:16" to 13.8f, "1:32" to 17.2f).forEach { (label, loss) ->
                            FilterChip(
                                selected = split2Loss == loss,
                                onClick = { split2Loss = loss },
                                label = { Text("N2 $label") },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Fusiones: $fusions (${"%.2f".format(fusions * 0.05)} dB)", style = MaterialTheme.typography.bodySmall)
                        Text("Conectores: $connectors (${"%.2f".format(connectors * 0.30)} dB)", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        text = "Pérdida total calculada: ${"%.2f".format(totalLoss)} dB",
                        style = MaterialTheme.typography.labelSmall,
                        color = FiberCyan
                    )
                }
            }
        }

        // Field Tickets Section
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Incidencias de Campo (${uiState.openTicketCount} activas)", style = MaterialTheme.typography.titleMedium)
                FilledTonalButton(
                    onClick = { showNewTicket = true },
                    modifier = Modifier.testTag("new_ticket_button")
                ) {
                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Ticket")
                }
            }
        }

        if (uiState.tickets.isEmpty()) {
            item {
                Text(
                    text = "Sin tickets de mantenimiento registrados.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        items(uiState.tickets, key = { it.id }) { tk ->
            val pColor = when (tk.priorityEnum) {
                TicketPriority.CRITICAL -> OpticalCrimson
                TicketPriority.HIGH -> OpticalAmber
                TicketPriority.MEDIUM -> FiberCyan
                TicketPriority.LOW -> OpticalEmerald
            }
            val resolved = tk.statusEnum == TicketStatus.RESOLVED
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, if (resolved) MaterialTheme.colorScheme.outlineVariant else pColor.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(tk.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(tk.statusEnum.label, style = MaterialTheme.typography.labelSmall, color = if (resolved) OpticalEmerald else pColor)
                    }
                    Text(
                        text = "${tk.categoryEnum.label} · Prioridad ${tk.priorityEnum.label}" + (tk.nodeCode?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (tk.description.isNotBlank()) {
                        Text(tk.description, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!resolved) {
                            FilledTonalButton(onClick = { viewModel.advanceTicket(tk) }) {
                                Text(if (tk.statusEnum == TicketStatus.OPEN) "Tomar ticket" else "Marcar resuelto")
                            }
                        }
                        TextButton(
                            onClick = { viewModel.deleteTicket(tk.id) },
                            colors = ButtonDefaults.textButtonColors(contentColor = OpticalCrimson)
                        ) {
                            Text("Eliminar")
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }

    if (showNewTicket) {
        var title by remember { mutableStateOf("") }
        var nodeCode by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        var cat by remember { mutableStateOf(TicketCategory.FIBER_CUT) }
        var prio by remember { mutableStateOf(TicketPriority.HIGH) }

        AlertDialog(
            onDismissRequest = { showNewTicket = false },
            title = { Text("Nueva incidencia de campo") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it.take(100) }, label = { Text("Título *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(nodeCode, { nodeCode = it.take(32) }, label = { Text("Código nodo (ej. CTO-03)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TicketPriority.entries.forEach { p ->
                            FilterChip(selected = prio == p, onClick = { prio = p }, label = { Text(p.label.take(4)) }, modifier = Modifier.weight(1f))
                        }
                    }
                    OutlinedTextField(desc, { desc = it.take(1000) }, label = { Text("Descripción / Mediciones") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = title.trim().isNotEmpty(),
                    onClick = {
                        viewModel.createTicket(title, cat, prio, nodeCode, desc)
                        showNewTicket = false
                    }
                ) { Text("Crear") }
            },
            dismissButton = { TextButton(onClick = { showNewTicket = false }) { Text("Cancelar") } }
        )
    }
}
