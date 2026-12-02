package nl.petrichor.app.data.affiliate

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.TestClothingTypes
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.ForecastDay
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.data.weather.WeatherSnapshot
import nl.petrichor.app.ui.wardrobe.affiliate.WardrobeGridEntry
import nl.petrichor.app.ui.wardrobe.affiliate.mergeSponsoredIntoGrid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class AffiliateFeedTest {
    private fun item(
        name: String,
        url: String = "https://www.flipkart.com/p/${name.replace(" ", "-")}",
    ) = AffiliateItem(
        id = url,
        name = name,
        store = AffiliateStore.FLIPKART,
        url = url,
        imageUrl = null,
        price = null,
        description = null,
        type = TestClothingTypes.type("Hoodies"),
    )

    private fun feed(
        adapter: AffiliateAdapter,
        countryCode: String? = "IN",
        now: () -> Instant = { Instant.fromEpochSeconds(0) },
        cacheTtl: Duration = 1.hours,
    ) = AffiliateFeed(
        adapters = listOf(StoreAdapter(AffiliateStore.FLIPKART, adapter)),
        maxItems = MAX_AFFILIATE_ITEMS,
        resolveCountryCode = { countryCode },
        typesProvider = { TestClothingTypes.types },
        now = now,
        cacheTtl = cacheTtl,
        random = Random(42), // deterministic shuffle
    )

    private val mumbai = Place("Mumbai", Coordinates(19.0, 72.8), countryCode = "IN")

    /** Collects the feed's streamed emissions and returns the final, complete one. */
    private suspend fun AffiliateFeed.fetchLast(
        place: Place?,
        weather: WeatherSnapshot?,
        onCacheMiss: () -> Unit = {},
    ): List<AffiliateItem> = fetch(place, weather, onCacheMiss).last()

    @Test
    fun `fetch returns the adapter items deduplicated by url and capped at max`() =
        runTest {
            val items =
                (1..8).map { item("Hoodie $it", "https://www.flipkart.com/p/h$it") } +
                    item(
                        "Hoodie 1",
                        "https://www.flipkart.com/p/h1",
                    )
            val feed = feed({ _, _ -> items })
            val result = feed.fetchLast(mumbai, null)
            assertEquals(MAX_AFFILIATE_ITEMS, result.size)
            assertEquals(MAX_AFFILIATE_ITEMS, result.map { it.url }.distinct().size)
        }

    @Test
    fun `items from static adapters are placed in front of the result array`() =
        runTest {
            val staticItems =
                listOf(
                    item("Static jeans", "https://sovrn.co/a").copy(store = AffiliateStore.HM),
                    item("Static cap", "https://sovrn.co/b").copy(store = AffiliateStore.HM),
                )
            val scraped = (1..8).map { item("Hoodie $it", "https://www.flipkart.com/p/h$it") }
            val feed =
                AffiliateFeed(
                    adapters =
                        listOf(
                            StoreAdapter(AffiliateStore.HM, { _, _ -> staticItems }, isStatic = true),
                            StoreAdapter(AffiliateStore.FLIPKART, { _, _ -> scraped }),
                        ),
                    maxItems = MAX_AFFILIATE_ITEMS,
                    resolveCountryCode = { "IN" },
                    typesProvider = { TestClothingTypes.types },
                    random = Random(42),
                )
            val result = feed.fetchLast(mumbai, null)
            assertEquals(MAX_AFFILIATE_ITEMS, result.size)
            // The static items occupy the front slots, ahead of the shuffled scraped items.
            assertEquals(staticItems.toSet(), result.take(staticItems.size).toSet())
        }

    @Test
    fun `a failing adapter degrades silently to an empty list`() =
        runTest {
            val feed = feed({ _, _ -> throw IllegalStateException("blocked") })
            assertEquals(emptyList(), feed.fetchLast(mumbai, null))
        }

    @Test
    fun `a feed timeout degrades to an empty list instead of throwing`() =
        runTest {
            val feed = feed({ _, _ -> awaitCancellation() })
            assertEquals(emptyList(), feed.fetchLast(mumbai, null))
        }

    // --- streaming: each store's items are emitted as that store finishes ---

    @Test
    fun `static store items stream first and a slow store's items are appended when it finishes`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val staticItems = listOf(item("Static jeans", "https://sovrn.co/a").copy(store = AffiliateStore.HM))
            val scraped = listOf(item("Hoodie 1", "https://www.flipkart.com/p/h1"))
            val feed =
                AffiliateFeed(
                    adapters =
                        listOf(
                            StoreAdapter(AffiliateStore.HM, { _, _ -> staticItems }, isStatic = true),
                            StoreAdapter(AffiliateStore.FLIPKART, { _, _ ->
                                gate.await()
                                scraped
                            }),
                        ),
                    maxItems = MAX_AFFILIATE_ITEMS,
                    resolveCountryCode = { "IN" },
                    typesProvider = { TestClothingTypes.types },
                    random = Random(42),
                )
            val emissions = mutableListOf<List<AffiliateItem>>()
            val job = launch { feed.fetch(mumbai, null).collect { emissions += it } }
            // The static store needs no network: its emission arrives while the store is still gated.
            while (emissions.isEmpty()) yield()
            assertEquals(listOf("https://sovrn.co/a"), emissions.last().map { it.url })
            gate.complete(Unit)
            job.join()
            assertEquals(2, emissions.size)
            // The static pick stays in front; the late store's items are appended behind it.
            assertEquals(listOf("https://sovrn.co/a", "https://www.flipkart.com/p/h1"), emissions.last().map { it.url })
        }

    @Test
    fun `a failing store contributes nothing while the static items still stream through`() =
        runTest {
            val feed =
                AffiliateFeed(
                    adapters =
                        listOf(
                            StoreAdapter(
                                AffiliateStore.HM,
                                { _, _ -> listOf(item("Static jeans", "https://sovrn.co/a").copy(store = AffiliateStore.HM)) },
                                isStatic = true,
                            ),
                            StoreAdapter(AffiliateStore.FLIPKART, { _, _ -> error("blocked") }),
                        ),
                    maxItems = MAX_AFFILIATE_ITEMS,
                    resolveCountryCode = { "IN" },
                    typesProvider = { TestClothingTypes.types },
                    random = Random(42),
                )
            val emissions = feed.fetch(mumbai, null).toList()
            assertEquals(2, emissions.size)
            assertEquals(listOf("https://sovrn.co/a"), emissions.first().map { it.url })
            assertEquals(listOf("https://sovrn.co/a"), emissions.last().map { it.url })
        }

    @Test
    fun `a cache hit emits the cached adverts as a single emission`() =
        runTest {
            var calls = 0
            val feed =
                feed({ _, _ ->
                    calls++
                    listOf(item("Hoodie"))
                })
            feed.fetch(mumbai, null).toList() // warm the cache
            val callsAfterWarm = calls
            val emissions = feed.fetch(mumbai, null).toList()
            assertEquals(1, emissions.size)
            assertEquals(listOf(item("Hoodie")), emissions.single())
            assertEquals(callsAfterWarm, calls, "a cache hit must not run the adapters again")
        }

    @Test
    fun `the final streamed result is cached so the next fetch emits it at once`() =
        runTest {
            var calls = 0
            val feed =
                feed({ _, _ ->
                    calls++
                    listOf(item("Hoodie"))
                })
            val streamed = feed.fetch(mumbai, null).toList()
            assertTrue(streamed.isNotEmpty())
            val callsAfterFirst = calls
            val second = feed.fetch(mumbai, null).toList()
            assertEquals(1, second.size, "the completed stream must be served from the cache")
            assertEquals(streamed.last(), second.single())
            assertEquals(callsAfterFirst, calls)
        }

    @Test
    fun `a supported country runs the adapter`() =
        runTest {
            var called = false
            val feed =
                feed(
                    { _, _ ->
                        called = true
                        listOf(item("Hoodie"))
                    },
                    countryCode = "IN",
                )
            assertEquals(1, feed.fetchLast(mumbai, null).size)
            assertTrue(called)
        }

    @Test
    fun `an unsupported or unknown country hides the sponsored items and never calls the adapter`() =
        runTest {
            for (country in listOf("NL", "US", null)) {
                var called = false
                val feed =
                    feed(
                        { _, _ ->
                            called = true
                            listOf(item("Hoodie"))
                        },
                        countryCode = country,
                    )
                assertEquals(
                    emptyList(),
                    feed.fetchLast(Place("Amsterdam", Coordinates(52.3, 4.9), countryCode = country), null),
                )
                assertFalse(called, "adapter must not run for country=$country")
            }
        }

    @Test
    fun `feed asks adapters for the types the context derived from the forecast recommends`() =
        runTest {
            val seenTypes = mutableListOf<String>()
            val feed =
                feed(
                    { type, _ ->
                        seenTypes += type.name
                        emptyList()
                    },
                )
            val weather =
                WeatherSnapshot(
                    place = mumbai,
                    temperature = 12,
                    feelsLike = 10,
                    description = "Clear sky",
                    icon = "01d",
                    conditionId = 800,
                    humidity = 60,
                    windSpeed = 5,
                    forecast = listOf(ForecastDay("2026-11-25", min = 1, max = 6, icon = "10d", conditionId = 500)),
                )
            feed.fetchLast(mumbai, weather)
            // COLD (effective 1C) + rain: only wet-suitable types are shopped for — the rain gear.
            assertEquals(TestClothingTypes.types.filter { it.suitableWhenWet }.map { it.name }, seenTypes)
        }

    @Test
    fun `null weather asks for every type since no offer bounds apply`() =
        runTest {
            val seenTypes = mutableListOf<String>()
            val feed =
                feed(
                    { type, _ ->
                        seenTypes += type.name
                        emptyList()
                    },
                )
            feed.fetchLast(mumbai, null)
            // Null weather: no temperature, so the offer bounds do not apply — every type is asked for.
            assertEquals(TestClothingTypes.types.map { it.name }, seenTypes)
        }

    // --- advert cache: keyed by selected place + resolved country, ~1 h TTL, in-memory only ---

    @Test
    fun `cached adverts are reused within the TTL without calling the adapter again`() =
        runTest {
            var calls = 0
            var misses = 0
            var current = Instant.fromEpochSeconds(1_000)
            val feed =
                feed(
                    { _, _ ->
                        calls++
                        listOf(item("Hoodie"))
                    },
                    now = { current },
                )
            val first = feed.fetchLast(mumbai, null) { misses++ }
            val callsAfterFirst = calls // one adapter call per wanted type
            current = Instant.fromEpochSeconds(1_000 + 59 * 60) // 59 min later: still fresh
            val second = feed.fetchLast(mumbai, null) { misses++ }
            assertEquals(callsAfterFirst, calls, "adapter must not run again within the TTL")
            assertEquals(first, second)
            assertEquals(1, misses, "onCacheMiss must fire only on the miss")
        }

    @Test
    fun `the cache expires after the TTL and refetches`() =
        runTest {
            var calls = 0
            var misses = 0
            var current = Instant.fromEpochSeconds(1_000)
            val feed =
                feed(
                    { _, _ ->
                        calls++
                        listOf(item("Hoodie"))
                    },
                    now = { current },
                )
            feed.fetchLast(mumbai, null) { misses++ }
            val callsAfterFirst = calls
            assertTrue(callsAfterFirst > 0)
            current = Instant.fromEpochSeconds(1_000 + 61 * 60) // 61 min later: expired
            val second = feed.fetchLast(mumbai, null) { misses++ }
            assertEquals(2 * callsAfterFirst, calls, "adapter must run again after the TTL")
            assertEquals(listOf(item("Hoodie")), second)
            assertEquals(2, misses)
        }

    @Test
    fun `switching the selected place invalidates the cache`() =
        runTest {
            var calls = 0
            val feed =
                feed(
                    { _, _ ->
                        calls++
                        listOf(item("Hoodie"))
                    },
                )
            feed.fetchLast(mumbai, null)
            val callsAfterFirst = calls
            val delhi = Place("Delhi", Coordinates(28.6, 77.2), countryCode = "IN")
            feed.fetchLast(delhi, null)
            assertTrue(calls > callsAfterFirst, "a new selected place must refetch even within the TTL")
        }

    @Test
    fun `switching the resolved country invalidates the cache`() =
        runTest {
            var calls = 0
            var country: String? = "IN"
            val feed =
                AffiliateFeed(
                    adapters =
                        listOf(
                            StoreAdapter(
                                AffiliateStore.FLIPKART,
                                { _, _ ->
                                    calls++
                                    listOf(item("Hoodie"))
                                },
                            ),
                        ),
                    maxItems = MAX_AFFILIATE_ITEMS,
                    resolveCountryCode = { country },
                    typesProvider = { TestClothingTypes.types },
                    now = { Instant.fromEpochSeconds(1_000) },
                )
            feed.fetchLast(mumbai, null)
            val callsAfterFirst = calls
            country = "NL"
            assertEquals(emptyList(), feed.fetchLast(mumbai, null))
            assertEquals(callsAfterFirst, calls, "an unsupported country must not run the adapter")
            country = "IN"
            feed.fetchLast(mumbai, null)
            assertEquals(2 * callsAfterFirst, calls, "returning to a supported country must refetch (key changed)")
        }

    @Test
    fun `a failed fetch is not cached and the next refresh retries`() =
        runTest {
            var calls = 0
            var fail = true
            val feed =
                feed(
                    { _, _ ->
                        calls++
                        if (fail) error("blocked") else listOf(item("Hoodie"))
                    },
                )
            assertEquals(emptyList(), feed.fetchLast(mumbai, null))
            val callsAfterFailed = calls
            fail = false
            assertEquals(1, feed.fetchLast(mumbai, null).size)
            assertTrue(calls > callsAfterFailed, "the failure must not be cached")
        }

    @Test
    fun `an empty adapter result is not cached and the next fetch retries`() =
        runTest {
            var calls = 0
            val feed =
                feed(
                    { _, _ ->
                        calls++
                        emptyList() // e.g. a transient bot-blocked scrape
                    },
                )
            assertEquals(emptyList(), feed.fetchLast(mumbai, null))
            val callsAfterFirst = calls
            assertEquals(emptyList(), feed.fetchLast(mumbai, null))
            assertEquals(2 * callsAfterFirst, calls, "an empty result may be transient and must not be cached for the TTL")
        }

    @Test
    fun `concurrent fetches share a single adapter call via the cache`() =
        runTest {
            var calls = 0
            val feed =
                feed(
                    { _, _ ->
                        calls++
                        listOf(item("Hoodie"))
                    },
                )
            feed.fetchLast(mumbai, null) // warm the cache
            val callsAfterWarm = calls
            // The app-shell pre-warm and the wardrobe refresh can race; the mutex must
            // serialize them so the second caller serves from the cache instead of
            // double-hitting the store and racing the cache write.
            val first = async { feed.fetchLast(mumbai, null) }
            val second = async { feed.fetchLast(mumbai, null) }
            assertEquals(listOf(item("Hoodie")), first.await())
            assertEquals(listOf(item("Hoodie")), second.await())
            assertEquals(callsAfterWarm, calls, "concurrent fetches within the TTL must hit the cache")
        }

    // --- country resolution: real device location first, selected place as fallback ---

    @Test
    fun `device location wins over the selected place`() =
        runTest {
            val device = Coordinates(52.3, 4.9)
            val code =
                defaultCountryCode(
                    place = mumbai,
                    deviceCoordinates = { device },
                    reverseGeocode = { if (it == device) "NL" else "IN" },
                )
            assertEquals("NL", code)
        }

    @Test
    fun `without device geolocation the selected place's own country is used`() =
        runTest {
            var reverseGeocoded = false
            val code =
                defaultCountryCode(
                    place = mumbai,
                    deviceCoordinates = { null },
                    reverseGeocode = {
                        reverseGeocoded = true
                        "XX"
                    },
                )
            assertEquals("IN", code)
            assertFalse(reverseGeocoded, "the place already carries a country code; no reverse geocode needed")
        }

    @Test
    fun `a legacy selected place without country code is reverse-geocoded`() =
        runTest {
            val legacy = Place("Legacy", Coordinates(19.0, 72.8))
            val code =
                defaultCountryCode(
                    place = legacy,
                    deviceCoordinates = { null },
                    reverseGeocode = { coords -> if (coords == legacy.coordinates) "IN" else null },
                )
            assertEquals("IN", code)
        }

    @Test
    fun `when the device reverse geocode fails the selected place is the fallback`() =
        runTest {
            val code =
                defaultCountryCode(
                    place = mumbai,
                    deviceCoordinates = { Coordinates(52.3, 4.9) },
                    reverseGeocode = { coords -> if (coords.latitude == 52.3) null else "IN" },
                )
            assertEquals("IN", code)
        }

    @Test
    fun `unknown everywhere resolves to null`() =
        runTest {
            assertNull(defaultCountryCode(null, deviceCoordinates = { null }, reverseGeocode = { null }))
        }

    // --- grid sprinkling ---

    private fun piece(id: Int) =
        ClothingPiece(
            id = id.toLong(),
            name = "item$id",
            typeId = 1,
            notes = null,
            imagePath = "",
            thumbnailPath = "",
        )

    private fun sponsored(count: Int) = (1..count).map { item("Sponsored $it", "https://www.flipkart.com/s$it") }

    private fun sponsoredPositions(merged: List<WardrobeGridEntry>) =
        merged.withIndex().filter { it.value is WardrobeGridEntry.SponsoredItem }.map { it.index + 1 }

    @Test
    fun `sponsored count is wardrobe divided by four clamped to 1-5 plus one for an odd total`() {
        // 30 items -> base 5, total 35 odd -> 6 sponsored (hard cap), total 36 even.
        val big = mergeSponsoredIntoGrid((1..30).map { piece(it) }, sponsored(6), Random(42))
        assertEquals(MAX_AFFILIATE_ITEMS, big.count { it is WardrobeGridEntry.SponsoredItem })
        assertEquals(30 + MAX_AFFILIATE_ITEMS, big.size)
        // 8 items -> base 2, total 10 even -> 2 sponsored.
        val eight = mergeSponsoredIntoGrid((1..8).map { piece(it) }, sponsored(6), Random(42))
        assertEquals(2, eight.count { it is WardrobeGridEntry.SponsoredItem })
        // 2 items -> base 1, total 3 odd -> 2 sponsored.
        val two = mergeSponsoredIntoGrid((1..2).map { piece(it) }, sponsored(4), Random(42))
        assertEquals(2, two.count { it is WardrobeGridEntry.SponsoredItem })
        // 1 item -> base 1, total 2 even -> 1 sponsored.
        val one = mergeSponsoredIntoGrid(listOf(piece(1)), sponsored(4), Random(42))
        assertEquals(1, one.count { it is WardrobeGridEntry.SponsoredItem })
    }

    @Test
    fun `sponsored cards are randomly sprinkled at distinct positions and user items keep their order`() {
        val userItems = (1..10).map { piece(it) }
        val merged = mergeSponsoredIntoGrid(userItems, sponsored(6), Random(7))
        val positions = sponsoredPositions(merged)
        // 10 items -> base 2, total 12 even -> 2 sponsored.
        assertEquals(2, positions.size)
        assertEquals(positions.distinct().size, positions.size, "positions must be distinct")
        assertTrue(positions.all { it in 1..merged.size })
        assertEquals(
            (1..10).map { it.toLong() },
            merged.filterIsInstance<WardrobeGridEntry.UserItem>().map { it.piece.id },
        )
    }

    @Test
    fun `fewer sponsored products than the target simply shows fewer`() {
        val merged = mergeSponsoredIntoGrid((1..30).map { piece(it) }, sponsored(2), Random(42))
        assertEquals(2, merged.count { it is WardrobeGridEntry.SponsoredItem })
    }

    @Test
    fun `grid skips sponsored cards when the filter leaves none`() {
        val userItems = (1..10).map { piece(it) }
        val merged = mergeSponsoredIntoGrid(userItems, emptyList(), Random(42))
        assertEquals(10, merged.size)
        assertTrue(merged.all { it is WardrobeGridEntry.UserItem })
    }

    @Test
    fun `an empty wardrobe still shows sponsored cards`() {
        val merged = mergeSponsoredIntoGrid(emptyList(), sponsored(4), Random(42))
        // 0 items -> base 1, total 1 odd -> 2 sponsored.
        assertEquals(2, merged.count { it is WardrobeGridEntry.SponsoredItem })
    }
}
