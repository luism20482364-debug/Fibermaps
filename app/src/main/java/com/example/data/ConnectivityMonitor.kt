package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.fibermapsDataStore by preferencesDataStore(name = "fibermaps_prefs")

class ConnectivityMonitor(context: Context) {
    private val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    fun isCurrentlyConnected(): Boolean {
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun observeConnectivity(): Flow<Boolean> = callbackFlow {
        val current = runCatching { isCurrentlyConnected() }.getOrDefault(true)
        trySend(current)

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(true)
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val valid = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                trySend(valid)
            }

            override fun onLost(network: Network) {
                trySend(runCatching { isCurrentlyConnected() }.getOrDefault(false))
            }
        }

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        runCatching { cm.registerNetworkCallback(request, callback) }
        awaitClose {
            runCatching { cm.unregisterNetworkCallback(callback) }
        }
    }.distinctUntilChanged()
}

class UserPrefsStore(private val context: Context) {
    private object Keys {
        val MANUAL_OFFLINE = booleanPreferencesKey("manual_offline_mode")
        val SELECTED_PROJECT_ID = stringPreferencesKey("selected_project_id")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val MAP_STYLE = stringPreferencesKey("map_style")
    }

    val manualOfflineFlow: Flow<Boolean> = context.fibermapsDataStore.data
        .map { it[Keys.MANUAL_OFFLINE] ?: false }

    val selectedProjectIdFlow: Flow<String?> = context.fibermapsDataStore.data
        .map { it[Keys.SELECTED_PROJECT_ID] }

    val darkThemeFlow: Flow<Boolean> = context.fibermapsDataStore.data
        .map { it[Keys.DARK_THEME] ?: true }

    val mapStyleFlow: Flow<MapStyleMode> = context.fibermapsDataStore.data
        .map { prefs ->
            val raw = prefs[Keys.MAP_STYLE] ?: MapStyleMode.DARK_NOC.name
            MapStyleMode.entries.firstOrNull { it.name == raw } ?: MapStyleMode.DARK_NOC
        }

    suspend fun setManualOffline(enabled: Boolean) {
        context.fibermapsDataStore.edit { it[Keys.MANUAL_OFFLINE] = enabled }
    }

    suspend fun setSelectedProjectId(projectId: String) {
        context.fibermapsDataStore.edit { it[Keys.SELECTED_PROJECT_ID] = projectId }
    }

    suspend fun setDarkTheme(dark: Boolean) {
        context.fibermapsDataStore.edit { it[Keys.DARK_THEME] = dark }
    }

    suspend fun setMapStyle(style: MapStyleMode) {
        context.fibermapsDataStore.edit { it[Keys.MAP_STYLE] = style.name }
    }
}
