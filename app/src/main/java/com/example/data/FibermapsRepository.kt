package com.example.data

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.PersistentCacheSettings
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.tasks.await
import java.util.UUID

data class SyncedCollection<T>(
    val items: List<T> = emptyList(),
    val pendingIds: Set<String> = emptySet(),
    val fromCache: Boolean = false
)

fun isFirebaseConfigured(context: Context): Boolean {
    return try {
        val apps = FirebaseApp.getApps(context)
        val app = if (apps.isNotEmpty()) apps.first() else FirebaseApp.initializeApp(context)
        val appId = app?.options?.applicationId.orEmpty()
        app != null && appId.isNotBlank() && !appId.contains("REPLACE")
    } catch (_: Exception) {
        false
    }
}

class FibermapsRepository(context: Context) {

    private val useCloud: Boolean = isFirebaseConfigured(context)

    companion object {
        private val localProjects = MutableStateFlow<List<FiberProject>>(emptyList())
        private val localNodes = MutableStateFlow<List<FiberNode>>(emptyList())
        private val localCables = MutableStateFlow<List<FiberCable>>(emptyList())
        private val localSplices = MutableStateFlow<List<FiberSplice>>(emptyList())
        private val localTickets = MutableStateFlow<List<FieldTicket>>(emptyList())
    }

    private val db: FirebaseFirestore? = if (useCloud) {
        try {
            Firebase.firestore.apply {
                try {
                    val settings = FirebaseFirestoreSettings.Builder()
                        .setLocalCacheSettings(
                            PersistentCacheSettings.newBuilder()
                                .setSizeBytes(FirebaseFirestoreSettings.DEFAULT_CACHE_SIZE_BYTES)
                                .build()
                        )
                        .build()
                    firestoreSettings = settings
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
            null
        }
    } else {
        null
    }

    private fun isCloudSessionActive(): Boolean {
        if (!useCloud || db == null) return false
        return try {
            Firebase.auth.currentUser != null
        } catch (_: Exception) {
            false
        }
    }

    private fun currentUid(): String {
        if (isCloudSessionActive()) {
            return Firebase.auth.currentUser?.uid ?: "local_field_user"
        }
        return "local_field_user"
    }

    suspend fun setNetworkEnabled(enabled: Boolean) {
        if (!isCloudSessionActive()) return
        try {
            if (enabled) db?.enableNetwork()?.await() else db?.disableNetwork()?.await()
        } catch (_: Exception) {
        }
    }

    suspend fun waitForPendingWrites(): Result<Unit> = runCatching {
        if (isCloudSessionActive()) {
            db?.waitForPendingWrites()?.await()
        }
        Unit
    }

    // --- Projects ---

    fun observeProjects(): Flow<SyncedCollection<FiberProject>> {
        if (!isCloudSessionActive()) {
            return localProjects.map { list ->
                SyncedCollection(items = list.sortedByDescending { it.updatedAt }, fromCache = true)
            }
        }
        return callbackFlow {
            val uid = Firebase.auth.currentUser?.uid
            if (uid == null || db == null) {
                trySend(SyncedCollection())
                close()
                return@callbackFlow
            }
            val registration: ListenerRegistration = db.collection("projects")
                .whereEqualTo("ownerId", uid)
                .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    if (snapshot != null) {
                        val pending = mutableSetOf<String>()
                        val list = snapshot.documents.mapNotNull { doc ->
                            val item = doc.toObject(FiberProject::class.java)?.copy(id = doc.id)
                            if (item != null && doc.metadata.hasPendingWrites()) pending.add(doc.id)
                            item
                        }.sortedByDescending { it.updatedAt }
                        trySend(SyncedCollection(list, pending, snapshot.metadata.isFromCache))
                    }
                }
            awaitClose { registration.remove() }
        }
    }

    suspend fun createProject(
        name: String,
        city: String,
        description: String,
        centerLat: Double,
        centerLng: Double,
        isOffline: Boolean = false
    ): Result<String> = runCatching {
        val uid = currentUid()
        val now = System.currentTimeMillis()
        if (!isCloudSessionActive() || db == null) {
            val newId = UUID.randomUUID().toString()
            val project = FiberProject(
                id = newId, ownerId = uid, name = name.trim(), city = city.trim(),
                description = description.trim(), centerLat = centerLat, centerLng = centerLng,
                createdAt = now, updatedAt = now
            )
            localProjects.update { listOf(project) + it }
            return@runCatching newId
        }
        val docRef = db.collection("projects").document()
        val project = FiberProject(
            id = docRef.id, ownerId = uid, name = name.trim(), city = city.trim(),
            description = description.trim(), centerLat = centerLat, centerLng = centerLng,
            createdAt = now, updatedAt = now
        )
        if (isOffline) docRef.set(project) else docRef.set(project).await()
        docRef.id
    }

    suspend fun deleteProject(projectId: String, isOffline: Boolean = false): Result<Unit> = runCatching {
        if (!isCloudSessionActive() || db == null) {
            localProjects.update { it.filterNot { p -> p.id == projectId } }
            localNodes.update { it.filterNot { n -> n.projectId == projectId } }
            localCables.update { it.filterNot { c -> c.projectId == projectId } }
            localSplices.update { it.filterNot { s -> s.projectId == projectId } }
            localTickets.update { it.filterNot { t -> t.projectId == projectId } }
            return@runCatching
        }
        val ref = db.collection("projects").document(projectId)
        if (isOffline) ref.delete() else ref.delete().await()
    }

    // --- Nodes ---

    fun observeNodes(projectId: String): Flow<SyncedCollection<FiberNode>> {
        if (!isCloudSessionActive()) {
            return localNodes.map { list ->
                SyncedCollection(items = list.filter { it.projectId == projectId }, fromCache = true)
            }
        }
        return callbackFlow {
            val uid = Firebase.auth.currentUser?.uid
            if (uid == null || projectId.isBlank() || db == null) {
                trySend(SyncedCollection())
                close()
                return@callbackFlow
            }
            val reg = db.collection("nodes")
                .whereEqualTo("ownerId", uid)
                .whereEqualTo("projectId", projectId)
                .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                    if (error != null) { close(error); return@addSnapshotListener }
                    if (snapshot != null) {
                        val pending = mutableSetOf<String>()
                        val list = snapshot.documents.mapNotNull { doc ->
                            val item = doc.toObject(FiberNode::class.java)?.copy(id = doc.id)
                            if (item != null && doc.metadata.hasPendingWrites()) pending.add(doc.id)
                            item
                        }
                        trySend(SyncedCollection(list, pending, snapshot.metadata.isFromCache))
                    }
                }
            awaitClose { reg.remove() }
        }
    }

