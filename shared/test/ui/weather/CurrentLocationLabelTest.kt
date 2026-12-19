package nl.petrichor.app.ui.weather

import nl.petrichor.app.data.location.CURRENT_LOCATION_FALLBACK_NAME
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CurrentLocationLabelTest {
    @Test
    fun `a reverse geocoded current location is labelled as the current location`() {
        assertTrue(labelsCurrentLocation("Rotterdam", isCurrentLocation = true))
    }

    @Test
    fun `a picked place is not labelled as the current location`() {
        assertFalse(labelsCurrentLocation("Rotterdam", isCurrentLocation = false))
    }

    @Test
    fun `an unnamed current location is not labelled twice`() {
        assertFalse(labelsCurrentLocation(CURRENT_LOCATION_FALLBACK_NAME, isCurrentLocation = true))
    }
}
