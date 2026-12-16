package nl.petrichor.app.ui

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/**
 * A [MutableTransitionState] for a full-screen overlay whose selection lives in the caller: the
 * transition targets [visible], and once it settles, [onShow] runs when it became visible and
 * [onDismiss] runs after a hidden overlay's exit animation finished (so the caller can clear its
 * selection only then, letting the closing animation play in full).
 */
@Composable
fun rememberSettlingTransition(
    selectionKey: Any?,
    animate: Boolean,
    visible: Boolean,
    onShow: () -> Unit,
    onDismiss: () -> Unit,
): MutableTransitionState<Boolean> {
    val transition = remember(selectionKey) { MutableTransitionState(!animate) }
    transition.targetState = visible
    val currentOnShow by rememberUpdatedState(onShow)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(transition.currentState, transition.isIdle, selectionKey, visible) {
        settleOverlayTransition(
            transition = transition,
            hasSelection = selectionKey != null,
            shown = visible,
            onShow = currentOnShow,
            onDismiss = currentOnDismiss,
        )
    }
    return transition
}

/**
 * Settles an overlay transition once it is idle: when the shown state has settled, [onShow] runs;
 * when a hidden overlay's exit has finished, [onDismiss] runs so the selection can be cleared.
 */
internal fun settleOverlayTransition(
    transition: MutableTransitionState<Boolean>,
    hasSelection: Boolean,
    shown: Boolean,
    onShow: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (!transition.isIdle || !hasSelection) return
    if (transition.currentState) {
        onShow()
    } else if (!shown) {
        onDismiss()
    }
}
