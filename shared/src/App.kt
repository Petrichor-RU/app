package nl.petrichor.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.catbit.material_symbols.MaterialSymbolsRenderingScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import nl.petrichor.app.data.affiliate.AffiliateFeed
import nl.petrichor.app.data.background.BackgroundCondition
import nl.petrichor.app.data.background.BackgroundConditionResolver
import nl.petrichor.app.data.outfit.OutfitLogRepository
import nl.petrichor.app.data.outfit.buildEntryWeatherSnapshot
import nl.petrichor.app.data.wardrobe.WardrobeRepository
import nl.petrichor.app.ui.AppNavigationBar
import nl.petrichor.app.ui.AppTab
import nl.petrichor.app.ui.background.AppBackgroundController
import nl.petrichor.app.ui.background.AppWeatherState
import nl.petrichor.app.ui.background.ParkBackground
import nl.petrichor.app.ui.background.SCENE_FADE_MILLIS
import nl.petrichor.app.ui.background.animatedParkColorScheme
import nl.petrichor.app.ui.background.isDark
import nl.petrichor.app.ui.journal.JournalActionBus
import nl.petrichor.app.ui.journal.JournalPendingAction
import nl.petrichor.app.ui.journal.JournalScreen
import nl.petrichor.app.ui.recommendation.RecommendationScreen
import nl.petrichor.app.ui.wardrobe.WardrobeScreen
import nl.petrichor.app.ui.weather.GuideViewModel
import nl.petrichor.app.ui.weather.WeatherScreen
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

/**
 * App shell: owns the park background and everything shared across tabs. Layers, back to front:
 * the [ParkBackground] scene, a per-tab scrim ([AppTab.scrimAlpha]) that follows the active
 * scheme, then a transparent [Scaffold] with the tabs. Tabs switch only from the bottom bar
 * ([AppNavigationBar]); swiping never changes tab, so swipeable content inside a tab (outfit
 * cards, the calendar) cannot flip it by accident. Also owns the single weather load
 * ([AppBackgroundController]) shared with the Weather and Suggestions tabs, the sky-following
 * animated [MaterialTheme], and notification deep links into the Journal tab.
 *
 * @param modifier the modifier for the app shell's root box.
 * @param onDarkThemeChange called whenever the effective dark scheme changes; Android uses it
 *   to switch system-bar icon contrast at the crossfade midpoint, other platforms ignore it.
 */
@Composable
fun App(
    modifier: Modifier = Modifier,
    onDarkThemeChange: (Boolean) -> Unit = {},
) {
    // The app opens on the first tab (Suggestions).
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { AppTab.entries.size })
    val coroutineScope = rememberCoroutineScope()
    val selectedTab = AppTab.entries[pagerState.currentPage]
    val pendingJournalAction by JournalActionBus.action.collectAsStateWithLifecycle()

    val inspection = LocalInspectionMode.current
    val controller = if (inspection) null else viewModel { AppBackgroundController() }
    val guideViewModel = if (inspection) null else viewModel { GuideViewModel() }
    val weatherState = controller?.weather?.collectAsStateWithLifecycle()?.value ?: AppWeatherState()
    val condition =
        controller?.condition?.collectAsStateWithLifecycle()?.value
            ?: remember { BackgroundConditionResolver.resolve(null, Clock.System.now()) }
    val colorScheme = animatedParkColorScheme(condition.isDark())
    AppDarkThemeObserver(condition = condition, onDarkThemeChange = onDarkThemeChange)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scrimAlpha by animateFloatAsState(selectedTab.scrimAlpha, label = "Tab scene visibility")

    // One shared wardrobe and outfit repository across all tabs so laundry toggles and
    // built-in type seeding stay consistent between Suggestions, Wardrobe, and Journal.
    val outfitLogRepository = remember(inspection) { if (inspection) null else OutfitLogRepository() }

    // One shared affiliate feed, pre-warmed at app start so the sponsored items are ready by the
    // time the Wardrobe tab is opened (the pager only composes the visible tab). Only warmed once
    // the weather snapshot exists — the shopping context comes from it, and a null-weather fetch
    // must not populate the cache. The wardrobe's own refresh then hits the cache. The feed reads
    // the clothing-type rows through the app's one wardrobe repository, so adverts always match
    // the same database rows the rest of the app uses.
    val wardrobeRepository = remember { WardrobeRepository() }
    val affiliateFeed =
        remember(wardrobeRepository) {
            AffiliateFeed(typesProvider = { wardrobeRepository.getClothingTypes().first() })
        }

    AppShellEffects(
        controller = controller,
        lifecycle = lifecycle,
        outfitLogRepository = outfitLogRepository,
        weatherState = weatherState,
        affiliateFeed = affiliateFeed,
        inspection = inspection,
        pendingJournalAction = pendingJournalAction,
        pagerState = pagerState,
    )

    MaterialSymbolsRenderingScope {
        MaterialTheme(colorScheme = colorScheme) {
            AppShellContent(
                modifier = modifier,
                condition = condition,
                scrimAlpha = scrimAlpha,
                pagerState = pagerState,
                selectedTab = selectedTab,
                coroutineScope = coroutineScope,
                dependencies =
                    TabDependencies(
                        weatherState = weatherState,
                        guideViewModel = guideViewModel,
                        affiliateFeed = affiliateFeed,
                        wardrobeRepository = wardrobeRepository,
                        outfitLogRepository = outfitLogRepository,
                        pendingJournalAction = pendingJournalAction,
                        onActionConsume = { JournalActionBus.consume() },
                        onRetryWeather = { controller?.retry() },
                    ),
            )
        }
    }
}

