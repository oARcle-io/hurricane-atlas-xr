package io.oarcle.hurricaneatlas.content

import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import io.oarcle.hurricaneatlas.data.Island
import io.oarcle.hurricaneatlas.data.Storm
import io.oarcle.hurricaneatlas.data.saffirSimpson
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Map extent, must match tools/build_storms.py (MAP). */
private const val LON_MIN = -100.0
private const val LON_MAX = -40.0
private const val LAT_MIN = 5.0
private const val LAT_MAX = 40.0
private const val MAX_WIND_KT = 160f

/** Saffir-Simpson colours, index 0 = tropical storm / depression. */
val CATEGORY_COLORS = listOf(
    Color4(0.37f, 0.73f, 1.00f, 1f),
    Color4(1.00f, 0.88f, 0.40f, 1f),
    Color4(1.00f, 0.70f, 0.28f, 1f),
    Color4(1.00f, 0.50f, 0.15f, 1f),
    Color4(0.91f, 0.21f, 0.18f, 1f),
    Color4(0.77f, 0.18f, 0.75f, 1f),
)

/** Simple triangle soup builder for MeshModel. */
private class MeshBuilder {
    val positions = ArrayList<Vector3>()
    val indices = ArrayList<Int>()
    val isEmpty get() = indices.isEmpty()

    fun quad(a: Vector3, b: Vector3, c: Vector3, d: Vector3) {
        val i = positions.size
        positions += listOf(a, b, c, d)
        indices += listOf(i, i + 1, i + 2, i, i + 2, i + 3)
    }

    /** Cross-shaped ribbon (one horizontal + one vertical quad) visible from any angle. */
    fun ribbon(p: Vector3, q: Vector3, halfWidth: Float) {
        val dx = q.x - p.x
        val dz = q.z - p.z
        val len = sqrt(dx * dx + dz * dz)
        if (len < 1e-6f) return
        val side = Vector3(-dz / len * halfWidth, 0f, dx / len * halfWidth)
        val up = Vector3(0f, halfWidth, 0f)
        quad(p + side, p - side, q - side, q + side)
        quad(p + up, p - up, q - up, q + up)
    }

    fun build(name: String): MeshResource =
        MeshResource.createWithMeshModel(MeshModel(positions.toList(), indices.toList()), null, name)
}

private fun unlit(color: Color4, opacity: Float = 1f, global: Boolean = false): UnlitMaterial =
    UnlitMaterial.create(if (opacity < 1f) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE).apply {
        setBaseColor(color)
        if (opacity < 1f) setOpacity(opacity)
        setCullingMode(MaterialCullingMode.NONE)
        // Shared/swapped materials must outlive any single ModelComponent (closed in dispose()).
        if (global) toGlobal()
    }

/**
 * Owns every entity of the atlas. All methods must run on the main thread.
 * Geometry is expressed in meters in the SpatialView frame (origin = volume centre, +Y up, +Z to the user).
 */
