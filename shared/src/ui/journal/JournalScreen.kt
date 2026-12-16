package nl.petrichor.app.ui.journal

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.OutfitLogRepository
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.outfit.buildEntryWeatherSnapshot
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeCatalog
import nl.petrichor.app.data.wardrobe.WardrobeRepository
import nl.petrichor.app.data.weather.WeatherSnapshot
import nl.petrichor.app.platform.BackHandler
import nl.petrichor.app.ui.BoxMessage
import nl.petrichor.app.ui.ListMaxWidth
import nl.petrichor.app.ui.SnackbarEffect
import nl.petrichor.app.ui.centredWithMaxWidth
import nl.petrichor.app.ui.rememberSettlingTransition
import kotlin.time.Clock

/**
 * Journal tab: lists logged outfits newest-first, FAB to log an outfit (saved with the
 * app shell's shared [weather]; null while it is still loading or offline),
 * tap opens the detail sheet, and consumes [pendingAction] from the JournalActionBus
 * (notification deep links). Owns all journal state per project convention (held in
 * [JournalUiState]); [JournalBody] renders the list, the detail sheet and the dialogs.
 */
@Composable
fun JournalScreen(
    modifier: Modifier = Modifier,
    weather: WeatherSnapshot? = null,
    wardrobeRepository: WardrobeRepository? = null,
    outfitLogRepository: OutfitLogRepository? = null,
    pendingAction: JournalPendingAction? = null,
    onActionConsume: () -> Unit = {},
    // Injectable for tests/previews; created via the default factory per project convention.
    journalViewModel: JournalViewModel =
        viewModel {
            JournalViewModel(
                repository = outfitLogRepository ?: OutfitLogRepository(),
                wardrobeRepository = wardrobeRepository ?: WardrobeRepository(),
            )
        },
) {
    if (LocalInspectionMode.current) {
        BoxMessage(message = "Journal preview", modifier = modifier.fillMaxSize())
        return
    }

    val entries by journalViewModel.entries.collectAsStateWithLifecycle(emptyList())
    val wardrobePieces by journalViewModel.wardrobePieces.collectAsStateWithLifecycle(emptyList())
    val typeCatalog by journalViewModel.typeCatalog.collectAsStateWithLifecycle(ClothingTypeCatalog.EMPTY)
    val today = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()) }

    val uiState = rememberJournalUiState()
    var selectedEntryId by uiState.selectedEntryId
    val selectedEntry = entries.firstOrNull { it.entry.id == selectedEntryId }
    val snackbarHostState = remember { SnackbarHostState() }
    val detailTransition = rememberJournalDetailTransition(uiState, selectedEntry)
    // Consume a pending deep-link action once its dialog closes or saves.
    val consumeAction = { if (pendingAction != null) onActionConsume() }

    JournalSideEffects(
        snackbarHostState = snackbarHostState,
        snackbarMessage = journalViewModel.snackbarMessage,
        onClearSnackbar = journalViewModel::clearSnackbar,
        pendingAction = pendingAction,
        uiState = uiState,
        onFindUnsurveyedToday = { journalViewModel.mostRecentUnsurveyedToday() },
    )

    JournalBody(
        modifier = modifier,
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        entries = entries.toImmutableList(),
        wardrobePieces = wardrobePieces.toImmutableList(),
        typeCatalog = typeCatalog,
        today = today,
        weather = weather,
        detailTransition = detailTransition,
        selectedEntry = selectedEntry,
        onConsumeAction = consumeAction,
        onLogOutfit = journalViewModel::logOutfit,
        onUpdateOutfit = journalViewModel::updateOutfit,
        onDeleteEntry = journalViewModel::deleteEntry,
        onSaveSurvey = journalViewModel::saveSurvey,
        onEntryById = journalViewModel::entryById,
        onMarkLaundry = journalViewModel::markOutfitLaundry,
        onClearLaundry = journalViewModel::clearOutfitLaundry,
    )
}

