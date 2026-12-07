package io.oarcle.hurricaneatlas.content

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.ToggleableChip
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.Material
import io.oarcle.hurricaneatlas.data.Filters
import io.oarcle.hurricaneatlas.data.Geo
import io.oarcle.hurricaneatlas.data.ISLANDS
import io.oarcle.hurricaneatlas.data.Island
import io.oarcle.hurricaneatlas.data.Storm
import io.oarcle.hurricaneatlas.data.StormParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val TAG = "HurricaneAtlas"
private const val NEAR_KM = 100.0

// Must match pico.spatial.windowcontainer.defaultsize in AndroidManifest.xml.
private val VOLUME_W = 1600.dp
private val VOLUME_H = 1000.dp
private val VOLUME_D = 1000.dp
private val PANEL_W = 560.dp
private val PANEL_H = 900.dp

private val DECADES = listOf(1980, 1990, 2000, 2010, 2020)

private data class AtlasData(val storms: List<Storm>, val coast: List<List<Pair<Double, Double>>>)

private fun loadAtlas(json: String, coastJson: String): AtlasData {
    val storms = StormParser.parse(json)
    val lines = JSONObject(coastJson).getJSONArray("lines")
    val coast = (0 until lines.length()).map { i ->
        val l = lines.getJSONArray(i)
        (0 until l.length()).map { j -> l.getJSONArray(j).let { it.getDouble(0) to it.getDouble(1) } }
    }
    return AtlasData(storms, coast)
}

