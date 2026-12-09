package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

// --- Domain Enums (safe deserialization helpers prevent schema drift crashes) ---

enum class NodeType(val label: String, val shortLabel: String, val defaultPorts: Int) {
    OLT("OLT / POP Central", "OLT", 16),
    POSTE("Poste", "POS", 0),
    CTO("Caja CTO (NAP)", "CTO", 16),
    CEO("Caja CEO (Empalme)", "CEO", 24),
    CLIENT("Cliente (ONT)", "ONT", 1);

    companion object {
        fun fromRaw(raw: String): NodeType = entries.firstOrNull { it.name == raw } ?: POSTE
    }
}

enum class ElementStatus(val label: String) {
    ACTIVE("Activo"),
    PLANNED("Planeado"),
    MAINTENANCE("Mantenimiento"),
    FAULT("Falla / LOS");

    companion object {
        fun fromRaw(raw: String): ElementStatus = entries.firstOrNull { it.name == raw } ?: ACTIVE
    }
}

enum class CableType(val label: String, val defaultFibers: Int, val defaultAttenDbPerKm: Double) {
    BACKBONE("Backbone", 96, 0.25),
    FEEDER("Troncal / Feeder", 24, 0.35),
    DISTRIBUTION("Distribución", 12, 0.35),
    DROP("Acometida Drop", 1, 0.40);

    companion object {
        fun fromRaw(raw: String): CableType = entries.firstOrNull { it.name == raw } ?: DISTRIBUTION
    }
}

enum class SpliceType(val label: String, val defaultLossDb: Double) {
    FUSION("Fusión", 0.05),
    CONNECTOR("Conector SC/APC", 0.30),
    SPLITTER_1_8("Splitter 1:8", 10.5),
    SPLITTER_1_16("Splitter 1:16", 13.8);

    companion object {
        fun fromRaw(raw: String): SpliceType = entries.firstOrNull { it.name == raw } ?: FUSION
    }
}

enum class TicketCategory(val label: String) {
    FIBER_CUT("Corte de fibra"),
    HIGH_ATTENUATION("Atenuación alta"),
    DAMAGED_BOX("Caja dañada"),
    NEW_INSTALL("Nueva instalación"),
    MAINTENANCE("Mantenimiento");

    companion object {
        fun fromRaw(raw: String): TicketCategory = entries.firstOrNull { it.name == raw } ?: MAINTENANCE
    }
}

enum class TicketPriority(val label: String) {
    LOW("Baja"),
    MEDIUM("Media"),
    HIGH("Alta"),
    CRITICAL("Crítica");

    companion object {
        fun fromRaw(raw: String): TicketPriority = entries.firstOrNull { it.name == raw } ?: MEDIUM
    }
}

enum class TicketStatus(val label: String) {
    OPEN("Abierto"),
    IN_PROGRESS("En curso"),
    RESOLVED("Resuelto");

    companion object {
        fun fromRaw(raw: String): TicketStatus = entries.firstOrNull { it.name == raw } ?: OPEN
    }
}

// --- Firestore Data Models (All properties have defaults; zero `is`-prefixed Booleans) ---

