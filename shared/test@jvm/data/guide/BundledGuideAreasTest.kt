package nl.petrichor.app.data.guide

import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.weather.Coordinates
import org.maplibre.spatialk.geojson.PolygonGeometry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for the bundled guide content, reading the real `composeResources/files/guide_areas.geojson`
 * resource. They live in `test@jvm` because compose resources cannot be read in Android local unit
 * tests (no app assets there) — on that target [GuideAreaLocator] degrades to no hand-written guide.
 */
class BundledGuideAreasTest {
    @Test
    fun `bundled netherlands area contains Amsterdam and excludes Berlin`() =
        runTest {
            assertEquals("netherlands", GuideAreaLocator.guideFor(Coordinates(52.3676, 4.9041))?.areaId)
            assertNull(GuideAreaLocator.guideFor(Coordinates(52.52, 13.405)))
        }

    @Test
    fun `bundled guide areas resource parses as polygon features and every id resolves to bundled content`() =
        runTest {
            val areas = GuideAreaLocator.bundledAreas()

            assertTrue(areas.isNotEmpty(), "The bundled guide areas must define at least one area.")
            areas.forEach { area ->
                assertTrue(area.geometry is PolygonGeometry, "Guide area '${area.properties.id}' must be a Polygon or MultiPolygon.")
                assertNotNull(
                    BundledLocationGuides.guides[area.properties.id],
                    "No bundled guide content for area id '${area.properties.id}'.",
                )
            }
        }

    @Test
    fun `every bundled guide is bound to a geographical area`() =
        runTest {
            val areaIds = GuideAreaLocator.bundledAreas().map { it.properties.id }.toSet()

            assertTrue(BundledLocationGuides.guides.isNotEmpty(), "There must be at least one bundled guide.")
            BundledLocationGuides.guides.forEach { (id, guide) ->
                assertTrue(id in areaIds, "Bundled guide '$id' has no GeoJSON area in the bundled guide_areas.geojson resource.")
                assertEquals(id, guide.areaId, "Bundled guide's areaId must match its map key.")
            }
        }
}
