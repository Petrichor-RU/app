package nl.petrichor.app.ui.weather

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.catbit.material_symbols.MaterialSymbolsRenderingScope
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import nl.petrichor.app.data.location.LocationSearchRepository
import nl.petrichor.app.data.location.SavedLocationsRepository
import okio.Path.Companion.toPath
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class LocationPickerTest {
    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** A controller on in-memory stores: the search never fires with a blank query. */
    private fun controller(): LocationPickerController {
        val file = File.createTempFile("location-picker-test", ".preferences_pb")
        file.deleteOnExit()
        val dataStore = PreferenceDataStoreFactory.createWithPath { file.absolutePath.toPath() }
        return LocationPickerController(
            searchRepository = LocationSearchRepository(client = HttpClient(MockEngine { respond("[]") }), apiKey = "test"),
            savedRepository = SavedLocationsRepository(dataStore = dataStore),
        )
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun `the current location entry is shown and selectable when a device fix is available`() =
        runDesktopComposeUiTest {
            var currentSelected = 0
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        LocationPicker(
                            onLocationSelect = {},
                            onCurrentLocationSelect = { currentSelected++ },
                            controller = controller(),
                            currentLocationAvailable = true,
                        )
                    }
                }
            }

            onNodeWithText("Use current location").assertIsDisplayed()
            onNodeWithText("Use current location").performClick()

            assertEquals(1, currentSelected)
        }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun `the current location entry is hidden when no device fix is available`() =
        runDesktopComposeUiTest {
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        LocationPicker(
                            onLocationSelect = {},
                            onCurrentLocationSelect = {},
                            controller = controller(),
                            currentLocationAvailable = false,
                        )
                    }
                }
            }

            onNodeWithText("Use current location").assertDoesNotExist()
        }
}
