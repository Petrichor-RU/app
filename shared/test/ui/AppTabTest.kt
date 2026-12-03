package nl.petrichor.app.ui

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class AppTabTest {
    @Test
    fun `the scrim falls in even steps along the bar`() {
        val scrims = AppTab.entries.map { it.scrimAlpha }
        val steps = scrims.zipWithNext { left, right -> left - right }

        assertTrue(steps.all { it > 0f }, "each tab further right shows more of the scene: $scrims")
        assertTrue(steps.all { abs(it - steps.first()) < 1e-6f }, "steps are equal: $steps")
    }

    @Test
    fun `the weather tab shows the most scene and the first tab the least`() {
        val scrims = AppTab.entries.associateWith { it.scrimAlpha }

        assertTrue(scrims.getValue(AppTab.WEATHER) == scrims.values.min())
        assertTrue(scrims.getValue(AppTab.entries.first()) == scrims.values.max())
    }
}
