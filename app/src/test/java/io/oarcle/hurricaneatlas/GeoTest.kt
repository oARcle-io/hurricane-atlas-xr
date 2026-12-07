package io.oarcle.hurricaneatlas

import io.oarcle.hurricaneatlas.data.Filters
import io.oarcle.hurricaneatlas.data.Geo
import io.oarcle.hurricaneatlas.data.Storm
import io.oarcle.hurricaneatlas.data.TrackPoint
import io.oarcle.hurricaneatlas.data.saffirSimpson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoTest {
    private fun storm(year: Int, cat: Int, vararg pts: Pair<Double, Double>) = Storm(
        "AL01$year", "Test", year, 100, 950, cat, "", "",
        pts.map { TrackPoint("", it.first, it.second, 100, 950) },
    )

    @Test fun saffirSimpsonThresholds() {
        assertEquals(0, saffirSimpson(63)); assertEquals(1, saffirSimpson(64)); assertEquals(2, saffirSimpson(83))
        assertEquals(3, saffirSimpson(96)); assertEquals(4, saffirSimpson(113)); assertEquals(5, saffirSimpson(137))
    }

    @Test fun oneDegreeLatitudeIsAbout111Km() {
        assertEquals(111.2, Geo.haversineKm(16.0, -61.5, 17.0, -61.5), 0.5)
    }

    @Test fun closestApproachUsesSegmentNotOnlyFixes() {
        // Track passes straight over Guadeloupe between two fixes 6 degrees apart.
        val s = storm(1989, 5, 16.25 to -64.58, 16.25 to -58.58)
        assertTrue(Geo.closestApproachKm(s, 16.25, -61.58) < 5.0)
    }

    @Test fun filters() {
        val s = storm(1995, 4, 0.0 to 0.0)
        assertTrue(Filters().accepts(s))
        assertTrue(Filters(decade = 1990, minCategory = 4).accepts(s))
        assertFalse(Filters(decade = 2000).accepts(s))
        assertFalse(Filters(minCategory = 5).accepts(s))
    }
}