/** All journal UI state, owned by [JournalScreen] per project convention. */
private class JournalUiState(
    val selectedEntryId: MutableState<Long?>,
    val showDetail: MutableState<Boolean>,
    val animateDetail: MutableState<Boolean>,
) {
    var showAddDialog by mutableStateOf(false)
    var editingOutfit by mutableStateOf<OutfitEntryWithPieces?>(null)
    var closingEntry by mutableStateOf<OutfitEntryWithPieces?>(null)
    var showSurvey by mutableStateOf(false)
    var surveyTarget by mutableStateOf<OutfitEntryWithPieces?>(null)
    var surveyEmptyState by mutableStateOf(false)
    var surveyAfterLog by mutableStateOf(false)
}

@Composable
private fun rememberJournalUiState(): JournalUiState {
    val selectedEntryId = rememberSaveable { mutableStateOf<Long?>(null) }
    val showDetail = rememberSaveable { mutableStateOf(false) }
    val animateDetail = rememberSaveable { mutableStateOf(false) }
    return remember(selectedEntryId, showDetail, animateDetail) {
        JournalUiState(
            selectedEntryId = selectedEntryId,
            showDetail = showDetail,
            animateDetail = animateDetail,
        )
    }
}

/**
 * The detail sheet transition. The selection is only cleared once the exit transition has
 * finished, so the closing animation plays in full.
 */
@Composable
private fun rememberJournalDetailTransition(
    uiState: JournalUiState,
    selectedEntry: OutfitEntryWithPieces?,
): MutableTransitionState<Boolean> {
    var selectedEntryId by uiState.selectedEntryId
    var animateDetail by uiState.animateDetail
    var showDetail by uiState.showDetail
    return rememberSettlingTransition(
        selectionKey = selectedEntryId,
        animate = animateDetail,
        visible = showDetail && selectedEntry != null,
        onShow = { animateDetail = false },
        onDismiss = {
            selectedEntryId = null
            uiState.closingEntry = null
        },
    )
}

/** Snackbar presentation and the notification deep-link effect. */
@Composable
private fun JournalSideEffects(
    snackbarHostState: SnackbarHostState,
    snackbarMessage: String?,
    onClearSnackbar: () -> Unit,
    pendingAction: JournalPendingAction?,
    uiState: JournalUiState,
    onFindUnsurveyedToday: suspend () -> OutfitEntryWithPieces?,
) {
    SnackbarEffect(
        hostState = snackbarHostState,
        message = snackbarMessage,
        onClear = onClearSnackbar,
    )

    // Notification deep links: open the corresponding dialog once.
    val currentFindUnsurveyedToday by rememberUpdatedState(onFindUnsurveyedToday)
    LaunchedEffect(pendingAction) {
        when (pendingAction) {
            JournalPendingAction.ADD_OUTFIT -> {
                uiState.editingOutfit = null
                uiState.showAddDialog = true
            }

            JournalPendingAction.SURVEY -> {
                val target = currentFindUnsurveyedToday()
                uiState.surveyTarget = target
                uiState.surveyEmptyState = target == null
                uiState.showSurvey = true
            }

            null -> {}
        }
    }
}