@Composable
fun HomeVolume() {
    val context = LocalContext.current
    val converter = LocalPhysicalLengthConverter.current

    val data by produceState<AtlasData?>(null) {
        value = withContext(Dispatchers.IO) {
            val s = context.assets.open("storms.json").use { it.readBytes().decodeToString() }
            val c = context.assets.open("coast.json").use { it.readBytes().decodeToString() }
            loadAtlas(s, c)
        }
        Log.i(TAG, "atlas loaded: ${value?.storms?.size} storms")
    }

    var filters by remember { mutableStateOf(Filters()) }
    var island by remember { mutableStateOf(ISLANDS.first()) }
    var selected by remember { mutableStateOf<Storm?>(null) }
    var scene by remember { mutableStateOf<AtlasScene?>(null) }

    val atlas = data
    if (atlas == null) {
        Text("Loading the atlas…", color = PicoTheme.colorScheme.labelPrimary)
        return
    }

    val visible = remember(atlas, filters) { atlas.storms.filter(filters::accepts) }
    val nearby = remember(visible, island) {
        visible.map { it to Geo.closestApproachKm(it, island.lat, island.lon) }
            .filter { it.second <= NEAR_KM }
            .sortedByDescending { it.first.year }
    }

    // Scene sizing in meters, from the volume size in dp.
    val wM = converter.dpToLength(VOLUME_W, LengthUnit.Meters)
    val hM = converter.dpToLength(VOLUME_H, LengthUnit.Meters)
    val dM = converter.dpToLength(VOLUME_D, LengthUnit.Meters)
    val panelWM = converter.dpToLength(PANEL_W, LengthUnit.Meters)

    DisposableEffect(Unit) { onDispose { scene?.dispose() } }

    LaunchedEffect(scene, visible) { scene?.setVisible(visible.map { it.id }.toSet()) }
    LaunchedEffect(scene, selected) { scene?.select(selected) }
    LaunchedEffect(scene, island) { scene?.showIsland(island, NEAR_KM) }

    SpatialView(
        modifier = Modifier.fillMaxSize().pointerInput(atlas) {
            detectSpatialTapGesture(context = context, targetedToEntity = TargetEntity.any()) { tap ->
                val id = scene?.stormIdOf(tap.targetEntity)
                if (id != null) {
                    selected = atlas.storms.firstOrNull { it.id == id }
                    Log.i(TAG, "3D tap -> $id")
                }
            }
        },
        initial = { content, attachments ->
            val margin = 0.04f * wM
            val mapW = minOf(wM - panelWM - 3 * margin, (dM - 2 * margin) / 0.63f)
            val mapCenter = Vector3(-wM / 2 + margin + mapW / 2, -hM / 2 + 0.05f * hM, 0f)
            val s = AtlasScene(mapW, mapCenter, maxTrackHeightM = 0.32f * hM)
            val t0 = System.currentTimeMillis()
            s.buildBase(atlas.coast)
            val t1 = System.currentTimeMillis()
            s.buildStorms(atlas.storms)
            Log.i(TAG, "build times: base ${t1 - t0} ms, storms ${System.currentTimeMillis() - t1} ms")
            content.addEntity(s.root)
            val panelEntity = attachments.entity(id = "panel")
            Log.i(TAG, "panel attachment entity: ${panelEntity != null}")
            panelEntity?.apply {
                components[TransformComponent::class.java]?.setPosition(
                    Vector3(wM / 2 - margin - panelWM / 2, 0f, dM * 0.25f),
                )
                content.addEntity(this)
            }
            Log.i(TAG, "scene ready: map ${mapW}m x ${s.mapDepthM}m, volume ${wM}x${hM}x${dM}m")
            scene = s
        },
        attachments = {
            AttachmentPanel(id = "panel") {
                ControlPanel(
                    filters = filters, onFilters = { filters = it; selected = null },
                    island = island, onIsland = { island = it },
                    visibleCount = visible.size, nearby = nearby,
                    selected = selected, onSelect = { selected = it },
                    closestKm = selected?.let { Geo.closestApproachKm(it, island.lat, island.lon) },
                )
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlPanel(
    filters: Filters,
    onFilters: (Filters) -> Unit,
    island: Island,
    onIsland: (Island) -> Unit,
    visibleCount: Int,
    nearby: List<Pair<Storm, Double>>,
    selected: Storm?,
    onSelect: (Storm?) -> Unit,
    closestKm: Double?,
) {
    val label = PicoTheme.colorScheme.labelPrimary
    Column(
        modifier = Modifier
            .size(PANEL_W, PANEL_H)
            .clip(RoundedCornerShape(36.dp))
            .backgroundMaterial(true, Material.Regular)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Hurricane Atlas XR", color = label, style = PicoTheme.typography.titleLarge)
        Text("$visibleCount hurricanes shown · NOAA HURDAT2 1980–2025", color = label, style = PicoTheme.typography.labelLarge)

        Text("Decade", color = label, style = PicoTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ToggleableChip(label = { Text("All") }, isToggleOn = filters.decade == null, onClick = { onFilters(filters.copy(decade = null)) })
            DECADES.forEach { d ->
                ToggleableChip(label = { Text("${d}s") }, isToggleOn = filters.decade == d, onClick = { onFilters(filters.copy(decade = d)) })
            }
        }
        Text("Peak category (Saffir-Simpson)", color = label, style = PicoTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..5).forEach { c ->
                ToggleableChip(label = { Text(if (c == 5) "5" else "$c+") }, isToggleOn = filters.minCategory == c, onClick = { onFilters(filters.copy(minCategory = c)) })
            }
        }
        Text("Island", color = label, style = PicoTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ISLANDS.forEach { i ->
                ToggleableChip(label = { Text(i.name) }, isToggleOn = i == island, onClick = { onIsland(i) })
            }
        }
        HorizontalDivider()
        if (selected != null) {
            StormCard(selected, island, closestKm, onClear = { onSelect(null) })
        } else {
            Text("${nearby.size} passed within 100 km of ${island.name}", color = label, style = PicoTheme.typography.titleSmall)
            LazyColumn(modifier = Modifier.fillMaxWidth().height(330.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(nearby, key = { it.first.id }) { (s, km) ->
                    Button(onClick = { onSelect(s) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${s.year} · ${s.name} · cat. ${s.maxCategory} · ${km.toInt()} km")
                    }
                }
            }
        }
    }
}

@Composable
private fun StormCard(s: Storm, island: Island, closestKm: Double?, onClear: () -> Unit) {
    val label = PicoTheme.colorScheme.labelPrimary
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("${s.name} (${s.year})", color = label, style = PicoTheme.typography.titleLarge)
        Text("Peak category: ${s.maxCategory}", color = label)
        Text("Peak wind: ${s.maxWindKt} kt (${(s.maxWindKt * 1.852).toInt()} km/h)", color = label)
        Text("Min. pressure: ${s.minPressureMb?.let { "$it hPa" } ?: "not recorded"}", color = label)
        Text("From ${s.start.take(10)} to ${s.end.take(10)} (UTC)", color = label)
        closestKm?.let { Text("Closest to ${island.name}: ${it.toInt()} km", color = label) }
        Text("NHC ID: ${s.id}", color = label, style = PicoTheme.typography.labelLarge)
        Spacer(Modifier.height(8.dp))
        Button(onClick = onClear) { Text("Back to list") }
    }
}
