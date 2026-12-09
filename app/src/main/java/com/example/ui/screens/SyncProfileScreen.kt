package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.data.FiberGeoUtils
import com.example.firebase.signOutGoogle
import com.example.ui.components.CreateProjectDialog
import com.example.ui.theme.*
import com.example.viewmodel.FibermapsUiState
import com.example.viewmodel.FibermapsViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

@Composable
fun SyncProfileScreen(
    uiState: FibermapsUiState,
    viewModel: FibermapsViewModel,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val user = Firebase.auth.currentUser

    var showCreateProject by remember { mutableStateOf(false) }

    fun shareText(subject: String, body: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        runCatching { context.startActivity(Intent.createChooser(intent, subject)) }
    }

    val statusColor = when {
        uiState.isSyncing -> FiberCyan
        uiState.effectiveOffline -> OpticalAmber
        uiState.totalPendingWrites > 0 -> OpticalAmber
        else -> OpticalEmerald
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Sincronización y Cuenta", style = MaterialTheme.typography.headlineMedium)
        }

        // Real-time Sync & Offline Control Card
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.5.dp, statusColor.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(statusColor.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = when {
                                        uiState.isSyncing -> Icons.Rounded.Sync
                                        uiState.effectiveOffline -> Icons.Rounded.WifiOff
                                        else -> Icons.Rounded.CloudDone
                                    },
                                    contentDescription = null,
                                    tint = statusColor
                                )
                            }
                            Column {
                                Text(
                                    text = when {
                                        uiState.isSyncing -> "Sincronizando cambios…"
                                        uiState.manualOfflineMode -> "Modo Offline manual"
                                        !uiState.hasInternet -> "Sin conexión a internet"
                                        uiState.totalPendingWrites > 0 -> "Cola de sincronización activa"
                                        else -> "Sincronizado en tiempo real"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Caché local persistente 100 MB · ${uiState.totalPendingWrites} pendientes",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Forzar Modo Offline", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Trabaja sin red en campo. Al desactivarlo o recuperar señal se sincroniza automáticamente.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = uiState.manualOfflineMode,
                            onCheckedChange = viewModel::toggleManualOffline,
                            modifier = Modifier.testTag("offline_mode_switch")
                        )
                    }

                    Button(
                        onClick = { viewModel.forceSyncNow() },
                        enabled = !uiState.isSyncing && !uiState.manualOfflineMode && uiState.hasInternet,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("force_sync_button")
                    ) {
                        Icon(Icons.Rounded.CloudSync, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (uiState.isSyncing) "Sincronizando…" else "Sincronizar ahora")
                    }
                }
            }
        }

        // Projects Section
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Proyectos FTTH (${uiState.projects.size})", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { viewModel.seedDemoNetwork() }) { Text("Demo") }
                    FilledTonalButton(onClick = { showCreateProject = true }) {
                        Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Nuevo")
                    }
                }
            }
        }

        items(uiState.projects, key = { it.id }) { proj ->
            val isActive = proj.id == uiState.activeProject?.id
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = if (isActive) 1.5.dp else 1.dp,
                        color = if (isActive) FiberCyan else MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { viewModel.selectProject(proj.id) }
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(proj.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            text = proj.city.ifBlank { "Sin ciudad" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (isActive) {
                        Text("Activo", style = MaterialTheme.typography.labelSmall, color = FiberCyan)
                    }
                    IconButton(onClick = { viewModel.deleteProject(proj.id) }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Eliminar proyecto", tint = OpticalCrimson)
                    }
                }
            }
        }

        // Export & Appearance
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Exportación de ingeniería", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(
                            onClick = {
                                val bom = FiberGeoUtils.buildBomSummary(uiState.activeProject, uiState.nodes, uiState.cables, uiState.splices)
                                shareText("BOM - ${uiState.activeProject?.name ?: "Fibermaps"}", bom)
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Description, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Lista BOM")
                        }
                        FilledTonalButton(
                            onClick = {
                                val geo = FiberGeoUtils.buildGeoJsonExport(uiState.activeProject, uiState.nodes, uiState.cables)
                                shareText("GeoJSON - ${uiState.activeProject?.name ?: "Fibermaps"}", geo)
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Public, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("GeoJSON")
                        }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Tema oscuro NOC", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = uiState.darkTheme, onCheckedChange = viewModel::setDarkTheme)
                    }
                }
            }
        }

        // Sync Activity Log
        if (uiState.syncLogs.isNotEmpty()) {
            item {
                Text("Registro de sincronización", style = MaterialTheme.typography.titleMedium)
            }
            items(uiState.syncLogs.take(8)) { entry ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (entry.synced) OpticalEmerald else OpticalAmber)
                    )
                    Text(entry.timestampLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(entry.message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                }
            }
        }

        // Account Card
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(FiberCyanContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = (user?.displayName ?: user?.email ?: "U").first().uppercase(),
                                style = MaterialTheme.typography.titleMedium,
                                color = FiberCyan,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Column {
                            Text(user?.displayName ?: "Técnico Fibermaps", style = MaterialTheme.typography.titleSmall)
                            Text(user?.email ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            signOutGoogle(credentialManager, scope) {
                                onSignedOut()
                            }
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = OpticalCrimson),
                        modifier = Modifier.testTag("sign_out_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Logout, null, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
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