/** The screen body: back handler, the entry list with its FAB, the detail sheet and the dialogs. */
@Composable
private fun JournalBody(
    uiState: JournalUiState,
    snackbarHostState: SnackbarHostState,
    entries: ImmutableList<OutfitEntryWithPieces>,
    wardrobePieces: ImmutableList<ClothingPiece>,
    typeCatalog: ClothingTypeCatalog,
    today: LocalDate,
    weather: WeatherSnapshot?,
    detailTransition: MutableTransitionState<Boolean>,
    selectedEntry: OutfitEntryWithPieces?,
    onConsumeAction: () -> Unit,
    onLogOutfit: suspend (OutfitEntry, List<ClothingPiece>) -> Long?,
    onUpdateOutfit: suspend (OutfitEntry, List<ClothingPiece>, String?) -> Boolean,
    onDeleteEntry: (OutfitEntry) -> Unit,
    onSaveSurvey: suspend (Long, Int, WarmthVerdict) -> Boolean,
    onEntryById: suspend (Long) -> OutfitEntryWithPieces?,
    onMarkLaundry: (Long, Int) -> Unit,
    onClearLaundry: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showDetail by uiState.showDetail
    Box(modifier = modifier.fillMaxSize()) {
        BackHandler(
            enabled = showDetail && !uiState.showAddDialog && !uiState.showSurvey,
            onBack = { showDetail = false },
        )

        JournalListScaffold(
            uiState = uiState,
            snackbarHostState = snackbarHostState,
            entries = entries,
        )

        JournalDetailSheetHost(
            uiState = uiState,
            detailTransition = detailTransition,
            selectedEntry = selectedEntry,
            onDeleteEntry = onDeleteEntry,
            onMarkLaundry = onMarkLaundry,
            onClearLaundry = onClearLaundry,
        )

        JournalAddOutfitDialogHost(
            uiState = uiState,
            wardrobePieces = wardrobePieces,
            typeCatalog = typeCatalog,
            today = today,
            weather = weather,
            onConsumeAction = onConsumeAction,
            onLogOutfit = onLogOutfit,
            onUpdateOutfit = onUpdateOutfit,
            onEntryById = onEntryById,
        )

        JournalSurveyDialogHost(
            uiState = uiState,
            onConsumeAction = onConsumeAction,
            onSaveSurvey = onSaveSurvey,
        )
    }
}

/** The scaffold with the log-outfit FAB and the entry list. */
@Composable
private fun JournalListScaffold(
    uiState: JournalUiState,
    snackbarHostState: SnackbarHostState,
    entries: ImmutableList<OutfitEntryWithPieces>,
) {
    var showDetail by uiState.showDetail
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (!showDetail) {
                FloatingActionButton(onClick = {
                    uiState.editingOutfit = null
                    uiState.showAddDialog = true
                }) {
                    MaterialSymbol(iconName = MaterialSymbols.ADD, contentDescription = "Log outfit")
                }
            }
        },
    ) { paddingValues ->
        JournalEntryList(
            entries = entries,
            onEntryClick = { entryWithPieces ->
                uiState.selectedEntryId.value = entryWithPieces.entry.id
                uiState.animateDetail.value = true
                showDetail = true
            },
            onSurveyClick = { entryWithPieces ->
                uiState.surveyTarget = entryWithPieces
                uiState.surveyEmptyState = false
                uiState.showSurvey = true
            },
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .statusBarsPadding()
                    .centredWithMaxWidth(ListMaxWidth),
        )
    }
}

/** The detail sheet overlay (exit animation completes before selection clears). */
@Composable
private fun JournalDetailSheetHost(
    uiState: JournalUiState,
    detailTransition: MutableTransitionState<Boolean>,
    selectedEntry: OutfitEntryWithPieces?,
    onDeleteEntry: (OutfitEntry) -> Unit,
    onMarkLaundry: (Long, Int) -> Unit,
    onClearLaundry: (Long) -> Unit,
) {
    var showDetail by uiState.showDetail
    (selectedEntry ?: uiState.closingEntry)?.let { entryWithPieces ->
        JournalDetailOverlay(
            entryWithPieces = entryWithPieces,
            detailTransition = detailTransition,
            actions =
                OutfitDetailActions(
                    onDismiss = { showDetail = false },
                    onEdit = { editing ->
                        showDetail = false
                        uiState.editingOutfit = editing
                        uiState.showAddDialog = true
                    },
                    onDelete = { deleted ->
                        uiState.closingEntry = deleted
                        onDeleteEntry(deleted.entry)
                        showDetail = false
                    },
                    onSurvey = { target ->
                        uiState.surveyTarget = target
                        uiState.surveyEmptyState = false
                        uiState.showSurvey = true
                    },
                    onMarkLaundry = { target, days -> onMarkLaundry(target.entry.id, days) },
                    onClearLaundry = { target -> onClearLaundry(target.entry.id) },
                ),
        )
    }
}