class AtlasScene(
    private val mapWidthM: Float,
    private val mapCenter: Vector3,
    private val maxTrackHeightM: Float,
) {
    val root = Entity().apply { setName("atlas_root") }

    // Equirectangular projection with a 22.5° standard parallel.
    private val kx = mapWidthM / (LON_MAX - LON_MIN).toFloat()
    private val kz = kx / cos(Math.toRadians(22.5)).toFloat()
    val mapDepthM = kz * (LAT_MAX - LAT_MIN).toFloat()

    private val brightMats = CATEGORY_COLORS.map { unlit(it, global = true) }
    private val dimMats = CATEGORY_COLORS.map { unlit(it, 0.18f, global = true) }
    private val curtainMat = unlit(Color4(1f, 1f, 1f, 1f), 0.22f, global = true)

    private val stormEntities = LinkedHashMap<String, Entity>()
    private val stormParts = HashMap<String, List<Pair<ModelEntity, Int>>>()
    private var curtain: Entity? = null
    private var islandMarker: Entity? = null
    private var visibleIds: Set<String> = emptySet()
    private var selectedId: String? = null

    fun project(lat: Double, lon: Double, heightM: Float = 0f): Vector3 = Vector3(
        mapCenter.x + ((lon - (LON_MIN + LON_MAX) / 2) * kx).toFloat(),
        mapCenter.y + heightM,
        mapCenter.z - ((lat - (LAT_MIN + LAT_MAX) / 2) * kz).toFloat(),
    )

    private fun inExtent(lat: Double, lon: Double) = lat in LAT_MIN..LAT_MAX && lon in LON_MIN..LON_MAX

    private fun heightFor(windKt: Int?): Float = ((windKt ?: 0).toFloat() / MAX_WIND_KT).coerceIn(0.02f, 1f) * maxTrackHeightM

    fun buildBase(coastLines: List<List<Pair<Double, Double>>>) {
        // Sea plane: createPlane lies in X-Y facing +Z; pitch -90° lays it flat facing up.
        val sea = ModelEntity(MeshResource.createPlane(mapWidthM, mapDepthM, 0.01f), unlit(Color4(0.04f, 0.10f, 0.20f, 1f), 0.92f))
        sea.setName("map_sea")
        sea.components[TransformComponent::class.java]?.setPosition(mapCenter)?.setEulerAngles(EulerAngles(-90f, 0f, 0f))
        root.addChild(sea)

        val coast = MeshBuilder()
        val lift = 0.002f
        for (line in coastLines) {
            for (i in 1 until line.size) {
                val (lonA, latA) = line[i - 1]
                val (lonB, latB) = line[i]
                coast.ribbon(project(latA, lonA, lift), project(latB, lonB, lift), 0.0012f)
            }
        }
        if (!coast.isEmpty) {
            root.addChild(ModelEntity(coast.build("coast"), unlit(Color4(0.85f, 0.80f, 0.62f, 1f))).apply { setName("map_coast") })
        }

        // 10° graticule, very faint.
        val grid = MeshBuilder()
        var lon = LON_MIN
        while (lon <= LON_MAX) {
            grid.ribbon(project(LAT_MIN, lon, 0.001f), project(LAT_MAX, lon, 0.001f), 0.0006f); lon += 10
        }
        var lat = LAT_MIN
        while (lat <= LAT_MAX) {
            grid.ribbon(project(lat, LON_MIN, 0.001f), project(lat, LON_MAX, 0.001f), 0.0006f); lat += 5
        }
        root.addChild(ModelEntity(grid.build("grid"), unlit(Color4(0.5f, 0.65f, 0.8f, 1f), 0.25f)).apply { setName("map_grid") })
    }

    fun buildStorms(storms: List<Storm>) {
        val phys = PhysicsMaterialResource()
        for (s in storms) {
            val holder = Entity().apply { setName("storm_${s.id}") }
            val builders = Array(6) { MeshBuilder() }
            val shapes = ArrayList<ShapeResource>()
            val pts = s.points
            for (i in pts.indices) {
                val a = pts[i]
                if (!inExtent(a.lat, a.lon)) continue
                val pa = project(a.lat, a.lon, heightFor(a.windKt))
                if (i % 2 == 0) shapes += ShapeResource.createSphere(0.012f).offsetByTranslation(pa)
                if (i + 1 < pts.size) {
                    val b = pts[i + 1]
                    if (!inExtent(b.lat, b.lon)) continue
                    builders[saffirSimpson(a.windKt)].ribbon(pa, project(b.lat, b.lon, heightFor(b.windKt)), 0.0022f)
                }
            }
            val parts = ArrayList<Pair<ModelEntity, Int>>()
            builders.forEachIndexed { cat, b ->
                if (!b.isEmpty) {
                    val e = ModelEntity(b.build("trk_${s.id}_$cat"), brightMats[cat])
                    holder.addChild(e)
                    parts += e to cat
                }
            }
            if (shapes.isNotEmpty()) {
                holder.components.set(InteractableComponent())
                holder.components.set(HoverEffectComponent())
                holder.components.set(CollisionComponent(shapes, phys))
            }
            root.addChild(holder)
            stormEntities[s.id] = holder
            stormParts[s.id] = parts
        }
        visibleIds = stormEntities.keys.toSet()
    }

    /** Returns the storm id of a tapped entity (the entity itself or one of its ancestors). */
    fun stormIdOf(entity: Entity?): String? {
        var e = entity
        while (e != null) {
            val n = e.getName()
            if (n.startsWith("storm_")) return n.removePrefix("storm_")
            e = e.getParent()
        }
        return null
    }

    fun setVisible(ids: Set<String>) {
        visibleIds = ids
        stormEntities.forEach { (id, e) -> e.enabled = id in ids }
    }

    fun select(storm: Storm?) {
        selectedId = storm?.id
        stormParts.forEach { (id, parts) ->
            val dim = storm != null && id != storm.id
            parts.forEach { (e, cat) ->
                e.components[ModelComponent::class.java]?.materials?.set(0, if (dim) dimMats[cat] else brightMats[cat])
            }
        }
        curtain?.destroy(true)
        curtain = null
        if (storm != null) {
            val b = MeshBuilder()
            val pts = storm.points
            for (i in 1 until pts.size) {
                val a = pts[i - 1]
                val c = pts[i]
                if (!inExtent(a.lat, a.lon) || !inExtent(c.lat, c.lon)) continue
                b.quad(
                    project(a.lat, a.lon, 0.003f), project(a.lat, a.lon, heightFor(a.windKt)),
                    project(c.lat, c.lon, heightFor(c.windKt)), project(c.lat, c.lon, 0.003f),
                )
            }
            if (!b.isEmpty) {
                curtain = ModelEntity(b.build("curtain"), curtainMat).also { root.addChild(it) }
            }
        }
    }

    fun showIsland(island: Island, radiusKm: Double) {
        islandMarker?.destroy(true)
        val holder = Entity().apply { setName("island_marker") }
        val center = project(island.lat, island.lon, 0.004f)
        holder.addChild(
            ModelEntity(MeshResource.createSphere(0.006f), unlit(Color4(1f, 1f, 1f, 1f))).apply {
                components[TransformComponent::class.java]?.setPosition(center)
            },
        )
        // Circle of `radiusKm` around the island (1° latitude ≈ 111.2 km).
        val ring = MeshBuilder()
        val rDeg = radiusKm / 111.2
        var prev: Vector3? = null
        for (k in 0..72) {
            val t = Math.toRadians(k * 5.0)
            val lat = island.lat + rDeg * sin(t)
            val lon = island.lon + rDeg * cos(t) / cos(Math.toRadians(island.lat))
            val p = project(lat, lon, 0.004f)
            prev?.let { ring.ribbon(it, p, 0.0009f) }
            prev = p
        }
        holder.addChild(ModelEntity(ring.build("ring"), unlit(Color4(1f, 1f, 1f, 1f), 0.8f)))
        root.addChild(holder)
        islandMarker = holder
    }

    fun dispose() {
        if (root.valid) root.destroy(true)
        (brightMats + dimMats + curtainMat).forEach { it.close() }
    }
}
