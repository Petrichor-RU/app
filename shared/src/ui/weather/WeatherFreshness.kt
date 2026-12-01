package nl.petrichor.app.ui.weather

import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** How long ago the weather on screen was loaded, e.g. "Updated 5 min ago" or "Updated 2 h ago". */
internal fun updatedAgoText(
    loadedAt: Instant,
    now: Instant,
): String {
    val age = (now - loadedAt).coerceAtLeast(0.minutes)
    return when {
        age < 1.minutes -> "Updated just now"
        age < 1.hours -> "Updated ${age.inWholeMinutes} min ago"
        else -> "Updated ${age.inWholeHours} h ago"
    }
}
