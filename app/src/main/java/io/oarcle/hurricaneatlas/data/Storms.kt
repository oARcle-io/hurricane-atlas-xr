package io.oarcle.hurricaneatlas.data

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** One 6-hourly HURDAT2 fix. Wind in knots, pressure in millibars (null = not recorded). */
data class TrackPoint(
    val time: String,
    val lat: Double,
    val lon: Double,
    val windKt: Int?,
    val pressureMb: Int?,
)

data class Storm(
    val id: String,
    val name: String,
    val year: Int,
    val maxWindKt: Int,
    val minPressureMb: Int?,
    val maxCategory: Int,
    val start: String,
    val end: String,
    val points: List<TrackPoint>,
) {
    val decade: Int get() = year / 10 * 10
}

data class Island(val name: String, val lat: Double, val lon: Double)

/** Approximate island centres (decimal degrees). Guadeloupe is the default. */
val ISLANDS = listOf(
    Island("Guadeloupe", 16.25, -61.58),
    Island("Martinique", 14.64, -61.02),
    Island("Dominica", 15.41, -61.37),
    Island("Antigua", 17.07, -61.80),
    Island("Saint-Martin", 18.07, -63.05),
    Island("Barbados", 13.19, -59.54),
    Island("Saint Lucia", 13.91, -60.98),
)

/** Saffir-Simpson category from 1-minute sustained wind in knots (0 = below hurricane strength). */
fun saffirSimpson(windKt: Int?): Int = when {
    windKt == null || windKt < 64 -> 0
    windKt < 83 -> 1
    windKt < 96 -> 2
    windKt < 113 -> 3
    windKt < 137 -> 4
    else -> 5
}

object StormParser {
    fun parse(json: String): List<Storm> {
        val arr: JSONArray = JSONObject(json).getJSONArray("storms")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val pts = o.getJSONArray("points")
            Storm(
                id = o.getString("id"),
                name = o.getString("name"),
                year = o.getInt("year"),
                maxWindKt = o.getInt("maxWindKt"),
                minPressureMb = if (o.isNull("minPressureMb")) null else o.getInt("minPressureMb"),
                maxCategory = o.getInt("maxCategory"),
                start = o.getString("start"),
                end = o.getString("end"),
                points = (0 until pts.length()).map { j ->
                    val p = pts.getJSONArray(j)
                    TrackPoint(
                        time = p.getString(0),
                        lat = p.getDouble(1),
                        lon = p.getDouble(2),
                        windKt = if (p.isNull(3)) null else p.getInt(3),
                        pressureMb = if (p.isNull(4)) null else p.getInt(4),
                    )
                },
            )
        }
    }
}

object Geo {
    private const val EARTH_RADIUS_KM = 6371.0

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * EARTH_RADIUS_KM * asin(min(1.0, sqrt(a)))
    }

    /**
     * Closest approach of a track to a point, in km. Each segment between two fixes is
     * sampled every ~1/20 of its length, which is well under 10 km for 6-hourly fixes.
     */
    fun closestApproachKm(storm: Storm, lat: Double, lon: Double): Double {
        var best = Double.MAX_VALUE
        val pts = storm.points
        for (i in pts.indices) {
            best = min(best, haversineKm(pts[i].lat, pts[i].lon, lat, lon))
            if (i > 0) {
                val a = pts[i - 1]
                val b = pts[i]
                for (k in 1 until 20) {
                    val f = k / 20.0
                    best = min(best, haversineKm(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f, lat, lon))
                }
            }
        }
        return best
    }
}

/** Pure filter logic, shared by the 3D scene and the panel. */
data class Filters(val decade: Int? = null, val minCategory: Int = 1) {
    fun accepts(s: Storm): Boolean =
        (decade == null || s.decade == decade) && s.maxCategory >= max(1, minCategory)
}
