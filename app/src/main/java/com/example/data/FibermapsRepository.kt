package com.example.data

import android.content.Context
import android.util.Log
import com.example.R
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

private const val TAG = "FibermapsRepo"

class FibermapsRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(createConfiguredFirestore(context.applicationContext))

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Debes iniciar sesión con Google para acceder a Fibermaps.")
    }

    // --- Offline / Online Network Control ---

    suspend fun setNetworkEnabled(enabled: Boolean): Result<Unit> {
        return try {
            if (enabled) {
                db.enableNetwork().await()
            } else {
                db.disableNetwork().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "setNetworkEnabled($enabled) warning: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun waitForPendingWrites(): Result<Unit> {
        return try {
            db.waitForPendingWrites().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "waitForPendingWrites warning: ${e.message}")
            Result.failure(e)
        }
    }

    // --- Real-Time Snapshot Listeners (with offline cache & pending-writes metadata) ---

    fun observeProjects(): Flow<SyncedCollection<FiberProject>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/projects"
        emitAll(
            db.collection("users").document(uid).collection("projects")
                .snapshots(MetadataChanges.INCLUDE)
                .map { snap ->
                    val items = snap.documents.mapNotNull { doc ->
                        doc.toObject(FiberProject::class.java, ServerTimestampBehavior.ESTIMATE)
                    }.sortedBy { it.name.lowercase() }
                    val pending = snap.documents
                        .filter { it.metadata.hasPendingWrites() }
                        .map { it.id }
                        .toSet()
                    SyncedCollection(items, pending, snap.metadata.isFromCache)
                }
                .catch { err -> handleFlowError(err, uid, path) }
        )
    }

    fun observeNodes(projectId: String): Flow<SyncedCollection<FiberNode>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/nodes"
        emitAll(
            db.collection("users").document(uid).collection("nodes")
                .whereEqualTo("projectId", projectId)
                .snapshots(MetadataChanges.INCLUDE)
                .map { snap ->
                    val items = snap.documents.mapNotNull { doc ->
                        doc.toObject(FiberNode::class.java, ServerTimestampBehavior.ESTIMATE)
                    }.sortedBy { it.code.lowercase() }
                    val pending = snap.documents
                        .filter { it.metadata.hasPendingWrites() }
                        .map { it.id }
                        .toSet()
                    SyncedCollection(items, pending, snap.metadata.isFromCache)
                }
                .catch { err -> handleFlowError(err, uid, path) }
        )
    }

    fun observeCables(projectId: String): Flow<SyncedCollection<FiberCable>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/cables"
        emitAll(
            db.collection("users").document(uid).collection("cables")
                .whereEqualTo("projectId", projectId)
                .snapshots(MetadataChanges.INCLUDE)
                .map { snap ->
                    val items = snap.documents.mapNotNull { doc ->
                        doc.toObject(FiberCable::class.java, ServerTimestampBehavior.ESTIMATE)
                    }.sortedBy { it.code.lowercase() }
                    val pending = snap.documents
                        .filter { it.metadata.hasPendingWrites() }
                        .map { it.id }
                        .toSet()
                    SyncedCollection(items, pending, snap.metadata.isFromCache)
                }
                .catch { err -> handleFlowError(err, uid, path) }
        )
    }

    fun observeSplices(projectId: String): Flow<SyncedCollection<FiberSplice>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/splices"
        emitAll(
            db.collection("users").document(uid).collection("splices")
                .whereEqualTo("projectId", projectId)
                .snapshots(MetadataChanges.INCLUDE)
                .map { snap ->
                    val items = snap.documents.mapNotNull { doc ->
                        doc.toObject(FiberSplice::class.java, ServerTimestampBehavior.ESTIMATE)
                    }.sortedBy { it.inStrand }
                    val pending = snap.documents
                        .filter { it.metadata.hasPendingWrites() }
                        .map { it.id }
                        .toSet()
                    SyncedCollection(items, pending, snap.metadata.isFromCache)
                }
                .catch { err -> handleFlowError(err, uid, path) }
        )
    }

    fun observeTickets(projectId: String): Flow<SyncedCollection<FieldTicket>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/tickets"
        emitAll(
            db.collection("users").document(uid).collection("tickets")
                .whereEqualTo("projectId", projectId)
                .snapshots(MetadataChanges.INCLUDE)
                .map { snap ->
                    val items = snap.documents.mapNotNull { doc ->
                        doc.toObject(FieldTicket::class.java, ServerTimestampBehavior.ESTIMATE)
                    }.sortedByDescending { it.createdAt?.seconds ?: Long.MAX_VALUE }
                    val pending = snap.documents
                        .filter { it.metadata.hasPendingWrites() }
                        .map { it.id }
                        .toSet()
                    SyncedCollection(items, pending, snap.metadata.isFromCache)
                }
                .catch { err -> handleFlowError(err, uid, path) }
        )
    }

    private fun handleFlowError(error: Throwable, uid: String, path: String): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, OperationType.LIST, path)
        }
        throw error
    }

    // --- Projects CRUD ---

    suspend fun createProject(
        name: String,
        city: String,
        description: String,
        centerLat: Double,
        centerLng: Double,
        offlineMode: Boolean
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/projects"
        return try {
            val uid = requireUserId()
            val cleanName = name.trim().take(80)
            require(cleanName.isNotEmpty()) { "El nombre del proyecto es obligatorio." }
            val ref = db.collection("users").document(uid).collection("projects").document()
            docPath = ref.path
            val payload = mapOf(
                "userId" to uid,
                "name" to cleanName,
                "city" to city.trim().take(80),
                "description" to description.trim().take(300),
                "centerLat" to centerLat.coerceIn(-90.0, 90.0),
                "centerLng" to centerLng.coerceIn(-180.0, 180.0),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val task = ref.set(payload)
            if (!offlineMode) task.await()
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteProject(projectId: String, offlineMode: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/projects/$projectId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("projects").document(projectId)
            docPath = ref.path
            val task = ref.delete()
            if (!offlineMode) task.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- Nodes CRUD ---

    suspend fun createNode(node: FiberNode, offlineMode: Boolean): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/nodes"
        return try {
            val uid = requireUserId()
            val code = node.code.trim().take(32)
            val name = node.name.trim().take(80)
            require(code.isNotEmpty() && name.isNotEmpty()) { "Código y nombre son obligatorios." }
            val totalPorts = node.totalPorts.coerceIn(0, 256)
            val usedPorts = node.usedPorts.coerceIn(0, totalPorts)
            val ref = db.collection("users").document(uid).collection("nodes").document()
            docPath = ref.path
            val payload = mapOf<String, Any?>(
                "userId" to uid,
                "projectId" to node.projectId,
                "code" to code,
                "name" to name,
                "nodeType" to node.typeEnum.name,
                "status" to node.statusEnum.name,
                "lat" to node.lat.coerceIn(-90.0, 90.0),
                "lng" to node.lng.coerceIn(-180.0, 180.0),
                "totalPorts" to totalPorts,
                "usedPorts" to usedPorts,
                "splitterRatio" to node.splitterRatio.trim().take(16),
                "powerDbm" to node.powerDbm.coerceIn(-60.0, 30.0),
                "parentNodeId" to node.parentNodeId?.trim()?.takeIf { it.isNotEmpty() }?.take(128),
                "notes" to node.notes?.trim()?.takeIf { it.isNotEmpty() }?.take(500),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            val task = ref.set(payload)
            if (!offlineMode) task.await()
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateNode(node: FiberNode, offlineMode: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/nodes/${node.id}"
        return try {
            val uid = requireUserId()
            require(node.id.isNotBlank()) { "ID de nodo inválido." }
            val totalPorts = node.totalPorts.coerceIn(0, 256)
            val usedPorts = node.usedPorts.coerceIn(0, totalPorts)
            val ref = db.collection("users").document(uid).collection("nodes").document(node.id)
            docPath = ref.path
            val updates = mapOf<String, Any?>(
                "code" to node.code.trim().take(32).ifEmpty { "N-1" },
                "name" to node.name.trim().take(80).ifEmpty { "Nodo" },
                "nodeType" to node.typeEnum.name,
                "status" to node.statusEnum.name,
                "totalPorts" to totalPorts,
                "usedPorts" to usedPorts,
                "splitterRatio" to node.splitterRatio.trim().take(16),
                "powerDbm" to node.powerDbm.coerceIn(-60.0, 30.0),
                "notes" to node.notes?.trim()?.take(500),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            val task = ref.update(updates)
            if (!offlineMode) task.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteNode(nodeId: String, offlineMode: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/nodes/$nodeId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("nodes").document(nodeId)
            docPath = ref.path
            val task = ref.delete()
            if (!offlineMode) task.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- Cables CRUD ---

    suspend fun createCable(cable: FiberCable, offlineMode: Boolean): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cables"
        return try {
            val uid = requireUserId()
            require(cable.fromNodeId != cable.toNodeId) { "Un cable no puede conectar un nodo consigo mismo." }
            val ref = db.collection("users").document(uid).collection("cables").document()
            docPath = ref.path
            val payload = mapOf<String, Any?>(
                "userId" to uid,
                "projectId" to cable.projectId,
                "code" to cable.code.trim().take(32).ifEmpty { "CAB-01" },
                "name" to cable.name.trim().take(80).ifEmpty { "Tramo Fibra" },
                "cableType" to cable.typeEnum.name,
                "status" to cable.statusEnum.name,
                "fromNodeId" to cable.fromNodeId,
                "toNodeId" to cable.toNodeId,
                "fiberCount" to cable.fiberCount.coerceIn(1, 576),
                "lengthMeters" to cable.lengthMeters.coerceIn(0.0, 100000.0),
                "reserveMeters" to cable.reserveMeters.coerceIn(0.0, 2000.0),
                "attenuationDbPerKm" to cable.attenuationDbPerKm.coerceIn(0.0, 10.0),
                "notes" to cable.notes?.trim()?.takeIf { it.isNotEmpty() }?.take(500),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            val task = ref.set(payload)
            if (!offlineMode) task.await()
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateCable(cable: FiberCable, offlineMode: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cables/${cable.id}"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("cables").document(cable.id)
            docPath = ref.path
            val updates = mapOf<String, Any?>(
                "code" to cable.code.trim().take(32).ifEmpty { "CAB" },
                "name" to cable.name.trim().take(80).ifEmpty { "Tramo" },
                "cableType" to cable.typeEnum.name,
                "status" to cable.statusEnum.name,
                "fiberCount" to cable.fiberCount.coerceIn(1, 576),
                "lengthMeters" to cable.lengthMeters.coerceIn(0.0, 100000.0),
                "reserveMeters" to cable.reserveMeters.coerceIn(0.0, 2000.0),
                "attenuationDbPerKm" to cable.attenuationDbPerKm.coerceIn(0.0, 10.0),
                "notes" to cable.notes?.trim()?.take(500),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            val task = ref.update(updates)
            if (!offlineMode) task.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteCable(cableId: String, offlineMode: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cables/$cableId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("cables").document(cableId)
            docPath = ref.path
            val task = ref.delete()
            if (!offlineMode) task.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- Splices CRUD (TIA-598) ---

    suspend fun createSplice(splice: FiberSplice, offlineMode: Boolean): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/splices"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("splices").document()
            docPath = ref.path
            val payload = mapOf<String, Any?>(
                "userId" to uid,
                "projectId" to splice.projectId,
                "enclosureNodeId" to splice.enclosureNodeId,
                "inCableName" to splice.inCableName.trim().take(80).ifEmpty { "Entrada" },
                "inStrand" to splice.inStrand.coerceIn(1, 144),
                "outCableName" to splice.outCableName.trim().take(80).ifEmpty { "Salida" },
                "outStrand" to splice.outStrand.coerceIn(1, 144),
                "spliceType" to splice.typeEnum.name,
                "lossDb" to splice.lossDb.coerceIn(0.0, 30.0),
                "notes" to splice.notes?.trim()?.takeIf { it.isNotEmpty() }?.take(300),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            val task = ref.set(payload)
            if (!offlineMode) task.await()
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteSplice(spliceId: String, offlineMode: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/splices/$spliceId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("splices").document(spliceId)
            docPath = ref.path
            val task = ref.delete()
            if (!offlineMode) task.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- Field Tickets CRUD ---

    suspend fun createTicket(ticket: FieldTicket, offlineMode: Boolean): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tickets"
        return try {
            val uid = requireUserId()
            val cleanTitle = ticket.title.trim().take(100)
            require(cleanTitle.isNotEmpty()) { "El título de la incidencia es obligatorio." }
            val ref = db.collection("users").document(uid).collection("tickets").document()
            docPath = ref.path
            val payload = mapOf<String, Any?>(
                "userId" to uid,
                "projectId" to ticket.projectId,
                "title" to cleanTitle,
                "category" to ticket.categoryEnum.name,
                "priority" to ticket.priorityEnum.name,
                "status" to TicketStatus.OPEN.name,
                "nodeCode" to ticket.nodeCode?.trim()?.takeIf { it.isNotEmpty() }?.take(32),
                "description" to ticket.description.trim().take(1000),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            val task = ref.set(payload)
            if (!offlineMode) task.await()
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun advanceTicketStatus(ticketId: String, nextStatus: TicketStatus, offlineMode: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tickets/$ticketId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("tickets").document(ticketId)
            docPath = ref.path
            val task = ref.update(
                mapOf(
                    "status" to nextStatus.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            if (!offlineMode) task.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteTicket(ticketId: String, offlineMode: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tickets/$ticketId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("tickets").document(ticketId)
            docPath = ref.path
            val task = ref.delete()
            if (!offlineMode) task.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- Optional User-Triggered FTTH Starter Topology ---

    suspend fun seedDemoTopology(baseLat: Double, baseLng: Double, offlineMode: Boolean): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/projects"
        return try {
            val uid = requireUserId()
            val batch = db.batch()
            val userDoc = db.collection("users").document(uid)

            val projRef = userDoc.collection("projects").document()
            val projId = projRef.id
            docPath = projRef.path
            batch.set(
                projRef,
                mapOf(
                    "userId" to uid,
                    "name" to "Sector Norte GPON",
                    "city" to "Zona Metropolitana",
                    "description" to "Red FTTH de demostración con OLT, caja CEO, postes, CTOs y clientes ONT.",
                    "centerLat" to baseLat,
                    "centerLng" to baseLng,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )

            data class SeedNode(
                val key: String,
                val code: String,
                val name: String,
                val type: NodeType,
                val status: ElementStatus,
                val dLat: Double,
                val dLng: Double,
                val total: Int,
                val used: Int,
                val splitter: String,
                val power: Double,
                val notes: String
            )

            val defs = listOf(
                SeedNode("olt", "OLT-01", "POP Central Norte", NodeType.OLT, ElementStatus.ACTIVE, 0.0, 0.0, 16, 4, "NONE", 5.0, "Huawei MA5800-X7 Clase C+"),
                SeedNode("ceo1", "CEO-01", "Empalme Av. Reforma", NodeType.CEO, ElementStatus.ACTIVE, 0.0014, 0.0018, 24, 14, "1:2", 1.2, "Caja domo 48F con reserva 30m"),
                SeedNode("pos1", "POS-101", "Poste Concreto 9m", NodeType.POSTE, ElementStatus.ACTIVE, 0.0007, 0.0009, 0, 0, "NONE", 0.0, "Herraje suspensión ADSS"),
                SeedNode("cto1", "CTO-01", "NAP Calle Roble", NodeType.CTO, ElementStatus.ACTIVE, 0.0024, 0.0006, 16, 11, "1:16", -15.8, "Splitter preconectorizado SC/APC"),
                SeedNode("cto2", "CTO-02", "NAP Plaza Central", NodeType.CTO, ElementStatus.ACTIVE, 0.0022, 0.0033, 16, 16, "1:16", -16.9, "Caja saturada - evaluar expansión"),
                SeedNode("cto3", "CTO-03", "NAP Av. Industrial", NodeType.CTO, ElementStatus.FAULT, -0.0011, 0.0028, 8, 5, "1:8", -28.4, "Alarma LOS en hilo 3"),
                SeedNode("cto4", "CTO-04", "NAP Residencial Sur", NodeType.CTO, ElementStatus.PLANNED, -0.0018, -0.0012, 16, 0, "1:16", -14.5, "Despliegue programado"),
                SeedNode("cli1", "ONT-401", "Clínica San Lucas", NodeType.CLIENT, ElementStatus.ACTIVE, 0.0030, 0.0002, 1, 1, "NONE", -17.2, "Plan 500 Mbps simétrico"),
                SeedNode("cli2", "ONT-402", "Edificio Mirador", NodeType.CLIENT, ElementStatus.ACTIVE, 0.0028, 0.0013, 1, 1, "NONE", -16.6, "Puerto 4 CTO-01"),
                SeedNode("cli3", "ONT-403", "Taller Eléctrico Sur", NodeType.CLIENT, ElementStatus.FAULT, -0.0016, 0.0035, 1, 1, "NONE", -31.0, "Sin señal óptica")
            )

            val idMap = mutableMapOf<String, String>()
            val coordMap = mutableMapOf<String, Pair<Double, Double>>()
            defs.forEach { s ->
                val ref = userDoc.collection("nodes").document()
                idMap[s.key] = ref.id
                val lat = baseLat + s.dLat
                val lng = baseLng + s.dLng
                coordMap[s.key] = lat to lng
                batch.set(
                    ref,
                    mapOf(
                        "userId" to uid,
                        "projectId" to projId,
                        "code" to s.code,
                        "name" to s.name,
                        "nodeType" to s.type.name,
                        "status" to s.status.name,
                        "lat" to lat,
                        "lng" to lng,
                        "totalPorts" to s.total,
                        "usedPorts" to s.used,
                        "splitterRatio" to s.splitter,
                        "powerDbm" to s.power,
                        "notes" to s.notes,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            fun addCable(code: String, name: String, type: CableType, status: ElementStatus, from: String, to: String, fibers: Int, reserve: Double) {
                val c1 = coordMap[from] ?: return
                val c2 = coordMap[to] ?: return
                val dist = FiberGeoUtils.haversineMeters(c1.first, c1.second, c2.first, c2.second)
                val ref = userDoc.collection("cables").document()
                batch.set(
                    ref,
                    mapOf(
                        "userId" to uid,
                        "projectId" to projId,
                        "code" to code,
                        "name" to name,
                        "cableType" to type.name,
                        "status" to status.name,
                        "fromNodeId" to idMap.getValue(from),
                        "toNodeId" to idMap.getValue(to),
                        "fiberCount" to fibers,
                        "lengthMeters" to dist,
                        "reserveMeters" to reserve,
                        "attenuationDbPerKm" to type.defaultAttenDbPerKm,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            addCable("TRK-48F-01", "Troncal OLT-Poste", CableType.FEEDER, ElementStatus.ACTIVE, "olt", "pos1", 48, 25.0)
            addCable("TRK-48F-02", "Troncal Poste-CEO1", CableType.FEEDER, ElementStatus.ACTIVE, "pos1", "ceo1", 48, 30.0)
            addCable("DST-12F-01", "Dist. Roble", CableType.DISTRIBUTION, ElementStatus.ACTIVE, "ceo1", "cto1", 12, 15.0)
            addCable("DST-12F-02", "Dist. Plaza", CableType.DISTRIBUTION, ElementStatus.ACTIVE, "ceo1", "cto2", 12, 20.0)
            addCable("DST-12F-03", "Dist. Industrial", CableType.DISTRIBUTION, ElementStatus.FAULT, "ceo1", "cto3", 12, 15.0)
            addCable("DST-24F-04", "Expansión Sur", CableType.DISTRIBUTION, ElementStatus.PLANNED, "olt", "cto4", 24, 20.0)
            addCable("DRP-01", "Drop Clínica", CableType.DROP, ElementStatus.ACTIVE, "cto1", "cli1", 1, 5.0)
            addCable("DRP-02", "Drop Mirador", CableType.DROP, ElementStatus.ACTIVE, "cto1", "cli2", 1, 5.0)
            addCable("DRP-03", "Drop Taller", CableType.DROP, ElementStatus.FAULT, "cto3", "cli3", 1, 5.0)

            // Sample TIA-598 splices in CEO-01
            val ceoId = idMap.getValue("ceo1")
            listOf(
                Triple(1, "DST-12F-01", SpliceType.FUSION),
                Triple(2, "DST-12F-02", SpliceType.FUSION),
                Triple(3, "DST-12F-03", SpliceType.FUSION),
                Triple(4, "SPL-OUT-1", SpliceType.SPLITTER_1_8)
            ).forEach { (strand, outName, sType) ->
                val sRef = userDoc.collection("splices").document()
                batch.set(
                    sRef,
                    mapOf(
                        "userId" to uid,
                        "projectId" to projId,
                        "enclosureNodeId" to ceoId,
                        "inCableName" to "TRK-48F-02",
                        "inStrand" to strand,
                        "outCableName" to outName,
                        "outStrand" to strand,
                        "spliceType" to sType.name,
                        "lossDb" to sType.defaultLossDb,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            // Sample field ticket
            val tkRef = userDoc.collection("tickets").document()
            batch.set(
                tkRef,
                mapOf(
                    "userId" to uid,
                    "projectId" to projId,
                    "title" to "Alarma LOS en CTO-03 Industrial",
                    "category" to TicketCategory.HIGH_ATTENUATION.name,
                    "priority" to TicketPriority.CRITICAL.name,
                    "status" to TicketStatus.OPEN.name,
                    "nodeCode" to "CTO-03",
                    "description" to "Potencia RX cayó a -28.4 dBm tras lluvia. Verificar fusión hilo 3 (verde) en CEO-01.",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )

            val task = batch.commit()
            if (!offlineMode) task.await()
            Result.success(projId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    companion object {
        @Volatile
        private var configuredInstance: FirebaseFirestore? = null

        fun createConfiguredFirestore(appContext: Context): FirebaseFirestore {
            return configuredInstance ?: synchronized(this) {
                configuredInstance ?: run {
                    // CRITICAL: Always resolve custom named database ID from firebase_applet_config.xml
                    val databaseId = appContext.getString(R.string.firestore_database_id)
                    val instance = FirebaseFirestore.getInstance(databaseId)
                    runCatching {
                        instance.firestoreSettings = firestoreSettings {
                            setLocalCacheSettings(
                                persistentCacheSettings {
                                    setSizeBytes(100L * 1024L * 1024L) // 100 MB offline local disk cache
                                }
                            )
                        }
                    }.onFailure {
                        Log.d(TAG, "Firestore settings already initialized: ${it.message}")
                    }
                    instance.also { configuredInstance = it }
                }
            }
        }
    }
}
