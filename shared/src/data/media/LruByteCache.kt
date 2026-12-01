package nl.petrichor.app.data.media

/**
 * Least-recently-used cache bounded by an estimated byte size rather than an entry count, so
 * many small thumbnails and a few large photos share one memory budget. Not thread-safe: use it
 * from a single thread (the image loader only touches it on the UI thread).
 *
 * @param maxBytes total estimated size kept; the least recently used entries are evicted beyond it,
 *   but the newest entry is always kept even when it alone exceeds the budget.
 * @param weigh estimated size of one value in bytes.
 */
internal class LruByteCache<V : Any>(
    private val maxBytes: Long,
    private val weigh: (V) -> Long,
) {
    // Insertion-ordered; a hit is re-inserted so the first key is always the least recently used.
    private val entries = LinkedHashMap<String, V>()
    private var totalBytes = 0L

    val size: Int
        get() = entries.size

    operator fun get(key: String): V? = entries.remove(key)?.also { entries[key] = it }

    fun put(
        key: String,
        value: V,
    ) {
        entries.remove(key)?.let { totalBytes -= weigh(it) }
        entries[key] = value
        totalBytes += weigh(value)
        while (totalBytes > maxBytes && entries.size > 1) {
            val eldest = entries.keys.first()
            entries.remove(eldest)?.let { totalBytes -= weigh(it) }
        }
    }
}