    suspend fun createNode(node: FiberNode, isOffline: Boolean = false): Result<String> = runCatching {
        val uid = currentUid()
        if (!isCloudSessionActive() || db == null) {
            val newId = node.id.ifBlank { UUID.randomUUID().toString() }
            val payload = node.copy(id = newId, ownerId = uid, updatedAt = System.currentTimeMillis())
            localNodes.update { it + payload }
            return@runCatching newId
        }
        val docRef = db.collection("nodes").document()
        val payload = node.copy(id = docRef.id, ownerId = uid, updatedAt = System.currentTimeMillis())
        if (isOffline) docRef.set(payload) else docRef.set(payload).await()
        docRef.id
    }

    suspend fun updateNode(node: FiberNode, isOffline: Boolean = false): Result<Unit> = runCatching {
        val uid = currentUid()
        val payload = node.copy(ownerId = uid, updatedAt = System.currentTimeMillis())
        if (!isCloudSessionActive() || db == null) {
            localNodes.update { list -> list.map { if (it.id == node.id) payload else it } }
            return@runCatching
        }
        val ref = db.collection("nodes").document(node.id)
        if (isOffline) ref.set(payload) else ref.set(payload).await()
    }

    suspend fun deleteNode(nodeId: String, isOffline: Boolean = false): Result<Unit> = runCatching {
