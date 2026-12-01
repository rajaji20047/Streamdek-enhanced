package net.streamdek.mobile.nativeapp

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.streamdek.mobile.R

/**
 * Slide-to-delete for a title's completed downloads, ported from official 2.2.10.
 *
 * Official's swipe-to-delete is NOT on the Downloads settings rows and NOT on the Library
 * Downloads section: its only caller is the details actions area, where one overlay deletes
 * ALL completed downloads of the open title in one slide (a movie: 1; a series: every
 * downloaded episode). That is a UX caveat, not a bug in this port — it is what official does —
 * but a series viewer sliding once should know the whole season's downloads go with it, which
 * is why the confirm dialog below is shown on every release past the threshold.
 *
 * DIVERGENCE (deliberate, decided 2026-12-01): official deletes directly on release past the
 * threshold; the only fully-traced trigger for its "Delete download?" dialog is the handle's
 * accessibility action. This port shows the dialog on release past the threshold instead, so a
 * slip of the thumb cannot wipe a series' downloads with no way back. There is no undo window.
 */
enum class DownloadDeleteOutcome { Deleted, Failed, InUse }

enum class DeleteSwipePhase { Idle, Dragging, Committed }

enum class DeleteSwipeArm { None, Armed, Disarmed }

/**
 * What the details page hands the overlay: the title's completed downloads plus the removal
 * that deletes them. Carried through [LocalDownloadDeleteTarget] (default null) so both detail
 * heroes reach the same [StreamDekDetailActions] without threading another parameter through
 * every hero signature.
 */
data class DownloadDeleteTarget(
  val entries: List<DownloadEntry>,
  val remove: (List<String>, (DownloadDeleteOutcome) -> Unit) -> Unit,
)

val LocalDownloadDeleteTarget: ProvidableCompositionLocal<DownloadDeleteTarget?> =
  compositionLocalOf { null }

