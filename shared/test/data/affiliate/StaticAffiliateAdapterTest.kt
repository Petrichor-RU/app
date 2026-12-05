package nl.petrichor.app.data.affiliate

import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.affiliate.adapters.STATIC_ENTRIES
import nl.petrichor.app.data.affiliate.adapters.StaticAffiliateAdapter
import nl.petrichor.app.data.affiliate.adapters.StaticAffiliateEntry
import nl.petrichor.app.data.affiliate.adapters.staticAdapters
import nl.petrichor.app.data.wardrobe.TestClothingTypes
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.Place
import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StaticAffiliateAdapterTest {
    private fun entry(
        url: String = "https://example.com/p/1",
        typeName: String = "Jeans",
        alwaysShow: Boolean = false,
    ) = StaticAffiliateEntry(
        store = AffiliateStore.HM,
        name = "Picked item",
        url = url,
        imageUrl = null,
        price = null,
        description = null,
        typeName = typeName,
        alwaysShow = alwaysShow,
    )

    private fun scrapedItem(
        name: String,
        url: String,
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
        adapters: List<StoreAdapter>,
        countryCode: String?,
        maxItems: Int = MAX_AFFILIATE_ITEMS,
    ) = AffiliateFeed(
        adapters = adapters,
        maxItems = maxItems,
        resolveCountryCode = { countryCode },
        typesProvider = { TestClothingTypes.types },
        random = Random(42), // deterministic shuffle
    )

    private val amsterdam = Place("Amsterdam", Coordinates(52.3, 4.9), countryCode = "NL")

    /** Collects the feed's streamed emissions and returns the final, complete one. */
    private suspend fun AffiliateFeed.fetchAll(place: Place?) = fetch(place, null).last()

    /**
     * A single static pick used by the feed-mechanics tests below, so their pools stay small
     * regardless of how many entries ship in [STATIC_ENTRIES].
     */
    private fun singlePickAdapter() =
        StaticAffiliateAdapter(
            listOf(entry(url = "https://hm.example/jeans", alwaysShow = true)),
            types = { TestClothingTypes.types },
        )

    // --- the shipped hand-picked entry ---

    @Test
    fun `the shipped entry is an always-show H and M jeans item carrying the sovrn link as-is`() =
        runTest {
            val items =
                StaticAffiliateAdapter(
                    types = { TestClothingTypes.types },
                ).fetch(TestClothingTypes.type("Hoodies"), MAX_AFFILIATE_ITEMS)
            val item = items.single { it.url == "https://sovrn.co/6d09ikj" }
            assertEquals("https://sovrn.co/6d09ikj", item.url)
            assertEquals(item.url, item.id)
            assertEquals(AffiliateStore.HM, item.store)
            assertEquals("H&M", item.store.displayName)
            assertEquals(TestClothingTypes.type("Jeans"), item.type)
            assertEquals(TestClothingTypes.entry("Jeans").supertypeId, item.type.supertypeId)
            assertEquals("€22.50", item.price)
        }

    @Test
    fun `the shipped entry bundles its photo as base64 so the card needs no network`() =
        runTest {
            val item =
                StaticAffiliateAdapter(
                    types = { TestClothingTypes.types },
                ).fetch(TestClothingTypes.type("Jeans"), MAX_AFFILIATE_ITEMS).single()
            assertNull(item.imageUrl)
            val bytes = Base64.decode(assertNotNull(item.imageBase64).filterNot { it.isWhitespace() })
            // JPEG magic bytes (FF D8) — the bundled photo is a real image, not a stub.
            assertEquals(0xFF.toByte(), bytes[0])
            assertEquals(0xD8.toByte(), bytes[1])
            assertTrue(bytes.size > 40_000, "expected the card-sized JPEG, got ${bytes.size} bytes")
        }

    @Test
    fun `the shipped always-show entry is returned for any requested type`() =
        runTest {
            val adapter = StaticAffiliateAdapter(types = { TestClothingTypes.types })
            for (type in listOf(
                TestClothingTypes.type("T-Shirts"),
                TestClothingTypes.type("Jackets"),
                TestClothingTypes.type("Sneakers"),
            )) {
                val urls = adapter.fetch(type, MAX_AFFILIATE_ITEMS).map { it.url }
                assertTrue("https://sovrn.co/6d09ikj" in urls, "always-show pick missing for ${type.name}")
            }
        }

    // --- entry-level behaviour ---

    @Test
    fun `a gated entry is returned only when its own type is requested`() =
        runTest {
            val tee = StaticAffiliateAdapter(listOf(entry(typeName = "T-Shirts", alwaysShow = false)), types = { TestClothingTypes.types })
            assertEquals(1, tee.fetch(TestClothingTypes.type("T-Shirts"), MAX_AFFILIATE_ITEMS).size)
            assertEquals(0, tee.fetch(TestClothingTypes.type("Hoodies"), MAX_AFFILIATE_ITEMS).size)
            val cap =
                StaticAffiliateAdapter(listOf(entry(url = "https://example.com/cap", typeName = "Caps", alwaysShow = false)), types = {
                    TestClothingTypes.types
                })
            assertEquals(1, cap.fetch(TestClothingTypes.type("Caps"), MAX_AFFILIATE_ITEMS).size)
            assertEquals(0, cap.fetch(TestClothingTypes.type("Hoodies"), MAX_AFFILIATE_ITEMS).size)
        }

    @Test
    fun `entries with a non-https url are dropped`() =
        runTest {
            val adapter =
                StaticAffiliateAdapter(
                    listOf(
                        entry(url = "http://insecure.example/x", alwaysShow = true),
                        entry(url = "https://example.com/y", alwaysShow = true),
                    ),
                )
            val items = adapter.fetch(TestClothingTypes.type("Jeans"), MAX_AFFILIATE_ITEMS)
            assertEquals(listOf("https://example.com/y"), items.map { it.url })
        }

    @Test
    fun `maxItems caps the static items`() =
        runTest {
            val adapter =
                StaticAffiliateAdapter(
                    listOf(
                        entry(url = "https://example.com/1", alwaysShow = true),
                        entry(url = "https://example.com/2", alwaysShow = true),
                        entry(url = "https://example.com/3", alwaysShow = true),
                    ),
                )
            assertEquals(2, adapter.fetch(TestClothingTypes.type("Jeans"), 2).size)
        }

    // --- feed integration: precedence and worldwide gating ---

    @Test
    fun `the feed shuffles the collected pool and picks maxItems of it`() =
        runTest {
            val scraped =
                AffiliateAdapter { _, _ ->
                    listOf(
                        scrapedItem("Scraped 1", "https://www.flipkart.com/s1"),
                        scrapedItem("Scraped 2", "https://www.flipkart.com/s2"),
                    )
                }
            val feed =
                feed(
                    adapters =
                        listOf(
                            StoreAdapter(AffiliateStore.HM, singlePickAdapter()),
                            StoreAdapter(AffiliateStore.FLIPKART, scraped),
                        ),
                    countryCode = "IN",
                    maxItems = 2,
                )
            // Pool = the static pick + the two scraped items; the shuffled pick is any 2 of them.
            val urls = feed.fetchAll(amsterdam).map { it.url }
            assertEquals(2, urls.size)
            assertTrue(urls.all { it in listOf("https://hm.example/jeans", "https://www.flipkart.com/s1", "https://www.flipkart.com/s2") })
        }

    @Test
    fun `with a single slot exactly one pooled item is shown`() =
        runTest {
            val feed =
                feed(
                    adapters =
                        listOf(
                            StoreAdapter(AffiliateStore.HM, singlePickAdapter()),
                            StoreAdapter(
                                AffiliateStore.FLIPKART,
                                { _, _ -> listOf(scrapedItem("Scraped", "https://www.flipkart.com/s1")) },
                            ),
                        ),
                    countryCode = "IN",
                    maxItems = 1,
                )
            val urls = feed.fetchAll(amsterdam).map { it.url }
            assertEquals(1, urls.size)
            assertTrue(urls.single() in listOf("https://hm.example/jeans", "https://www.flipkart.com/s1"))
        }

    @Test
    fun `a failing lower-precedence adapter never hides the static items`() =
        runTest {
            val feed =
                feed(
                    adapters =
                        listOf(
                            StoreAdapter(AffiliateStore.HM, singlePickAdapter()),
                            StoreAdapter(AffiliateStore.FLIPKART, { _, _ -> error("blocked") }),
                        ),
                    countryCode = "IN",
                )
            assertEquals(listOf("https://hm.example/jeans"), feed.fetchAll(amsterdam).map { it.url })
        }

    @Test
    fun `a worldwide store serves any resolved country and the other adapters stay gated`() =
        runTest {
            for (country in listOf("NL", "US", "DE", "IN")) {
                var scrapedCalled = false
                val feed =
                    feed(
                        adapters =
                            listOf(
                                StoreAdapter(AffiliateStore.HM, singlePickAdapter()),
                                StoreAdapter(AffiliateStore.FLIPKART, { _, _ ->
                                    scrapedCalled = true
                                    listOf(scrapedItem("Scraped", "https://www.flipkart.com/s1"))
                                }),
                            ),
                        countryCode = country,
                    )
                val items = feed.fetchAll(amsterdam)
                // Flipkart only runs for IN; the shown items are a random pick from the pool.
                val expected =
                    if (country == "IN") {
                        setOf("https://hm.example/jeans", "https://www.flipkart.com/s1")
                    } else {
                        setOf("https://hm.example/jeans")
                    }
                assertEquals(expected, items.map { it.url }.toSet(), "country=$country")
                assertEquals(country == "IN", scrapedCalled, "Flipkart must only run for IN, country=$country")
            }
        }

    @Test
    fun `a worldwide store serves even an unresolved country`() =
        runTest {
            var scrapedCalled = false
            val feed =
                feed(
                    adapters =
                        listOf(
                            StoreAdapter(AffiliateStore.HM, singlePickAdapter()),
                            StoreAdapter(AffiliateStore.FLIPKART, { _, _ ->
                                scrapedCalled = true
                                listOf(scrapedItem("Scraped", "https://www.flipkart.com/s1"))
                            }),
                        ),
                    countryCode = null,
                )
            assertEquals(listOf("https://hm.example/jeans"), feed.fetchAll(amsterdam).map { it.url })
            assertFalse(scrapedCalled)
        }

    @Test
    fun `urls duplicated across adapters keep the higher-precedence item`() =
        runTest {
            val feed =
                feed(
                    adapters =
                        listOf(
                            StoreAdapter(AffiliateStore.HM, singlePickAdapter()),
                            StoreAdapter(AffiliateStore.FLIPKART, { _, _ -> listOf(scrapedItem("Duplicate", "https://hm.example/jeans")) }),
                        ),
                    countryCode = "IN",
                )
            val items = feed.fetchAll(amsterdam)
            assertEquals(1, items.size)
            assertEquals(AffiliateStore.HM, items.single().store)
        }

    @Test
    fun `every shipped static entry is https and is returned when its own type is requested`() =
        runTest {
            assertTrue(STATIC_ENTRIES.isNotEmpty())
            assertTrue(STATIC_ENTRIES.all { it.url.startsWith("https://") })
            val adapter = StaticAffiliateAdapter(STATIC_ENTRIES, types = { TestClothingTypes.types })
            for (shipped in STATIC_ENTRIES.filterNot { it.alwaysShow }) {
                // Also asserts the entry's typeName resolves to a real clothing-type row.
                val type = TestClothingTypes.types.single { it.name == shipped.typeName }
                val urls = adapter.fetch(type, STATIC_ENTRIES.size).map { it.url }
                assertTrue(shipped.url in urls, "entry ${shipped.url} missing for type ${shipped.typeName}")
            }
        }

    @Test
    fun `the shipped EarnKaro entries follow their store's country gating`() =
        runTest {
            val adapters = staticAdapters(STATIC_ENTRIES, types = { TestClothingTypes.types })
            val nl = feed(adapters, "NL", maxItems = 50).fetchAll(amsterdam)
            assertTrue(nl.any { it.store == AffiliateStore.UNIQLO }, "UNIQLO is worldwide")
            assertTrue(nl.none { it.store == AffiliateStore.MYNTRA }, "Myntra must be gated out for NL")
            val india = feed(adapters, "IN", maxItems = 50).fetchAll(amsterdam)
            assertTrue(india.any { it.store == AffiliateStore.MYNTRA }, "Myntra serves IN")
            assertTrue(india.any { it.store == AffiliateStore.UNIQLO }, "UNIQLO also serves IN")
            val unresolved = feed(adapters, null, maxItems = 50).fetchAll(amsterdam)
            assertTrue(unresolved.none { it.store == AffiliateStore.MYNTRA }, "unresolved country: only worldwide stores")
            assertTrue(unresolved.any { it.store == AffiliateStore.UNIQLO })
        }

    // --- multiple stores in the static list: each store's entries follow that store's countries ---

    @Test
    fun `static entries from different stores are each gated by their own store's countries`() =
        runTest {
            val entries =
                listOf(
                    entry(url = "https://hm.example/jeans", alwaysShow = true), // HM: worldwide
                    StaticAffiliateEntry(
                        store = AffiliateStore.FLIPKART,
                        name = "Flipkart pick",
                        url = "https://www.flipkart.com/pick",
                        imageUrl = null,
                        price = null,
                        description = null,
                        typeName = "Hoodies",
                        alwaysShow = true,
                    ),
                )
            val expectedByCountry =
                mapOf(
                    "NL" to setOf("https://hm.example/jeans"),
                    "IN" to setOf("https://hm.example/jeans", "https://www.flipkart.com/pick"),
                    null to setOf("https://hm.example/jeans"), // unresolved: only worldwide stores
                )
            for ((country, expected) in expectedByCountry) {
                val feed = feed(staticAdapters(entries, types = { TestClothingTypes.types }), country)
                assertEquals(expected, feed.fetchAll(amsterdam).map { it.url }.toSet(), "country=$country")
            }
        }
}