/**
 * Reports the effective dark scheme to [onDarkThemeChange] (Android switches system-bar icon
 * contrast at the scene crossfade midpoint). The delay matches the background fade.
 */
@Composable
private fun AppDarkThemeObserver(
    condition: BackgroundCondition,
    onDarkThemeChange: (Boolean) -> Unit,
) {
    var dark by remember { mutableStateOf(condition.isDark()) }
    LaunchedEffect(condition) {
        delay((SCENE_FADE_MILLIS / 2L).milliseconds)
        dark = condition.isDark()
    }
    // rememberUpdatedState so the effect captures a stable reference, not the lambda parameter.
    val currentOnDarkThemeChange by rememberUpdatedState(onDarkThemeChange)
    LaunchedEffect(dark) { currentOnDarkThemeChange(dark) }
}

/**
 * The app shell's background side effects: the background controller's lifecycle, the weather
 * backfill for today's outfits, the affiliate feed pre-warm, and journal notification deep links.
 */
@Composable
private fun AppShellEffects(
    controller: AppBackgroundController?,
    lifecycle: Lifecycle,
    outfitLogRepository: OutfitLogRepository?,
    weatherState: AppWeatherState,
    affiliateFeed: AffiliateFeed,
    inspection: Boolean,
    pendingJournalAction: JournalPendingAction?,
    pagerState: PagerState,
) {
    LaunchedEffect(controller, lifecycle) {
        if (controller != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { controller.run() }
    }

    // Outfits logged today before the weather loaded (or offline) get today's weather once it arrives.
    // Fresh weather only: an offline cached forecast must not be stamped onto today's outfits.
    LaunchedEffect(outfitLogRepository, weatherState.freshWeather) {
        val weather = weatherState.freshWeather
        if (outfitLogRepository != null && weather != null) {
            val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
            outfitLogRepository.backfillWeather(today, buildEntryWeatherSnapshot(weather, today, today))
        }
    }

    LaunchedEffect(affiliateFeed, weatherState.place, weatherState.weather) {
        val weather = weatherState.weather
        if (!inspection && weather != null) {
            // Collect the whole stream so every store finishes and the final merged adverts
            // land in the feed cache; the wardrobe's own refresh then hits the cache.
            affiliateFeed.fetch(weatherState.place, weather).collect { /* pre-warm only; emissions discarded */ }
        }
    }

    // Notification deep links: open the Journal tab when an action is pending.
    LaunchedEffect(pendingJournalAction) {
        if (pendingJournalAction != null) {
            pagerState.scrollToPage(AppTab.JOURNAL.ordinal)
        }
    }
}

/** The shell's visible layers: park background, per-tab scrim, and the tab pager with the nav bar. */
@Composable
private fun AppShellContent(
    modifier: Modifier = Modifier,
    condition: BackgroundCondition,
    scrimAlpha: Float,
    pagerState: PagerState,
    selectedTab: AppTab,
    coroutineScope: CoroutineScope,
    dependencies: TabDependencies,
) {
    Box(modifier = modifier.fillMaxSize()) {
        ParkBackground(condition)
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface.copy(alpha = scrimAlpha)))
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                AppNavigationBar(
                    selected = selectedTab,
                    // Jump straight to the tab: sliding past the others would compose them too.
                    onSelect = { tab -> coroutineScope.launch { pagerState.scrollToPage(tab.ordinal) } },
                )
            },
        ) { padding ->
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = false,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding),
            ) { page ->
                AppTabContent(
                    tab = AppTab.entries[page],
                    dependencies = dependencies,
                )
            }
        }
    }
}

/** Shell-shared inputs the tabs consume, bundled because [AppTabContent] has a single call site in [App]. */
private data class TabDependencies(
    val weatherState: AppWeatherState,
    val guideViewModel: GuideViewModel?,
    val affiliateFeed: AffiliateFeed,
    val wardrobeRepository: WardrobeRepository,
    val outfitLogRepository: OutfitLogRepository?,
    val pendingJournalAction: JournalPendingAction?,
    val onActionConsume: () -> Unit,
    val onRetryWeather: () -> Unit,
)

/** Hosts the screen for [tab], forwarding the shell-shared [TabDependencies] to the tabs that consume them. */
@Composable
private fun AppTabContent(
    tab: AppTab,
    dependencies: TabDependencies,
) {
    when (tab) {
        AppTab.SUGGESTIONS -> {
            RecommendationScreen(
                weatherState = dependencies.weatherState,
                wardrobeRepository = dependencies.wardrobeRepository,
                outfitLogRepository = dependencies.outfitLogRepository,
                modifier = Modifier.statusBarsPadding(),
            )
        }

        AppTab.WARDROBE -> {
            WardrobeScreen(
                weatherState = dependencies.weatherState,
                affiliateFeed = dependencies.affiliateFeed,
                wardrobeRepository = dependencies.wardrobeRepository,
            )
        }

        AppTab.JOURNAL -> {
            JournalScreen(
                weather = dependencies.weatherState.freshWeather,
                wardrobeRepository = dependencies.wardrobeRepository,
                outfitLogRepository = dependencies.outfitLogRepository,
                pendingAction = dependencies.pendingJournalAction,
                onActionConsume = dependencies.onActionConsume,
            )
        }

        AppTab.WEATHER -> {
            WeatherScreen(
                weatherState = dependencies.weatherState,
                guideViewModel = dependencies.guideViewModel,
                modifier = Modifier.statusBarsPadding(),
                onRetry = dependencies.onRetryWeather,
            )
        }
    }
}
