package com.example.data

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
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
import java.util.Date
import java.util.UUID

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
                                .setSizeBytes(100L * 1024L * 1024L)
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
                SyncedCollection(
                    items = list.sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L },
                    fromCache = true
                )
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
                .whereEqualTo("userId", uid)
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
                        }.sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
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
        val now = Timestamp.now()
        if (!isCloudSessionActive() || db == null) {
            val newId = UUID.randomUUID().toString()
            val project = FiberProject(
                id = newId, userId = uid, name = name.trim(), city = city.trim(),
                description = description.trim(), centerLat = centerLat, centerLng = centerLng,
                createdAt = now, updatedAt = now
            )
            localProjects.update { listOf(project) + it }
            return@runCatching newId
        }
        val docRef = db.collection("projects").document()
        val project = FiberProject(
            id = docRef.id, userId = uid, name = name.trim(), city = city.trim(),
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
                .whereEqualTo("userId", uid)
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
            val payload = node.copy(id = newId, userId = uid, updatedAt = Timestamp.now())
            localNodes.update { it + payload }
            return@runCatching newId
        }
        val docRef = db.collection("nodes").document()
        val payload = node.copy(id = docRef.id, userId = uid, updatedAt = Timestamp.now())
        if (isOffline) docRef.set(payload) else docRef.set(payload).await()
        docRef.id
    }

    suspend fun updateNode(node: FiberNode, isOffline: Boolean = false): Result<Unit> = runCatching {
        val uid = currentUid()
        val payload = node.copy(userId = uid, updatedAt = Timestamp.now())
        if (!isCloudSessionActive() || db == null) {
            localNodes.update { list -> list.map { if (it.id == node.id) payload else it } }
            return@runCatching
        }
        val ref = db.collection("nodes").document(node.id)
        if (isOffline) ref.set(payload) else ref.set(payload).await()
    }

    suspend fun deleteNode(nodeId: String, isOffline: Boolean = false): Result<Unit> = runCatching {
        if (!isCloudSessionActive() || db == null) {
            localNodes.update { it.filterNot { n -> n.id == nodeId } }
            return@runCatching
        }
        val ref = db.collection("nodes").document(nodeId)
        if (isOffline) ref.delete() else ref.delete().await()
    }

    // --- Cables ---

    fun observeCables(projectId: String): Flow<SyncedCollection<FiberCable>> {
        if (!isCloudSessionActive()) {
            return localCables.map { list ->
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
            val reg = db.collection("cables")
                .whereEqualTo("userId", uid)
                .whereEqualTo("projectId", projectId)
                .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                    if (error != null) { close(error); return@addSnapshotListener }
                    if (snapshot != null) {
                        val pending = mutableSetOf<String>()
                        val list = snapshot.documents.mapNotNull { doc ->
                            val item = doc.toObject(FiberCable::class.java)?.copy(id = doc.id)
                            if (item != null && doc.metadata.hasPendingWrites()) pending.add(doc.id)
                            item
                        }
                        trySend(SyncedCollection(list, pending, snapshot.metadata.isFromCache))
                    }
                }
            awaitClose { reg.remove() }
        }
    }

    suspend fun createCable(cable: FiberCable, isOffline: Boolean = false): Result<String> = runCatching {
        val uid = currentUid()
        if (!isCloudSessionActive() || db == null) {
            val newId = cable.id.ifBlank { UUID.randomUUID().toString() }
            val payload = cable.copy(id = newId, userId = uid, updatedAt = Timestamp.now())
            localCables.update { it + payload }
            return@runCatching newId
        }
        val docRef = db.collection("cables").document()
        val payload = cable.copy(id = docRef.id, userId = uid, updatedAt = Timestamp.now())
        if (isOffline) docRef.set(payload) else docRef.set(payload).await()
        docRef.id
    }

    suspend fun updateCable(cable: FiberCable, isOffline: Boolean = false): Result<Unit> = runCatching {
        val uid = currentUid()
        val payload = cable.copy(userId = uid, updatedAt = Timestamp.now())
        if (!isCloudSessionActive() || db == null) {
            localCables.update { list -> list.map { if (it.id == cable.id) payload else it } }
            return@runCatching
        }
        val ref = db.collection("cables").document(cable.id)
        if (isOffline) ref.set(payload) else ref.set(payload).await()
    }

    suspend fun deleteCable(cableId: String, isOffline: Boolean = false): Result<Unit> = runCatching {
        if (!isCloudSessionActive() || db == null) {
            localCables.update { it.filterNot { c -> c.id == cableId } }
            return@runCatching
        }
        val ref = db.collection("cables").document(cableId)
        if (isOffline) ref.delete() else ref.delete().await()
    }
    // --- Splices ---

    fun observeSplices(projectId: String): Flow<SyncedCollection<FiberSplice>> {
        if (!isCloudSessionActive()) {
            return localSplices.map { list ->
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
            val reg = db.collection("splices")
                .whereEqualTo("userId", uid)
                .whereEqualTo("projectId", projectId)
                .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                    if (error != null) { close(error); return@addSnapshotListener }
                    if (snapshot != null) {
                        val pending = mutableSetOf<String>()
                        val list = snapshot.documents.mapNotNull { doc ->
                            val item = doc.toObject(FiberSplice::class.java)?.copy(id = doc.id)
                            if (item != null && doc.metadata.hasPendingWrites()) pending.add(doc.id)
                            item
                        }
                        trySend(SyncedCollection(list, pending, snapshot.metadata.isFromCache))
                    }
                }
            awaitClose { reg.remove() }
        }
    }

    suspend fun createSplice(splice: FiberSplice, isOffline: Boolean = false): Result<String> = runCatching {
        val uid = currentUid()
        if (!isCloudSessionActive() || db == null) {
            val newId = splice.id.ifBlank { UUID.randomUUID().toString() }
            val payload = splice.copy(id = newId, userId = uid)
            localSplices.update { it + payload }
            return@runCatching newId
        }
        val docRef = db.collection("splices").document()
        val payload = splice.copy(id = docRef.id, userId = uid)
        if (isOffline) docRef.set(payload) else docRef.set(payload).await()
        docRef.id
    }

    suspend fun deleteSplice(spliceId: String, isOffline: Boolean = false): Result<Unit> = runCatching {
        if (!isCloudSessionActive() || db == null) {
            localSplices.update { it.filterNot { s -> s.id == spliceId } }
            return@runCatching
        }
        val ref = db.collection("splices").document(spliceId)
        if (isOffline) ref.delete() else ref.delete().await()
    }

    // --- Tickets ---

    fun observeTickets(projectId: String): Flow<SyncedCollection<FieldTicket>> {
        if (!isCloudSessionActive()) {
            return localTickets.map { list ->
                SyncedCollection(
                    items = list.filter { it.projectId == projectId }
                        .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L },
                    fromCache = true
                )
            }
        }
        return callbackFlow {
            val uid = Firebase.auth.currentUser?.uid
            if (uid == null || projectId.isBlank() || db == null) {
                trySend(SyncedCollection())
                close()
                return@callbackFlow
            }
            val reg = db.collection("tickets")
                .whereEqualTo("userId", uid)
                .whereEqualTo("projectId", projectId)
                .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                    if (error != null) { close(error); return@addSnapshotListener }
                    if (snapshot != null) {
                        val pending = mutableSetOf<String>()
                        val list = snapshot.documents.mapNotNull { doc ->
                            val item = doc.toObject(FieldTicket::class.java)?.copy(id = doc.id)
                            if (item != null && doc.metadata.hasPendingWrites()) pending.add(doc.id)
                            item
                        }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                        trySend(SyncedCollection(list, pending, snapshot.metadata.isFromCache))
                    }
                }
            awaitClose { reg.remove() }
        }
    }

    suspend fun createTicket(ticket: FieldTicket, isOffline: Boolean = false): Result<String> = runCatching {
        val uid = currentUid()
        val now = Timestamp.now()
        if (!isCloudSessionActive() || db == null) {
            val newId = ticket.id.ifBlank { UUID.randomUUID().toString() }
            val payload = ticket.copy(id = newId, userId = uid, createdAt = now, updatedAt = now)
            localTickets.update { listOf(payload) + it }
            return@runCatching newId
        }
        val docRef = db.collection("tickets").document()
        val payload = ticket.copy(id = docRef.id, userId = uid, createdAt = now, updatedAt = now)
        if (isOffline) docRef.set(payload) else docRef.set(payload).await()
        docRef.id
    }

    suspend fun advanceTicketStatus(ticketId: String, nextStatus: TicketStatus, isOffline: Boolean = false): Result<Unit> = runCatching {
        if (!isCloudSessionActive() || db == null) {
            localTickets.update { list ->
                list.map { if (it.id == ticketId) it.copy(status = nextStatus.name, updatedAt = Timestamp.now()) else it }
            }
            return@runCatching
        }
        val ref = db.collection("tickets").document(ticketId)
        val updates = mapOf("status" to nextStatus.name, "updatedAt" to Timestamp.now())
        if (isOffline) ref.update(updates) else ref.update(updates).await()
    }

    suspend fun deleteTicket(ticketId: String, isOffline: Boolean = false): Result<Unit> = runCatching {
        if (!isCloudSessionActive() || db == null) {
            localTickets.update { it.filterNot { t -> t.id == ticketId } }
            return@runCatching
        }
        val ref = db.collection("tickets").document(ticketId)
        if (isOffline) ref.delete() else ref.delete().await()
    }

    // --- Seed Realistic FTTH Network ---

    suspend fun seedDemoTopology(centerLat: Double, centerLng: Double, isOffline: Boolean = false): Result<String> = runCatching {
        val uid = currentUid()
        val now = Timestamp.now()
        val earlier = Timestamp(Date(System.currentTimeMillis() - 3600_000))
        val pid = if (!isCloudSessionActive() || db == null) UUID.randomUUID().toString() else db.collection("projects").document().id

        val project = FiberProject(
            id = pid, userId = uid, name = "Sector Norte - Red FTTH GPON",
            city = "Santa Teresa del Tuy",
            description = "Despliegue troncal 48H + distribución 12H con cajas CTO 1:16",
            centerLat = centerLat, centerLng = centerLng, createdAt = now, updatedAt = now
        )

        val oltId = UUID.randomUUID().toString()
        val ceo1Id = UUID.randomUUID().toString()
        val poste1Id = UUID.randomUUID().toString()
        val cto1Id = UUID.randomUUID().toString()
        val cto2Id = UUID.randomUUID().toString()
        val cto3Id = UUID.randomUUID().toString()
        val cli1Id = UUID.randomUUID().toString()
        val cli2Id = UUID.randomUUID().toString()

        val nodes = listOf(
            FiberNode(id = oltId, userId = uid, projectId = pid, code = "OLT-01", name = "Nodo Central OLT GPON", nodeType = NodeType.OLT.name, status = ElementStatus.ACTIVE.name, lat = centerLat, lng = centerLng, totalPorts = 16, usedPorts = 4, splitterRatio = "NONE", powerDbm = 5.0, notes = "Sala Técnica Principal | Huawei MA5800-X7"),
            FiberNode(id = ceo1Id, userId = uid, projectId = pid, code = "CEO-01", name = "Manga Empalme Troncal", nodeType = NodeType.CEO.name, status = ElementStatus.ACTIVE.name, lat = centerLat + 0.0012, lng = centerLng + 0.0014, totalPorts = 24, usedPorts = 12, splitterRatio = "1:2", powerDbm = 1.2, notes = "Av. Principal Esq. Calle 4 | Domo 48H"),
            FiberNode(id = poste1Id, userId = uid, projectId = pid, code = "PST-14", name = "Poste Concreto 12m", nodeType = NodeType.POSTE.name, status = ElementStatus.ACTIVE.name, lat = centerLat + 0.0018, lng = centerLng + 0.0005, totalPorts = 0, usedPorts = 0, splitterRatio = "NONE", powerDbm = 0.0, notes = "Calle 4 #120 | Herraje suspensión + coca 20m"),
            FiberNode(id = cto1Id, userId = uid, projectId = pid, code = "CTO-101", name = "Caja NAP Residencial Norte", nodeType = NodeType.CTO.name, status = ElementStatus.ACTIVE.name, lat = centerLat + 0.0023, lng = centerLng + 0.0021, totalPorts = 16, usedPorts = 11, splitterRatio = "1:16", powerDbm = -16.4, notes = "Calle Roble #45 | Splitter PLC 1:16 SC/APC"),
            FiberNode(id = cto2Id, userId = uid, projectId = pid, code = "CTO-102", name = "Caja NAP Plaza Central", nodeType = NodeType.CTO.name, status = ElementStatus.MAINTENANCE.name, lat = centerLat + 0.0005, lng = centerLng + 0.0028, totalPorts = 8, usedPorts = 7, splitterRatio = "1:8", powerDbm = -21.8, notes = "Plaza Central | Atenuación elevada (-21.8 dBm)"),
            FiberNode(id = cto3Id, userId = uid, projectId = pid, code = "CTO-103", name = "Caja NAP Sector Sur", nodeType = NodeType.CTO.name, status = ElementStatus.FAULT.name, lat = centerLat - 0.0014, lng = centerLng + 0.0019, totalPorts = 16, usedPorts = 6, splitterRatio = "1:16", powerDbm = -34.5, notes = "Av. Sur #88 | ALARMA LOS en distribución"),
            FiberNode(id = cli1Id, userId = uid, projectId = pid, code = "ONT-8421", name = "Abonado Residencial 300M", nodeType = NodeType.CLIENT.name, status = ElementStatus.ACTIVE.name, lat = centerLat + 0.0026, lng = centerLng + 0.0025, totalPorts = 1, usedPorts = 1, splitterRatio = "NONE", powerDbm = -17.9, notes = "Calle Roble #52 | Puerto 4 CTO-101"),
            FiberNode(id = cli2Id, userId = uid, projectId = pid, code = "ONT-9104", name = "Empresa Textil Express", nodeType = NodeType.CLIENT.name, status = ElementStatus.FAULT.name, lat = centerLat - 0.0017, lng = centerLng + 0.0024, totalPorts = 1, usedPorts = 1, splitterRatio = "NONE", powerDbm = -36.0, notes = "Av. Sur #94 | Sin señal óptica (LOS rojo)")
        )

        val cables = listOf(
            FiberCable(id = UUID.randomUUID().toString(), userId = uid, projectId = pid, code = "TRK-01", name = "OLT-01 → CEO-01", cableType = CableType.FEEDER.name, status = ElementStatus.ACTIVE.name, fromNodeId = oltId, toNodeId = ceo1Id, fiberCount = 48, lengthMeters = 215.0, reserveMeters = 25.0, attenuationDbPerKm = 0.25, notes = "ADSS Span 100m - Tubo 1 Azul"),
            FiberCable(id = UUID.randomUUID().toString(), userId = uid, projectId = pid, code = "DST-01", name = "CEO-01 → CTO-101", cableType = CableType.DISTRIBUTION.name, status = ElementStatus.ACTIVE.name, fromNodeId = ceo1Id, toNodeId = cto1Id, fiberCount = 12, lengthMeters = 148.0, reserveMeters = 15.0, attenuationDbPerKm = 0.35, notes = "Hilo 1 Azul fusionado en Bandeja 1"),
            FiberCable(id = UUID.randomUUID().toString(), userId = uid, projectId = pid, code = "DST-02", name = "CEO-01 → CTO-102", cableType = CableType.DISTRIBUTION.name, status = ElementStatus.MAINTENANCE.name, fromNodeId = ceo1Id, toNodeId = cto2Id, fiberCount = 12, lengthMeters = 175.0, reserveMeters = 15.0, attenuationDbPerKm = 0.35, notes = "Revisar macrocurvatura en poste intermedio"),
            FiberCable(id = UUID.randomUUID().toString(), userId = uid, projectId = pid, code = "DST-03", name = "CEO-01 → CTO-103", cableType = CableType.DISTRIBUTION.name, status = ElementStatus.FAULT.name, fromNodeId = ceo1Id, toNodeId = cto3Id, fiberCount = 12, lengthMeters = 295.0, reserveMeters = 20.0, attenuationDbPerKm = 0.35, notes = "Corte reportado a 180m desde CEO-01"),
            FiberCable(id = UUID.randomUUID().toString(), userId = uid, projectId = pid, code = "DRP-01", name = "CTO-101 → ONT-8421", cableType = CableType.DROP.name, status = ElementStatus.ACTIVE.name, fromNodeId = cto1Id, toNodeId = cli1Id, fiberCount = 1, lengthMeters = 58.0, reserveMeters = 5.0, attenuationDbPerKm = 0.40, notes = "Drop 1 hilo G.657A2"),
            FiberCable(id = UUID.randomUUID().toString(), userId = uid, projectId = pid, code = "DRP-02", name = "CTO-103 → ONT-9104", cableType = CableType.DROP.name, status = ElementStatus.FAULT.name, fromNodeId = cto3Id, toNodeId = cli2Id, fiberCount = 1, lengthMeters = 64.0, reserveMeters = 5.0, attenuationDbPerKm = 0.40, notes = "Afectado por corte en DST-03")
        )

        val splices = listOf(
            FiberSplice(id = UUID.randomUUID().toString(), userId = uid, projectId = pid, enclosureNodeId = ceo1Id, inCableName = "TRK-01 (48H)", inStrand = 1, outCableName = "DST-01 (12H)", outStrand = 1, spliceType = SpliceType.FUSION.name, lossDb = 0.04, notes = "Fusión verificada OTDR"),
            FiberSplice(id = UUID.randomUUID().toString(), userId = uid, projectId = pid, enclosureNodeId = ceo1Id, inCableName = "TRK-01 (48H)", inStrand = 2, outCableName = "DST-02 (12H)", outStrand = 1, spliceType = SpliceType.FUSION.name, lossDb = 0.06, notes = "Hilo Naranja alimentación Plaza"),
            FiberSplice(id = UUID.randomUUID().toString(), userId = uid, projectId = pid, enclosureNodeId = ceo1Id, inCableName = "TRK-01 (48H)", inStrand = 3, outCableName = "DST-03 (12H)", outStrand = 1, spliceType = SpliceType.FUSION.name, lossDb = 0.05, notes = "Hilo Verde alimentación Sur")
        )

        val tickets = listOf(
            FieldTicket(id = UUID.randomUUID().toString(), userId = uid, projectId = pid, title = "Corte fibra troncal Av. Sur (LOS)", category = TicketCategory.FIBER_CUT.name, priority = TicketPriority.CRITICAL.name, status = TicketStatus.OPEN.name, nodeCode = "CTO-103", description = "Pérdida total de señal (-34.5 dBm) en CTO-103. Se requiere empalme en poste PST-22.", createdAt = earlier, updatedAt = earlier),
            FieldTicket(id = UUID.randomUUID().toString(), userId = uid, projectId = pid, title = "Alta atenuación en CTO-102", category = TicketCategory.HIGH_ATTENUATION.name, priority = TicketPriority.HIGH.name, status = TicketStatus.IN_PROGRESS.name, nodeCode = "CTO-102", description = "Potencia en -21.8 dBm (límite GPON). Revisar fusión en CEO-01.", createdAt = earlier, updatedAt = now)
        )

        if (!isCloudSessionActive() || db == null) {
            localProjects.update { listOf(project) + it }
            localNodes.update { it + nodes }
            localCables.update { it + cables }
            localSplices.update { it + splices }
            localTickets.update { it + tickets }
            return@runCatching pid
        }

        val projRef = db.collection("projects").document(pid)
        if (isOffline) projRef.set(project) else projRef.set(project).await()
        nodes.forEach { n -> val r = db.collection("nodes").document(n.id); if (isOffline) r.set(n) else r.set(n).await() }
        cables.forEach { c -> val r = db.collection("cables").document(c.id); if (isOffline) r.set(c) else r.set(c).await() }
        splices.forEach { s -> val r = db.collection("splices").document(s.id); if (isOffline) r.set(s) else r.set(s).await() }
        tickets.forEach { t -> val r = db.collection("tickets").document(t.id); if (isOffline) r.set(t) else r.set(t).await() }

        pid
    }
}
