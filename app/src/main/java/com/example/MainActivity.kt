package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.isFirebaseConfigured
import com.example.firebase.configureAppCheck
import com.example.ui.screens.*
import com.example.ui.theme.FibermapsTheme
import com.example.ui.theme.OpticalAmber
import com.example.viewmodel.FibermapsViewModel
import com.example.viewmodel.GeminiAiViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

enum class AppTab(val label: String, val icon: ImageVector) {
    MAP("Mapa", Icons.Rounded.Map),
    NETWORK("Red", Icons.Rounded.Hub),
    AI("IA Gemini", Icons.Rounded.AutoAwesome),
    SYNC("Sincro", Icons.Rounded.CloudSync)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Safe App Check initialization (won't crash if google-services.json is missing)
        configureAppCheck(this, intent)

        // STEP 2: Full-bleed edge-to-edge layout
        enableEdgeToEdge()

        setContent {
            FibermapsRoot()
        }
    }
}

@Composable
private fun FibermapsRoot() {
    val context = LocalContext.current
    val firebaseReady = remember { isFirebaseConfigured(context) }

    var activeUid by remember {
        mutableStateOf(
            if (firebaseReady) {
                try { Firebase.auth.currentUser?.uid } catch (_: Exception) { null }
            } else {
                null
            }
        )
    }

    if (firebaseReady) {
        DisposableEffect(Unit) {
            val listener = FirebaseAuth.AuthStateListener { auth ->
                val fbUid = auth.currentUser?.uid
                if (fbUid != null) {
                    activeUid = fbUid
                } else if (activeUid != "local_field_user") {
                    activeUid = null
                }
            }
            Firebase.auth.addAuthStateListener(listener)
            onDispose { Firebase.auth.removeAuthStateListener(listener) }
        }
    }

    if (activeUid == null) {
        FibermapsTheme(darkTheme = true) {
            AuthScreen(
                firebaseAvailable = firebaseReady,
                onAuthSuccess = {
                    activeUid = try {
                        Firebase.auth.currentUser?.uid ?: "local_field_user"
                    } catch (_: Exception) {
                        "local_field_user"
                    }
                },
                onLocalOfflineMode = {
                    activeUid = "local_field_user"
                }
            )
        }
    } else {
        val uid = activeUid!!
        key(uid) {
            AuthenticatedShell(
                uid = uid,
                onSignedOut = {
                    if (firebaseReady) {
                        try { Firebase.auth.signOut() } catch (_: Exception) {}
                    }
                    activeUid = null
                }
            )
        }
    }
}

