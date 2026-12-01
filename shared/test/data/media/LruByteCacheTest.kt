package nl.petrichor.app.data.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LruByteCacheTest {
    // Each value weighs its length, so "aaa" is 3 bytes.
    private fun cache(maxBytes: Long) = LruByteCache<String, String>(maxBytes) { it.length.toLong() }

    @Test
    fun `the least recently used entries are evicted once the byte budget is exceeded`() {
        val cache = cache(maxBytes = 6)
        cache.put("a", "aaa")
        cache.put("b", "bbb")

        cache.put("c", "ccc")

        assertNull(cache["a"])
        assertNotNull(cache["b"])
        assertNotNull(cache["c"])
    }

    @Test
    fun `reading an entry protects it from the next eviction`() {
        val cache = cache(maxBytes = 6)
        cache.put("a", "aaa")
        cache.put("b", "bbb")

        cache["a"]
        cache.put("c", "ccc")

        assertNotNull(cache["a"])
        assertNull(cache["b"])
    }

    @Test
    fun `replacing an entry counts only its new size`() {
        val cache = cache(maxBytes = 6)
        cache.put("a", "aaaaa")
        cache.put("a", "a")

        cache.put("b", "bbbbb")

        assertEquals(2, cache.size)
    }

    @Test
    fun `an entry larger than the whole budget is still kept as the newest`() {
        val cache = cache(maxBytes = 4)
        cache.put("small", "ss")

        cache.put("huge", "hhhhhhhh")

        assertEquals("hhhhhhhh", cache["huge"])
        assertNull(cache["small"])
    }
}