/** The drag state of one slide-to-delete bar: offset, threshold arm, dialog and delete flags. */
class DownloadDeleteSwipeState internal constructor(
  private val scope: CoroutineScope,
  val motion: MotionSettings,
) {
  val offset = Animatable(0f)
  var maxDragPx by mutableFloatStateOf(0f)
  val progress: Float
    get() = if (maxDragPx > 0f) (-offset.value / maxDragPx).coerceIn(0f, 1f) else 0f
  var phase by mutableStateOf(DeleteSwipePhase.Idle)
    private set
  var arm by mutableStateOf(DeleteSwipeArm.None)
    private set
  var showDialog by mutableStateOf(false)
    internal set
  var deleting by mutableStateOf(false)
    private set
  private var job: Job? = null

  fun onDragStart() {
    if (deleting || phase == DeleteSwipePhase.Committed) return
    job?.cancel()
    phase = DeleteSwipePhase.Dragging
    arm = DeleteSwipeArm.None
  }

  fun onDrag(dragAmount: Float, haptics: HapticFeedback) {
    if (deleting || phase == DeleteSwipePhase.Committed) return
    val newOffset = (offset.value + dragAmount).coerceIn(-maxDragPx, 0f)
    scope.launch { offset.snapTo(newOffset) }
    val crossed = -newOffset / maxDragPx.coerceAtLeast(1f) >= DELETE_THRESHOLD
    when {
      crossed && arm != DeleteSwipeArm.Armed -> {
        arm = DeleteSwipeArm.Armed
        haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
      }
      !crossed && arm == DeleteSwipeArm.Armed -> arm = DeleteSwipeArm.Disarmed
    }
  }

  fun onDragEnd(haptics: HapticFeedback) {
    if (deleting || phase == DeleteSwipePhase.Committed) return
    if (progress >= DELETE_THRESHOLD) {
      phase = DeleteSwipePhase.Committed
      haptics.performHapticFeedback(HapticFeedbackType.Confirm)
      showDialog = true
    } else {
      reset()
    }
  }

  fun onDragCancel() {
    if (deleting || phase == DeleteSwipePhase.Committed) return
    reset()
  }

  fun dismissDialog() {
    showDialog = false
    reset()
  }

  /** Accessibility path to the confirm dialog: no drag needed to reach the delete. */
  fun openDialog() {
    if (deleting) return
    phase = DeleteSwipePhase.Committed
    showDialog = true
  }

  /** Delete is confirmed: flag it after the post-commit beat, run the removal, then settle. */
  fun confirmDelete(target: DownloadDeleteTarget, haptics: HapticFeedback) {
    showDialog = false
    job = scope.launch {
      delay(motion.scaled(POST_COMMIT_DELAY_MS).toLong())
      deleting = true
      target.remove(target.entries.map { it.id }) { outcome ->
        when (outcome) {
          DownloadDeleteOutcome.Deleted -> {
            // The entries leave uiState on the ViewModel's refresh, so the overlay fades
            // out on its own. This hold only resets the bar if that never arrives.
            // 4000ms is a state hold, not an animation: AnimationSpeed scales durations
            // of things that move, never functional timers, so it stays real time.
            job = scope.launch {
              delay(POST_DELETE_HOLD_MS)
              reset()
            }
          }
          DownloadDeleteOutcome.Failed, DownloadDeleteOutcome.InUse -> {
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            job = scope.launch {
              delay(motion.scaled(RESET_DELAY_MS).toLong())
              deleting = false
              reset()
            }
          }
        }
      }
    }
  }

  fun reset(immediate: Boolean = false) {
    job?.cancel()
    phase = DeleteSwipePhase.Idle
    arm = DeleteSwipeArm.None
    deleting = false
    showDialog = false
    job = scope.launch {
      if (immediate) offset.snapTo(0f)
      else offset.animateTo(0f, tween(motion.scaled(RESET_ANIMATION_MS)))
    }
  }

  companion object {
    const val DELETE_THRESHOLD = 0.8f
    const val FADE_IN_MS = 150
    const val FADE_OUT_MS = 250
    const val RESET_DELAY_MS = 250
    const val RESET_ANIMATION_MS = 250
    const val POST_COMMIT_DELAY_MS = 450
    const val POST_DELETE_HOLD_MS = 4_000L
  }
}

@Composable
fun rememberDownloadDeleteSwipeState(): DownloadDeleteSwipeState {
  val scope = rememberCoroutineScope()
  val motion = LocalMotionSettings.current
  return remember(scope, motion) { DownloadDeleteSwipeState(scope, motion) }
}

/**
 * The slide-to-delete bar. Renders nothing when the target has no completed downloads.
 *
 * A 48dp handle drags LEFT across the bar (maxDrag = width - handle); the content follows the
 * drag with fading alpha while a red wash grows behind it. Release below 80% snaps back;
 * release at or past it commits and asks "Delete download?" first (see the divergence note
 * above). The bar is the whole gesture surface: no swipe handling lives on the Downloads
 * settings rows or the Library Downloads section, matching official.
 */
