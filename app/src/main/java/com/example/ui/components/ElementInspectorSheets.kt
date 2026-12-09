package com.example.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.*
import com.example.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeInspectorSheet(
    node: FiberNode,
    isPendingSync: Boolean,
    onDismiss: () -> Unit,
    onSave: (FiberNode) -> Unit,
    onDelete: () -> Unit,
    onOpenSplices: () -> Unit,
    onCreateTicket: () -> Unit
) {
    val context = LocalContext.current
    var code by remember(node.id) { mutableStateOf(node.code) }
    var name by remember(node.id) { mutableStateOf(node.name) }
    var status by remember(node.id) { mutableStateOf(node.statusEnum) }
    var totalPorts by remember(node.id) { mutableStateOf(node.totalPorts.toString()) }
    var usedPorts by remember(node.id) { mutableStateOf(node.usedPorts.toString()) }
    var splitter by remember(node.id) { mutableStateOf(node.splitterRatio) }
    var powerDbm by remember(node.id) { mutableStateOf(node.powerDbm.toString()) }
    var notes by remember(node.id) { mutableStateOf(node.notes.orEmpty()) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "${node.typeEnum.label} · ${node.code}",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "${"%.5f".format(node.lat)}, ${"%.5f".format(node.lng)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isPendingSync) {
                    AssistChip(
                        onClick = {},
                        label = { Text("Pendiente sync") },
                        leadingIcon = { Icon(Icons.Rounded.CloudOff, null, modifier = Modifier.size(16.dp), tint = OpticalAmber) }
                    )
                }
            }

            // Quick Actions Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (node.typeEnum == NodeType.CTO || node.typeEnum == NodeType.CEO) {
                    FilledTonalButton(
                        onClick = onOpenSplices,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Cable, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Empalmes")
                    }
                }
                FilledTonalButton(
                    onClick = {
                        val uri = Uri.parse("geo:${node.lat},${node.lng}?q=${node.lat},${node.lng}(${Uri.encode(node.code)})")
                        val intent = Intent(Intent.ACTION_VIEW, uri)
                        runCatching { context.startActivity(intent) }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Navigation, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Google Maps")
                }
                IconButton(
                    onClick = onCreateTicket,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Rounded.ReportProblem, contentDescription = "Crear ticket", tint = OpticalAmber)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.take(32) },
                    label = { Text("Código") },
                    singleLine = true,
                    modifier = Modifier.weight(0.42f)
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text("Nombre") },
                    singleLine = true,
                    modifier = Modifier.weight(0.58f)
                )
            }

            // Status selector chips
            Text("Estado operativo", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ElementStatus.entries.forEach { st ->
                    FilterChip(
                        selected = status == st,
                        onClick = { status = st },
                        label = { Text(st.label, maxLines = 1) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (node.typeEnum != NodeType.POSTE) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = usedPorts,
                        onValueChange = { usedPorts = it.filter(Char::isDigit).take(3) },
                        label = { Text("Usados") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = totalPorts,
                        onValueChange = { totalPorts = it.filter(Char::isDigit).take(3) },
                        label = { Text("Totales") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = powerDbm,
                        onValueChange = { powerDbm = it.take(7) },
                        label = { Text("dBm") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (node.typeEnum == NodeType.CTO || node.typeEnum == NodeType.CEO) {
                OutlinedTextField(
                    value = splitter,
                    onValueChange = { splitter = it.take(16) },
                    label = { Text("Splitter (ej. 1:8, 1:16)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it.take(500) },
                label = { Text("Notas de campo") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = OpticalCrimson),
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(Icons.Rounded.Delete, null)
                }
                Button(
                    onClick = {
                        val tPorts = (totalPorts.toIntOrNull() ?: node.totalPorts).coerceIn(0, 256)
                        val uPorts = (usedPorts.toIntOrNull() ?: node.usedPorts).coerceIn(0, tPorts)
                        val pwr = (powerDbm.toDoubleOrNull() ?: node.powerDbm).coerceIn(-60.0, 30.0)
                        onSave(
                            node.copy(
                                code = code.trim().ifEmpty { node.code },
                                name = name.trim().ifEmpty { node.name },
                                status = status.name,
                                totalPorts = tPorts,
                                usedPorts = uPorts,
                                splitterRatio = splitter.trim().ifEmpty { "NONE" },
                                powerDbm = pwr,
                                notes = notes.trim().takeIf { it.isNotEmpty() }
                            )
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("save_node_button")
                ) {
                    Icon(Icons.Rounded.Save, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Guardar cambios")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CableInspectorSheet(
    cable: FiberCable,
    isPendingSync: Boolean,
    onDismiss: () -> Unit,
    onSave: (FiberCable) -> Unit,
    onDelete: () -> Unit
) {
    var code by remember(cable.id) { mutableStateOf(cable.code) }
    var name by remember(cable.id) { mutableStateOf(cable.name) }
    var type by remember(cable.id) { mutableStateOf(cable.typeEnum) }
    var status by remember(cable.id) { mutableStateOf(cable.statusEnum) }
    var fibers by remember(cable.id) { mutableStateOf(cable.fiberCount.toString()) }
    var reserve by remember(cable.id) { mutableStateOf(cable.reserveMeters.toInt().toString()) }
    var notes by remember(cable.id) { mutableStateOf(cable.notes.orEmpty()) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Cable ${cable.code}", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "${"%.1f".format(cable.lengthMeters)} m tramo + ${"%.0f".format(cable.reserveMeters)} m reserva · ${"%.2f".format(cable.estimatedLossDb)} dB",
                        style = MaterialTheme.typography.labelSmall,
                        color = FiberCyan
                    )
                }
                if (isPendingSync) {
                    Icon(Icons.Rounded.CloudOff, contentDescription = "Pendiente", tint = OpticalAmber)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.take(32) },
                    label = { Text("Código") },
                    singleLine = true,
                    modifier = Modifier.weight(0.4f)
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text("Nombre") },
                    singleLine = true,
                    modifier = Modifier.weight(0.6f)
                )
            }

            Text("Tipo de cable", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CableType.entries.forEach { ct ->
                    FilterChip(
                        selected = type == ct,
                        onClick = {
                            type = ct
                            fibers = ct.defaultFibers.toString()
                        },
                        label = { Text(ct.label.substringBefore(" "), maxLines = 1) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Text("Estado", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ElementStatus.entries.forEach { st ->
                    FilterChip(
                        selected = status == st,
                        onClick = { status = st },
                        label = { Text(st.label, maxLines = 1) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = fibers,
                    onValueChange = { fibers = it.filter(Char::isDigit).take(3) },
                    label = { Text("Hilos (F)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = reserve,
                    onValueChange = { reserve = it.filter(Char::isDigit).take(4) },
                    label = { Text("Reserva (m)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it.take(500) },
                label = { Text("Notas") },
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = OpticalCrimson),
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(Icons.Rounded.Delete, null)
                }
                Button(
                    onClick = {
                        onSave(
                            cable.copy(
                                code = code.trim().ifEmpty { cable.code },
                                name = name.trim().ifEmpty { cable.name },
                                cableType = type.name,
                                status = status.name,
                                fiberCount = (fibers.toIntOrNull() ?: cable.fiberCount).coerceIn(1, 576),
                                reserveMeters = (reserve.toDoubleOrNull() ?: cable.reserveMeters).coerceIn(0.0, 2000.0),
                                attenuationDbPerKm = type.defaultAttenDbPerKm,
                                notes = notes.trim().takeIf { it.isNotEmpty() }
                            )
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text("Guardar cable")
                }
            }
        }
    }
}

@Composable
fun FeasibilityResultCard(
    result: FeasibilityResult,
    onDismiss: () -> Unit,
    onInstallClientHere: () -> Unit
) {
    val accent = if (result.approved) OpticalEmerald else OpticalCrimson
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.5.dp, accent.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = if (result.approved) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel,
                        contentDescription = null,
                        tint = accent
                    )
                    Text(
                        text = if (result.approved) "VIABLE PARA INSTALACIÓN" else "NO VIABLE (SIN COBERTURA)",
                        style = MaterialTheme.typography.titleSmall,
                        color = accent,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cerrar viabilidad")
                }
            }

            if (result.candidates.isEmpty()) {
                Text(
                    text = "No hay cajas CTO registradas en este proyecto.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                result.candidates.take(3).forEach { c ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${c.node.code} · ${c.node.freePorts}/${c.node.totalPorts} libres",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${"%.0f".format(c.distanceMeters)} m · ${"%.1f".format(c.estimatedRxDbm)} dBm",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (c.feasible) OpticalEmerald else OpticalAmber
                        )
                    }
                }
            }

            if (result.approved) {
                Button(
                    onClick = onInstallClientHere,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                ) {
                    Icon(Icons.Rounded.AddLocationAlt, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Instalar cliente y trazar drop")
                }
            }
        }
    }
}

@Composable
fun LayersDialog(
    layers: LayerVisibility,
    onUpdate: ((LayerVisibility) -> LayerVisibility) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Capas visibles") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LayerToggleRow("OLT / POP Central", layers.showOlt) { v -> onUpdate { it.copy(showOlt = v) } }
                LayerToggleRow("Cajas CEO (Empalme)", layers.showCeo) { v -> onUpdate { it.copy(showCeo = v) } }
                LayerToggleRow("Cajas CTO (NAP)", layers.showCto) { v -> onUpdate { it.copy(showCto = v) } }
                LayerToggleRow("Postes", layers.showPostes) { v -> onUpdate { it.copy(showPostes = v) } }
                LayerToggleRow("Clientes (ONT)", layers.showClients) { v -> onUpdate { it.copy(showClients = v) } }
                LayerToggleRow("Cables ópticos", layers.showCables) { v -> onUpdate { it.copy(showCables = v) } }
                LayerToggleRow("Radio de cobertura CTO", layers.showCoverage) { v -> onUpdate { it.copy(showCoverage = v) } }
                LayerToggleRow("Reservas técnicas", layers.showReserves) { v -> onUpdate { it.copy(showReserves = v) } }
                LayerToggleRow("Etiquetas y distancias", layers.showLabels) { v -> onUpdate { it.copy(showLabels = v) } }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Listo") }
        }
    )
}

@Composable
private fun LayerToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun CreateProjectDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var city by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nuevo proyecto FTTH") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text("Nombre del proyecto *") },
                    placeholder = { Text("Ej. Sector Centro Fase 1") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("project_name_input")
                )
                OutlinedTextField(
                    value = city,
                    onValueChange = { city = it.take(80) },
                    label = { Text("Ciudad / Zona") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it.take(300) },
                    label = { Text("Descripción") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name.trim(), city.trim(), desc.trim()) },
                enabled = name.trim().isNotEmpty(),
                modifier = Modifier.testTag("confirm_create_project_button")
            ) {
                Text("Crear")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}
