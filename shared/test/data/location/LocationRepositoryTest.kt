package nl.petrichor.app.data.location

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

class LocationRepositoryTest {
    private val fix = Coordinates(51.8739, 5.8368)
    private val selected = Place("Nijmegen", Coordinates(51.8426, 5.8618), "NL")

    private fun repository(
        fetchFix: suspend () -> Coordinates?,
        selectedPlace: Flow<Place?> = flowOf(null),
        hasPermission: () -> Boolean = { true },
        nowEpochMs: () -> Long = { 0L },
    ) = LocationRepository(
        fetchFix = fetchFix,
        selectedPlace = selectedPlace,
        hasPermission = hasPermission,
        nowEpochMs = nowEpochMs,
    )

    @Test
    fun `a gathered fix is cached and reused within fifteen minutes`() =
        runTest {
            var fetches = 0
            var now = 0L
            val repository =
                repository(
                    fetchFix = {
                        fetches++
                        fix
                    },
                    nowEpochMs = { now },
                )

            assertEquals(fix, repository.currentCoordinates())
            now = 14.minutes.inWholeMilliseconds
            assertEquals(fix, repository.currentCoordinates())

            assertEquals(1, fetches)
        }

    @Test
    fun `a fix older than fifteen minutes is gathered again`() =
        runTest {
            var fetches = 0
            var now = 0L
            val repository =
                repository(
                    fetchFix = {
                        fetches++
                        fix
                    },
                    nowEpochMs = { now },
                )

            repository.currentCoordinates()
            now = 16.minutes.inWholeMilliseconds
            repository.currentCoordinates()

            assertEquals(2, fetches)
        }

    @Test
    fun `a fix exactly fifteen minutes old counts as stale`() =
        runTest {
            var fetches = 0
            var now = 0L
            val repository =
                repository(
                    fetchFix = {
                        fetches++
                        fix
                    },
                    nowEpochMs = { now },
                )

            repository.currentCoordinates()
            now = 15.minutes.inWholeMilliseconds
            repository.currentCoordinates()

            assertEquals(2, fetches)
        }

    @Test
    fun `a failed gather is not cached and the next call retries`() =
        runTest {
            var fetches = 0
            val repository =
                repository(fetchFix = {
                    fetches++
                    if (fetches == 1) null else fix
                })

            assertNull(repository.currentCoordinates())
            assertEquals(fix, repository.currentCoordinates())
            assertEquals(2, fetches)
        }

    @Test
    fun `gathering waits for the permission result before fetching`() =
        runTest {
            var granted = false
            var fetches = 0
            val repository =
                repository(
                    fetchFix = {
                        fetches++
                        fix
                    },
                    hasPermission = { granted },
                )

            var result: Coordinates? = null
            val job = launch { result = repository.currentCoordinates() }
            yield()
            assertEquals(0, fetches, "no fetch may happen while the permission is missing")

            granted = true
            repository.onLocationPermissionResult()
            job.join()

            assertEquals(fix, result)
            assertEquals(1, fetches)
        }

    @Test
    fun `a denied permission yields null without fetching and without firing hooks`() =
        runTest {
            var fetches = 0
            val fired = mutableListOf<Coordinates>()
            val repository =
                repository(
                    fetchFix = {
                        fetches++
                        fix
                    },
                    hasPermission = { false },
                )
            repository.hook { fired.add(it) }

            repository.onLocationPermissionResult()

            assertNull(repository.currentCoordinates())
            assertEquals(0, fetches)
            assertEquals(emptyList<Coordinates>(), fired)
        }

    @Test
    fun `all hooked callbacks fire when a fresh fix is gathered`() =
        runTest {
            val first = mutableListOf<Coordinates>()
            val second = mutableListOf<Coordinates>()
            val repository = repository(fetchFix = { fix })
            repository.hook { first.add(it) }
            repository.hook { second.add(it) }

            assertEquals(fix, repository.currentCoordinates())

            assertEquals(listOf(fix), first)
            assertEquals(listOf(fix), second)
        }

    @Test
    fun `a hook registered after a fresh gather fires immediately with the cached fix`() =
        runTest {
            val repository = repository(fetchFix = { fix })
            assertEquals(fix, repository.currentCoordinates())

            val fired = mutableListOf<Coordinates>()
            repository.hook { fired.add(it) }

            assertEquals(listOf(fix), fired)
        }

    @Test
    fun `a device fix takes precedence over the selected location`() =
        runTest {
            val repository =
                repository(
                    fetchFix = { fix },
                    selectedPlace = flowOf(selected),
                )

            assertEquals(fix, repository.currentCoordinatesOrSelected())
        }

    @Test
    fun `without a device fix the selected location coordinates are the fallback`() =
        runTest {
            val repository =
                repository(
                    fetchFix = { null },
                    selectedPlace = flowOf(selected),
                )

            assertEquals(selected.coordinates, repository.currentCoordinatesOrSelected())
        }

    @Test
    fun `a null emission before the selected place is skipped`() =
        runTest {
            val repository =
                repository(
                    fetchFix = { null },
                    selectedPlace = flowOf(null, selected),
                )

            assertEquals(selected.coordinates, repository.currentCoordinatesOrSelected())
        }

    @Test
    fun `without a device fix and without a selection there are no coordinates`() =
        runTest {
            val repository =
                repository(
                    fetchFix = { null },
                    selectedPlace = flowOf(null),
                )

            assertNull(repository.currentCoordinatesOrSelected())
        }

    @Test
    fun `the fallback coordinates are used when neither a device fix nor a selection exists`() =
        runTest {
            val repository =
                repository(
                    fetchFix = { null },
                    selectedPlace = flowOf(null),
                )

            assertEquals(LocationRepository.FALLBACK_COORDINATES, repository.currentCoordinatesWithFallback())
        }

    @Test
    fun `the selected location beats the fallback coordinates when there is no device fix`() =
        runTest {
            val repository =
                repository(
                    fetchFix = { null },
                    selectedPlace = flowOf(selected),
                )

            assertEquals(selected.coordinates, repository.currentCoordinatesWithFallback())
        }

    @Test
    fun `an unhooked callback no longer fires on the next gather`() =
        runTest {
            var now = 0L
            val repository =
                repository(
                    fetchFix = { fix },
                    nowEpochMs = { now },
                )
            val fired = mutableListOf<Coordinates>()
            val callback: (Coordinates) -> Unit = { fired.add(it) }
            repository.hook(callback)
            repository.currentCoordinates()

            repository.unhook(callback)
            now = 16.minutes.inWholeMilliseconds
            repository.currentCoordinates()

            assertEquals(listOf(fix), fired)
        }
}