/** The add/edit outfit dialog, shown while [JournalUiState.showAddDialog] is set. */
@Composable
private fun JournalAddOutfitDialogHost(
    uiState: JournalUiState,
    wardrobePieces: ImmutableList<ClothingPiece>,
    typeCatalog: ClothingTypeCatalog,
    today: LocalDate,
    weather: WeatherSnapshot?,
    onConsumeAction: () -> Unit,
    onLogOutfit: suspend (OutfitEntry, List<ClothingPiece>) -> Long?,
    onUpdateOutfit: suspend (OutfitEntry, List<ClothingPiece>, String?) -> Boolean,
    onEntryById: suspend (Long) -> OutfitEntryWithPieces?,
) {
    if (!uiState.showAddDialog) return
    AddOutfitDialog(
        params =
            AddOutfitDialogParams(
                outfit = uiState.editingOutfit,
                typeCatalog = typeCatalog,
                wardrobePieces = wardrobePieces,
                today = today,
                onDismiss = {
                    uiState.showAddDialog = false
                    onConsumeAction()
                },
                onSave = { date, photoPath, notes, selectedPieces ->
                    val saved =
                        saveOutfit(
                            uiState = uiState,
                            weather = weather,
                            today = today,
                            date = date,
                            photoPath = photoPath,
                            notes = notes,
                            selectedPieces = selectedPieces,
                            onLogOutfit = onLogOutfit,
                            onUpdateOutfit = onUpdateOutfit,
                            onEntryById = onEntryById,
                        )
                    if (saved) {
                        uiState.showAddDialog = false
                        onConsumeAction()
                    }
                    saved
                },
            ),
    )
}

/** The survey dialog, shown while [JournalUiState.showSurvey] is set. */
@Composable
private fun JournalSurveyDialogHost(
    uiState: JournalUiState,
    onConsumeAction: () -> Unit,
    onSaveSurvey: suspend (Long, Int, WarmthVerdict) -> Boolean,
) {
    if (!uiState.showSurvey) return
    SurveyDialog(
        entry = if (uiState.surveyEmptyState) null else uiState.surveyTarget,
        onDismiss = {
            uiState.showSurvey = false
            onConsumeAction()
        },
        onSubmit = { entryId, score, verdict -> onSaveSurvey(entryId, score, verdict) },
        onLogOutfitFirst = {
            uiState.showSurvey = false
            uiState.surveyAfterLog = true
            uiState.editingOutfit = null
            uiState.showAddDialog = true
            onConsumeAction()
        },
    )
}

/**
 * Saves an outfit entry (new or edited). The app shell's already-loaded [weather] is stamped on
 * the entry: saving never waits on the network; without it the entry saves now and App.kt fills
 * today's weather in later. After logging an outfit first in the 20:00 flow, the survey reopens
 * for it.
 *
 * @return whether the save succeeded (the dialog closes only then).
 */
private suspend fun saveOutfit(
    uiState: JournalUiState,
    weather: WeatherSnapshot?,
    today: LocalDate,
    date: LocalDate,
    photoPath: String?,
    notes: String?,
    selectedPieces: List<ClothingPiece>,
    onLogOutfit: suspend (OutfitEntry, List<ClothingPiece>) -> Long?,
    onUpdateOutfit: suspend (OutfitEntry, List<ClothingPiece>, String?) -> Boolean,
    onEntryById: suspend (Long) -> OutfitEntryWithPieces?,
): Boolean {
    val editing = uiState.editingOutfit
    val snapshot = buildEntryWeatherSnapshot(weather, date, today)
    val entry = buildOutfitEntry(editing?.entry, date, photoPath, notes, snapshot)
    return if (editing == null) {
        val newId = onLogOutfit(entry, selectedPieces)
        if (newId != null && uiState.surveyAfterLog) {
            // 20:00 flow: after logging an outfit first, reopen the survey for it
            uiState.surveyTarget = onEntryById(newId)
            uiState.surveyEmptyState = false
            uiState.surveyAfterLog = false
            uiState.showSurvey = true
        }
        newId != null
    } else {
        onUpdateOutfit(entry, selectedPieces, editing.entry.photoPath)
    }
}
