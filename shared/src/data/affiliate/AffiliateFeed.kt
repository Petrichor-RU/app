package nl.petrichor.app.data.affiliate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import nl.petrichor.app.data.affiliate.adapters.FlipkartAdapter
import nl.petrichor.app.data.affiliate.adapters.staticAdapters
import nl.petrichor.app.data.location.locationRepository
import nl.petrichor.app.data.location.sharedLocationSearchRepository
import nl.petrichor.app.data.wardrobe.ClothingType
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.data.weather.WeatherSnapshot
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * How many sponsored cards are shown at once: the feed collects the per-type amounts the
 * shopping context asks for, shuffles each adapter group within itself (static-adapter items
 * stay in front), and takes the first [MAX_AFFILIATE_ITEMS]. The grid rule is `coerce(wardrobeCount / 4, 1, 5)`,
 * plus one more when that total would be odd — so 6 is the hard maximum, keeping the
 * two-column grid even (see ui/wardrobe/SponsoredGrid.kt).
 */
const val MAX_AFFILIATE_ITEMS = 6

/**
 * Timeout for one store's fetch: a slow store never delays the other stores' emissions — the
 * wardrobe already shows whatever arrived, and this store simply contributes nothing late.
 */
private val FETCH_TIMEOUT = 20.seconds

/**
 * Timeout for country resolution (device geolocation self-caps at 15s, then a reverse-geocode
 * HTTP call). Kept separate from [FETCH_TIMEOUT] so a slow fix cannot starve the store fetch.
 */
private val RESOLVE_TIMEOUT = 30.seconds

/** How long a fetched advert list stays valid; after that the next refresh fetches anew. */
private val CACHE_TTL = 1.hours

/**
 * Feed engine: resolves the user's country (real device location first, the selected weather
 * place as fallback), keeps the [adapters] whose store serves that country (none → no sponsored
 * items at all), derives the shopping context from the *selected location's* forecast and runs
 * those adapters concurrently — one coroutine per store binding. [fetch] streams the results as
 * a [Flow]: every time a store finishes, its items are merged into the items already arrived and
 * re-emitted, so the static stores (no network) show first and each network store's items are
 * appended dynamically when they load. Items are merged in list order — earlier adapters take
 * precedence for duplicate urls (hand-picked static recommendations before scraped store
 * results) — deduped by url, each store's group randomly permuted once when it arrives (later
 * arrivals never reshuffle what is already on screen), static-adapter items kept at the front of
 * every emission, capped at [maxItems]. Any failure (blocked request, no network, no results,
 * CORS on WASM) degrades silently: the failing store just contributes nothing.
 *
 * The clothing-type rows come from [typesProvider] — the caller wires in the wardrobe
 * repository's type flow, so the shopping context and the adapters' search terms always use
 * the same database rows the rest of the app sees.
 *
 * Results are cached in memory (never persisted) under a key of selected place + resolved
 * country and reused for about an hour, so the same adverts are shown until the user switches
 * location or the cache expires. A cache hit is emitted as a single emission; on a cache miss
 * [fetch] calls `onCacheMiss` first, so callers can clear the stale adverts while the fresh
 * stores stream in, and caches the final merged emission once every store has settled.
 *
 * Fetches are serialized through a mutex: the app shell pre-warms the same feed at startup, and
 * a concurrent second fetch for the same key would both double-hit the stores (risking a
 * bot-blocked empty response) and race the cache write — the loser could cache an empty list for
 * an hour. With the mutex, the second caller waits and then serves from the cache. Empty adapter
 * results are likewise never cached (they may be transient blocks); only the deterministic
 * "country not served" empty and non-empty results are.
 */