@Composable
fun DownloadDeleteSwipeOverlay(
  target: DownloadDeleteTarget,
  modifier: Modifier = Modifier,
) {
  val state = rememberDownloadDeleteSwipeState()
  val haptics = LocalHapticFeedback.current
  val motion = LocalMotionSettings.current
  val density = LocalDensity.current
  val entries = target.entries
  val foreground = MaterialTheme.colorScheme.onBackground

  // A new title means a new set of downloads: never carry a half-drag across it.
  // Keyed on the target (remembered on the entries in DetailScreen), so a drag in progress
  // is untouched — the target identity only changes when the entries do.
  LaunchedEffect(target) { state.reset(immediate = true) }

  val labelRes = when {
    state.deleting -> R.string.download_deleting
    state.progress >= DownloadDeleteSwipeState.DELETE_THRESHOLD -> R.string.download_release_to_delete
    else -> R.string.download_slide_to_delete
  }
  AnimatedVisibility(
    visible = entries.isNotEmpty(),
    enter = fadeIn(animationSpec = tween(motion.scaled(DownloadDeleteSwipeState.FADE_IN_MS))),
    exit = fadeOut(animationSpec = tween(motion.scaled(DownloadDeleteSwipeState.FADE_OUT_MS))),
    modifier = modifier.testTag("download_delete_swipe"),
  ) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
      val handlePx = with(density) { HANDLE_SIZE.toPx() }
      val maxDragPx = (constraints.maxWidth - handlePx).coerceAtLeast(0f)
      SideEffect { state.maxDragPx = maxDragPx }
      val progress = state.progress
      val redAlpha = when {
        state.phase == DeleteSwipePhase.Idle && progress <= 0f -> 0f
        progress >= DownloadDeleteSwipeState.DELETE_THRESHOLD -> 0.94f
        else -> 0.16f + 0.4f * (progress / DownloadDeleteSwipeState.DELETE_THRESHOLD)
      }
      val armed = progress >= DownloadDeleteSwipeState.DELETE_THRESHOLD
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(HANDLE_SIZE)
          .clip(StreamDekRadius.pill)
          .drawBehind {
            val radius = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(color = foreground.copy(alpha = 0.08f), cornerRadius = radius)
            if (redAlpha > 0f) {
              drawRoundRect(color = Color(DELETE_RED), alpha = redAlpha, cornerRadius = radius)
            }
          },
        contentAlignment = Alignment.Center,
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .offset { IntOffset(state.offset.value.roundToInt(), 0) }
            .graphicsLayer { alpha = (1f - 0.5f * progress).coerceIn(0.5f, 1f) },
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            stringResource(labelRes),
            color = foreground,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier
              .weight(1f)
              .padding(start = 16.dp),
          )
          // stringResource is @Composable and cannot run inside the semantics {}
          // block below, so read both strings here and pass the plain values in.
          val slideDescription = stringResource(R.string.download_slide_to_delete)
          val deleteConfirmTitle = stringResource(R.string.download_delete_confirm_title)
          Box(
            modifier = Modifier
              .size(HANDLE_SIZE)
              .clip(StreamDekRadius.pill)
              .drawBehind { drawCircle(color = if (armed) Color(HANDLE_RED) else foreground.copy(alpha = 0.16f)) }
              .pointerInput(target, state.deleting) {
                detectHorizontalDragGestures(
                  onDragStart = { state.onDragStart() },
                  onDragEnd = { state.onDragEnd(haptics) },
                  onDragCancel = { state.onDragCancel() },
                  onHorizontalDrag = { _, dragAmount -> state.onDrag(dragAmount, haptics) },
                )
              }
              .semantics {
                role = Role.Button
                contentDescription = slideDescription
                // The accessibility path to the same confirm dialog official wires to the
                // handle's onClick action: no drag needed to reach the delete.
                onClick(label = deleteConfirmTitle) {
                  state.openDialog()
                  true
                }
              },
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              Icons.Rounded.DragHandle,
              contentDescription = null,
              modifier = Modifier.size(22.dp),
              tint = if (armed) Color.White else foreground,
            )
          }
        }
      }
    }
  }
  if (state.showDialog) {
    AlertDialog(
      onDismissRequest = { state.dismissDialog() },
      title = { Text(stringResource(R.string.download_delete_confirm_title)) },
      text = { Text(stringResource(R.string.download_delete_confirm_body)) },
      confirmButton = {
        TextButton(onClick = { state.confirmDelete(target, haptics) }) {
          Text(stringResource(R.string.action_delete))
        }
      },
      dismissButton = {
        TextButton(onClick = { state.dismissDialog() }) {
          Text(stringResource(R.string.action_cancel))
        }
      },
    )
  }
}

private val HANDLE_SIZE = 48.dp
private const val DELETE_RED = 0xFFDC2626
private const val HANDLE_RED = 0xFF991B1B