@Keep
@IgnoreExtraProperties
data class FiberProject(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val city: String = "",
    val description: String = "",
    val centerLat: Double = 19.4326,
    val centerLng: Double = -99.1332,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FiberNode(
    @DocumentId val id: String = "",
    val userId: String = "",
    val projectId: String = "",
    val code: String = "",
    val name: String = "",
    val nodeType: String = NodeType.CTO.name,
    val status: String = ElementStatus.ACTIVE.name,
    val lat: Double = 19.4326,
    val lng: Double = -99.1332,
    val totalPorts: Int = 16,
    val usedPorts: Int = 0,
    val splitterRatio: String = "1:16",
    val powerDbm: Double = -16.5,
    val parentNodeId: String? = null,
    val notes: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val typeEnum: NodeType get() = NodeType.fromRaw(nodeType)
    val statusEnum: ElementStatus get() = ElementStatus.fromRaw(status)
    val freePorts: Int get() = (totalPorts - usedPorts).coerceAtLeast(0)
}

@Keep
@IgnoreExtraProperties
data class FiberCable(
    @DocumentId val id: String = "",
    val userId: String = "",
    val projectId: String = "",
    val code: String = "",
    val name: String = "",
    val cableType: String = CableType.DISTRIBUTION.name,
    val status: String = ElementStatus.ACTIVE.name,
    val fromNodeId: String = "",
    val toNodeId: String = "",
    val fiberCount: Int = 12,
    val lengthMeters: Double = 100.0,
    val reserveMeters: Double = 0.0,
    val attenuationDbPerKm: Double = 0.35,
    val notes: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val typeEnum: CableType get() = CableType.fromRaw(cableType)
    val statusEnum: ElementStatus get() = ElementStatus.fromRaw(status)
    val totalMeters: Double get() = lengthMeters + reserveMeters
    val estimatedLossDb: Double get() = (totalMeters / 1000.0) * attenuationDbPerKm
}

@Keep
@IgnoreExtraProperties
data class FiberSplice(
    @DocumentId val id: String = "",
    val userId: String = "",
    val projectId: String = "",
    val enclosureNodeId: String = "",
    val inCableName: String = "",
    val inStrand: Int = 1,
    val outCableName: String = "",
    val outStrand: Int = 1,
    val spliceType: String = SpliceType.FUSION.name,
    val lossDb: Double = 0.05,
    val notes: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val typeEnum: SpliceType get() = SpliceType.fromRaw(spliceType)
}

@Keep
@IgnoreExtraProperties
data class FieldTicket(
    @DocumentId val id: String = "",
    val userId: String = "",
    val projectId: String = "",
    val title: String = "",
    val category: String = TicketCategory.MAINTENANCE.name,
    val priority: String = TicketPriority.MEDIUM.name,
    val status: String = TicketStatus.OPEN.name,
    val nodeCode: String? = null,
    val description: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val categoryEnum: TicketCategory get() = TicketCategory.fromRaw(category)
    val priorityEnum: TicketPriority get() = TicketPriority.fromRaw(priority)
    val statusEnum: TicketStatus get() = TicketStatus.fromRaw(status)
}

// --- Snapshot Wrapper Carrying Real-Time Offline / Pending Sync Metadata ---

data class SyncedCollection<T>(
    val items: List<T> = emptyList(),
    val pendingIds: Set<String> = emptySet(),
    val fromCache: Boolean = false
)

// --- Interactive Map & Engineering Helper Models ---

enum class MapStyleMode(val label: String) {
    DARK_NOC("NOC Oscuro"),
    TOPO("Topográfico"),
    LIGHT_CAD("Plano Claro")
}

enum class MapToolMode(val label: String) {
    SELECT("Seleccionar"),
    ADD_OLT("OLT"),
    ADD_POSTE("Poste"),
    ADD_CTO("CTO"),
    ADD_CEO("CEO"),
    ADD_CLIENT("Cliente"),
    DRAW_CABLE("Cable"),
    FEASIBILITY("Viabilidad")
}

data class LayerVisibility(
    val showOlt: Boolean = true,
    val showPostes: Boolean = true,
    val showCto: Boolean = true,
    val showCeo: Boolean = true,
    val showClients: Boolean = true,
    val showCables: Boolean = true,
    val showCoverage: Boolean = true,
    val showLabels: Boolean = true,
    val showReserves: Boolean = true
)

data class FeasibilityCandidate(
    val node: FiberNode,
    val distanceMeters: Double,
    val estimatedRxDbm: Double,
    val feasible: Boolean
)

data class FeasibilityResult(
    val targetLat: Double,
    val targetLng: Double,
    val radiusMeters: Double,
    val candidates: List<FeasibilityCandidate>
) {
    val approved: Boolean get() = candidates.any { it.feasible }
    val bestCandidate: FeasibilityCandidate? get() = candidates.firstOrNull { it.feasible } ?: candidates.firstOrNull()
}

data class SyncLogEntry(
    val timestampLabel: String,
    val message: String,
    val pendingCount: Int,
    val synced: Boolean
)

// --- Geographic & Optical Engineering Utilities ---

object FiberGeoUtils {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return EARTH_RADIUS_M * c
    }

    fun evaluateFeasibility(
        targetLat: Double,
        targetLng: Double,
        nodes: List<FiberNode>,
        maxRadiusMeters: Double = 250.0
    ): FeasibilityResult {
        val ctos = nodes.filter { it.typeEnum == NodeType.CTO }
        val candidates = ctos.map { cto ->
            val dist = haversineMeters(targetLat, targetLng, cto.lat, cto.lng)
            // Estimated drop loss: 0.40 dB/km + 2 connectors (0.6 dB) + 1 mechanical/fusion (0.15 dB)
            val dropLoss = (dist / 1000.0) * 0.40 + 0.75
            val estRx = cto.powerDbm - dropLoss
            val isOk = dist <= maxRadiusMeters && cto.freePorts > 0 && cto.statusEnum != ElementStatus.FAULT && estRx >= -27.0
            FeasibilityCandidate(
                node = cto,
                distanceMeters = dist,
                estimatedRxDbm = estRx,
                feasible = isOk
            )
        }.sortedBy { it.distanceMeters }.take(5)

        return FeasibilityResult(
            targetLat = targetLat,
            targetLng = targetLng,
            radiusMeters = maxRadiusMeters,
            candidates = candidates
        )
    }

    fun buildGeoJsonExport(
        project: FiberProject?,
        nodes: List<FiberNode>,
        cables: List<FiberCable>
    ): String {
        val features = JSONArray()
        val nodeById = nodes.associateBy { it.id }

        nodes.forEach { n ->
            val props = JSONObject().apply {
                put("code", n.code)
                put("name", n.name)
                put("type", n.nodeType)
                put("status", n.status)
                put("ports", "${n.usedPorts}/${n.totalPorts}")
                put("splitter", n.splitterRatio)
                put("powerDbm", n.powerDbm)
            }
            val geom = JSONObject().apply {
                put("type", "Point")
                put("coordinates", JSONArray().apply { put(n.lng); put(n.lat) })
            }
            features.put(JSONObject().apply {
                put("type", "Feature")
                put("properties", props)
                put("geometry", geom)
            })
        }

        cables.forEach { c ->
            val from = nodeById[c.fromNodeId] ?: return@forEach
            val to = nodeById[c.toNodeId] ?: return@forEach
            val props = JSONObject().apply {
                put("code", c.code)
                put("name", c.name)
                put("cableType", c.cableType)
                put("status", c.status)
                put("fiberCount", c.fiberCount)
                put("lengthMeters", c.lengthMeters)
                put("reserveMeters", c.reserveMeters)
            }
            val coords = JSONArray().apply {
                put(JSONArray().apply { put(from.lng); put(from.lat) })
                put(JSONArray().apply { put(to.lng); put(to.lat) })
            }
            val geom = JSONObject().apply {
                put("type", "LineString")
                put("coordinates", coords)
            }
            features.put(JSONObject().apply {
                put("type", "Feature")
                put("properties", props)
                put("geometry", geom)
            })
        }

        return JSONObject().apply {
            put("type", "FeatureCollection")
            put("project", project?.name ?: "Fibermaps")
            put("features", features)
        }.toString(2)
    }

    fun buildBomSummary(
        project: FiberProject?,
        nodes: List<FiberNode>,
        cables: List<FiberCable>,
        splices: List<FiberSplice>
    ): String {
        val sb = StringBuilder()
        sb.appendLine("=== LISTA DE MATERIALES (BOM) - FIBERMAPS ===")
        sb.appendLine("Proyecto: ${project?.name ?: "Sin proyecto"} (${project?.city.orEmpty()})")
        sb.appendLine()
        sb.appendLine("ELEMENTOS ACTIVOS Y PASIVOS:")
        NodeType.entries.forEach { t ->
            val count = nodes.count { it.typeEnum == t }
            if (count > 0) sb.appendLine(" - ${t.label}: $count uds")
        }
        sb.appendLine()
        sb.appendLine("CABLEADO ÓPTICO (incl. reserva técnica):")
        CableType.entries.forEach { ct ->
            val group = cables.filter { it.typeEnum == ct }
            if (group.isNotEmpty()) {
                val totalM = group.sumOf { it.totalMeters }
                val resM = group.sumOf { it.reserveMeters }
                sb.appendLine(" - ${ct.label}: ${group.size} tramos | ${"%.1f".format(totalM)} m (reserva: ${"%.0f".format(resM)} m)")
            }
        }
        sb.appendLine()
        sb.appendLine("EMPALMES Y CONECTORES:")
        sb.appendLine(" - Total registrados: ${splices.size}")
        return sb.toString()
    }
}