class AffiliateFeed(
    private val adapters: List<StoreAdapter>? = null,
    private val maxItems: Int = MAX_AFFILIATE_ITEMS,
    private val resolveCountryCode: suspend (Place?) -> String? = { place -> defaultCountryCode(place) },
    private val typesProvider: suspend () -> List<ClothingType>,
    private val now: () -> Instant = { Clock.System.now() },
    private val cacheTtl: Duration = CACHE_TTL,
    private val random: Random = Random.Default,
) {
    private data class CacheEntry(
        val key: String,
        val fetchedAt: Instant,
        val items: List<AffiliateItem>,
    )

    private var cache: CacheEntry? = null
    private val fetchMutex = Mutex()

    /**
     * Fetch for [place] (the selected weather location) and [weather] (its snapshot) as a
     * stream of progressively growing item lists. A cache hit (key matches and the entry is
     * younger than [cacheTtl]) emits the cached adverts once; otherwise [onCacheMiss] fires
     * first, then one emission per store as it finishes — the static stores (no network) emit
     * first, network stores append their items dynamically as they load. The final emission is
     * the complete merged list. Never throws except cancellation; failures degrade to an empty
     * emission (and are not cached, so the next refresh retries) so the wardrobe always renders.
     */
    fun fetch(
        place: Place?,
        weather: WeatherSnapshot?,
        onCacheMiss: () -> Unit = {},
    ): Flow<List<AffiliateItem>> =
        flow {
            fetchMutex.withLock {
                try {
                    val countryCode = withTimeout(RESOLVE_TIMEOUT) { resolveCountryCode(place) }
                    val key = cacheKey(place, countryCode)
                    val cached = cache
                    if (cached != null && cached.key == key && now() - cached.fetchedAt < cacheTtl) {
                        emit(cached.items)
                    } else {
                        onCacheMiss()
                        val types = typesProvider()
                        val eligible = (adapters ?: defaultAdapters(typesProvider)).filter { it.store.serves(countryCode) }
                        if (eligible.isEmpty()) {
                            // Deterministic "no store serves this country": cache it and emit empty.
                            cache = CacheEntry(key, now(), emptyList())
                            emit(emptyList())
                        } else {
                            val final = streamStores(eligible, deriveShoppingContext(weather, types))
                            // An empty result may be a transient block — never cache it.
                            if (final.isNotEmpty()) {
                                cache = CacheEntry(key, now(), final)
                            }
                        }
                    }
                } catch (_: TimeoutCancellationException) {
                    emit(emptyList())
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    emit(emptyList())
                }
            }
        }

    /**
     * Runs every [eligible] store binding in its own coroutine (each with its own
     * [FETCH_TIMEOUT], so a slow store never delays the others) and, every time one finishes,
     * emits the merged items of all stores arrived so far. Returns the final merged list once
     * every store has settled. A failing or timing-out store contributes nothing and never
     * blocks the others.
     */
    private suspend fun FlowCollector<List<AffiliateItem>>.streamStores(
        eligible: List<StoreAdapter>,
        context: ShoppingContext,
    ): List<AffiliateItem> =
        coroutineScope {
            val results = Channel<Pair<StoreAdapter, List<AffiliateItem>>>(Channel.UNLIMITED)
            val jobs =
                eligible.map { source ->
                    launch {
                        results.send(source to fetchStore(source, context))
                    }
                }
            val arrived = mutableMapOf<StoreAdapter, List<AffiliateItem>>()
            repeat(eligible.size) {
                val [source, items] = results.receive()
                // Each store's group is permuted once, when it arrives; later arrivals never
                // reshuffle the items already emitted.
                arrived[source] = items.shuffled(random)
                emit(mergeArrived(eligible, arrived))
            }
            jobs.joinAll()
            mergeArrived(eligible, arrived)
        }

    /** Fetches one store's items for every type the [context] shops for, the types concurrently. */
    private suspend fun fetchStore(
        source: StoreAdapter,
        context: ShoppingContext,
    ): List<AffiliateItem> =
        try {
            withTimeout(FETCH_TIMEOUT) {
                coroutineScope {
                    context
                        .typeAmounts()
                        .map { [type, amount] -> async { fetchType(source, type, amount) } }
                        .awaitAll()
                        .flatten()
                }
            }
        } catch (_: TimeoutCancellationException) {
            emptyList()
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            emptyList()
        }

    /** One store's lookup for one type; a failure degrades to no items for that type only. */
    private suspend fun fetchType(
        source: StoreAdapter,
        type: ClothingType,
        amount: Int,
    ): List<AffiliateItem> =
        try {
            source.adapter.fetch(type, amount)
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            emptyList()
        }

    /**
     * Merges the groups [arrived] so far: static-adapter groups ([StoreAdapter.isStatic], the
     * hand-picked picks) in front, then the scraped groups, each in [eligible] list order so
     * earlier bindings win duplicate urls (the first occurrence of a url wins), capped at
     * [maxItems] — so static items stay in front and survive the cap while they fit.
     */
    private fun mergeArrived(
        eligible: List<StoreAdapter>,
        arrived: Map<StoreAdapter, List<AffiliateItem>>,
    ): List<AffiliateItem> {
        val inPrecedenceOrder = eligible.filter { it.isStatic } + eligible.filterNot { it.isStatic }
        return inPrecedenceOrder
            .flatMap { source -> arrived[source]?.map { source to it } ?: emptyList() }
            .distinctBy { it.second.url }
            .map { it.second }
            .take(maxItems)
    }

    private fun cacheKey(
        place: Place?,
        countryCode: String?,
    ): String =
        "${place?.name ?: "current-location"}|${place?.coordinates?.latitude},${place?.coordinates?.longitude}|" +
            "${place?.countryCode ?: "-"}|${countryCode ?: "-"}"
}

/**
 * The user's country for store selection: the real device location when geolocation is
 * available and reverse-geocodable, otherwise the selected [place]'s own country code (or a
 * reverse geocode of its coordinates for legacy saved locations). Null when neither resolves.
 */
internal suspend fun defaultCountryCode(
    place: Place?,
    // No Amsterdam assumption: without a device fix the country comes from the selected place
    // only (or stays null → only worldwide stores), never from a hard-coded fallback location.
    deviceCoordinates: suspend () -> Coordinates? = { locationRepository.currentCoordinatesOrSelected() },
    reverseGeocode: suspend (Coordinates) -> String? = { coords -> sharedLocationSearchRepository.countryCodeFor(coords).getOrNull() },
): String? {
    // Each step is isolated so a device/geocode failure still falls back to the selected place.
    val device =
        runCatching { deviceCoordinates() }
            .onFailure {
                if (it is CancellationException) {
                    currentCoroutineContext().ensureActive()
                }
            }.getOrNull()
    val fromDevice =
        if (device != null) {
            runCatching { reverseGeocode(device) }
                .onFailure {
                    if (it is CancellationException) {
                        currentCoroutineContext().ensureActive()
                    }
                }.getOrNull()
        } else {
            null
        }
    return fromDevice
        ?: place?.let { (val coordinates, val countryCode) ->
            countryCode ?: runCatching { reverseGeocode(coordinates) }
                .onFailure {
                    if (it is CancellationException) {
                        currentCoroutineContext().ensureActive()
                    }
                }.getOrNull()
        }
}

/**
 * The default adapter chain, in precedence order: the hand-picked static recommendations first
 * (one binding per store they use, so each group is country-gated by its own store), then the
 * scraped store adapters, which fill whatever slots remain. Built lazily on first fetch because
 * the static adapter needs the [typesProvider] to resolve its entries' type rows.
 */
private fun defaultAdapters(typesProvider: suspend () -> List<ClothingType>): List<StoreAdapter> =
    staticAdapters(types = typesProvider) + StoreAdapter(AffiliateStore.FLIPKART, FlipkartAdapter())