@Composable
private fun AuthenticatedShell(
    uid: String,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val mainViewModel: FibermapsViewModel = viewModel(
        key = "fibermaps_$uid",
        factory = FibermapsViewModel.provideFactory(context)
    )
    val aiViewModel: GeminiAiViewModel = viewModel(key = "gemini_$uid")

    val uiState by mainViewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var currentTab by remember { mutableStateOf(AppTab.MAP) }
    var networkSubTab by remember { mutableIntStateOf(0) }

    BackHandler(enabled = currentTab != AppTab.MAP) {
        currentTab = AppTab.MAP
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
            mainViewModel.clearSnackbar()
        }
    }

    LaunchedEffect(uiState.errorMessage) {
        uiState.errorMessage?.let { err ->
            snackbarHostState.showSnackbar(err, duration = SnackbarDuration.Long)
            mainViewModel.clearError()
        }
    }

    FibermapsTheme(darkTheme = uiState.darkTheme) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavRail = maxWidth >= 700.dp

            if (useNavRail) {
                Row(modifier = Modifier.fillMaxSize()) {
                    NavigationRail(
                        modifier = Modifier.windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)
                        )
                    ) {
                        Spacer(Modifier.height(12.dp))
                        AppTab.entries.forEach { tab ->
                            NavigationRailItem(
                                selected = currentTab == tab,
                                onClick = { currentTab = tab },
                                icon = {
                                    TabIconWithBadge(tab, uiState.totalPendingWrites, uiState.effectiveOffline)
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                            )
                        }
                    }
                    Scaffold(
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        modifier = Modifier.weight(1f)
                    ) { innerPadding ->
                        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                            TabContent(
                                currentTab = currentTab,
                                networkSubTab = networkSubTab,
                                uiState = uiState,
                                mainViewModel = mainViewModel,
                                aiViewModel = aiViewModel,
                                onSwitchTab = { currentTab = it },
                                onOpenSpliceMatrix = { nodeId ->
                                    mainViewModel.setSpliceEnclosure(nodeId)
                                    networkSubTab = 1
                                    currentTab = AppTab.NETWORK
                                },
                                onSignedOut = onSignedOut
                            )
                        }
                    }
                }
            } else {
                Scaffold(
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        NavigationBar(
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            AppTab.entries.forEach { tab ->
                                NavigationBarItem(
                                    selected = currentTab == tab,
                                    onClick = { currentTab = tab },
                                    icon = {
                                        TabIconWithBadge(tab, uiState.totalPendingWrites, uiState.effectiveOffline)
                                    },
                                    label = { Text(tab.label) },
                                    modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                        TabContent(
                            currentTab = currentTab,
                            networkSubTab = networkSubTab,
                            uiState = uiState,
                            mainViewModel = mainViewModel,
                            aiViewModel = aiViewModel,
                            onSwitchTab = { currentTab = it },
                            onOpenSpliceMatrix = { nodeId ->
                                mainViewModel.setSpliceEnclosure(nodeId)
                                networkSubTab = 1
                                currentTab = AppTab.NETWORK
                            },
                            onSignedOut = onSignedOut
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TabIconWithBadge(tab: AppTab, pendingWrites: Int, effectiveOffline: Boolean) {
    if (tab == AppTab.SYNC && (pendingWrites > 0 || effectiveOffline)) {
        BadgedBox(
            badge = {
                Badge(containerColor = OpticalAmber) {
                    if (pendingWrites > 0) Text("$pendingWrites")
                }
            }
        ) {
            Icon(tab.icon, contentDescription = tab.label)
        }
    } else {
        Icon(tab.icon, contentDescription = tab.label)
@Composable
private fun TabIconWithBadge(tab: AppTab, pendingWrites: Int, effectiveOffline: Boolean) {
    if (tab == AppTab.SYNC && (pendingWrites > 0 || effectiveOffline)) {
        BadgedBox(
            badge = {
                Badge(containerColor = OpticalAmber) {
                    if (pendingWrites > 0) Text("$pendingWrites")
                }
            }
        ) {
            Icon(tab.icon, contentDescription = tab.label)
        }
    } else {
        Icon(tab.icon, contentDescription = tab.label)
    }
}

@Composable
private fun TabContent(
    currentTab: AppTab,
    networkSubTab: Int,
    uiState: com.example.viewmodel.FibermapsUiState,
    mainViewModel: FibermapsViewModel,
    aiViewModel: GeminiAiViewModel,
    onSwitchTab: (AppTab) -> Unit,
    onOpenSpliceMatrix: (String) -> Unit,
    onSignedOut: () -> Unit
) {
    when (currentTab) {
        AppTab.MAP -> MapScreen(
            uiState = uiState,
            viewModel = mainViewModel,
            onOpenSpliceMatrix = onOpenSpliceMatrix,
            onNavigateToSync = { onSwitchTab(AppTab.SYNC) }
        )
        AppTab.NETWORK -> NetworkScreen(
            uiState = uiState,
            viewModel = mainViewModel,
            initialSubTab = networkSubTab,
            onJumpToMapNode = { nodeId ->
                mainViewModel.selectNode(nodeId)
                onSwitchTab(AppTab.MAP)
            }
        )
        AppTab.AI -> GeminiAiScreen(
            aiViewModel = aiViewModel,
            networkContext = uiState.buildNetworkAiContext(),
            isOffline = uiState.effectiveOffline,
            onCreateTicketFromText = { title, cat, prio, code, desc ->
                mainViewModel.createTicket(title, cat, prio, code, desc)
            }
        )
        AppTab.SYNC -> SyncProfileScreen(
            uiState = uiState,
            viewModel = mainViewModel,
            onSignedOut = onSignedOut
        )
    }
}
