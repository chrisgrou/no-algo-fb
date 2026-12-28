package com.chrisgrou.fbfeedwrapper.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import kotlin.math.abs
import kotlinx.coroutines.delay

private const val STEP_MS = 10_000L
private const val HIDE_AFTER_MS = 3_000L
private const val HINT_MS = 700L
private const val TICK_MS = 200L

/** A swipe across the whole screen moves this far, or the whole video if it is shorter. */
private const val SWIPE_RANGE_MS = 90_000L
private const val HOLD_SPEED = 2f
private val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f, 0.5f)
private val SCRIM = Color.Black.copy(alpha = 0.45f)

/**
 * Touch controls for a full-screen video. Tap shows or hides them, double tap on a side
 * jumps ten seconds, swiping sideways moves through the video, holding plays at double
 * speed and swiping down closes. The buttons are along the top, the less used
 * ones in a menu. [saving] is how much of it is saved, while that lasts.
 */
@Composable
fun VideoControls(
    player: Player,
    saving: Int?,
    onSave: () -> Unit,
    onOpenOnFacebook: () -> Unit,
    onOpenElsewhere: (() -> Unit)?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var visible by remember { mutableStateOf(true) }
    // Changes with every use of the controls, to start the countdown to hiding them over.
    var touches by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    var playbackState by remember { mutableIntStateOf(player.playbackState) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var muted by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var menu by remember { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    // Where a drag, on the picture or the bar, would land; the video follows on release.
    var dragTarget by remember { mutableStateOf<Long?>(null) }
    // Seconds jumped by a run of double taps, negative for back.
    var jumped by remember { mutableIntStateOf(0) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPlaybackStateChanged(state: Int) {
                playbackState = state
                if (state == Player.STATE_ENDED) visible = true
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0L)
            delay(TICK_MS)
        }
    }
    LaunchedEffect(visible, playing, touches, menu, dragTarget != null) {
        if (visible && playing && !menu && dragTarget == null) {
            delay(HIDE_AFTER_MS)
            visible = false
        }
    }
    LaunchedEffect(jumped) {
        if (jumped != 0) {
            delay(HINT_MS)
            jumped = 0
        }
    }

    fun jump(byMs: Long) {
        val end = if (duration > 0) duration else Long.MAX_VALUE
        player.seekTo((player.currentPosition + byMs).coerceIn(0L, end))
        val seconds = (byMs / 1000).toInt()
        // Adds up while it goes the same way.
        jumped = if (jumped * seconds > 0) jumped + seconds else seconds
        touches++
    }

    fun landDrag() {
        dragTarget?.let {
            player.seekTo(it)
            position = it
        }
        dragTarget = null
    }

    fun togglePlay() {
        touches++
        when {
            playbackState == Player.STATE_ENDED -> {
                player.seekTo(0L)
                player.play()
            }
            player.isPlaying -> player.pause()
            else -> player.play()
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .pointerInput(player) {
                detectTapGestures(
                    onTap = { visible = !visible },
                    onDoubleTap = { at ->
                        when {
                            at.x < size.width * 0.4f -> jump(-STEP_MS)
                            at.x > size.width * 0.6f -> jump(STEP_MS)
                            else -> togglePlay()
                        }
                    },
                    onLongPress = {
                        if (player.isPlaying) {
                            holding = true
                            player.setPlaybackSpeed(HOLD_SPEED)
                        }
                    },
                    onPress = {
                        tryAwaitRelease()
                        if (holding) {
                            holding = false
                            player.setPlaybackSpeed(speed)
                        }
                    },
                )
            }
            .pointerInput(player) {
                var start = 0L
                var movedX = 0f
                var movedY = 0f
                var sideways: Boolean? = null
                detectDragGestures(
                    onDragStart = {
                        start = player.currentPosition
                        movedX = 0f
                        movedY = 0f
                        sideways = null
                    },
                    onDragEnd = {
                        landDrag()
                        if (sideways == false && movedY > size.height * 0.15f) onClose()
                    },
                    onDragCancel = { dragTarget = null },
                ) { _, amount ->
                    movedX += amount.x
                    movedY += amount.y
                    // The first movement decides, so a slanted swipe doesn't do both.
                    val isSideways = sideways ?: (abs(movedX) > abs(movedY)).also { sideways = it }
                    if (isSideways && duration > 0) {
                        val range = minOf(duration, SWIPE_RANGE_MS)
                        dragTarget = (start + (movedX / size.width * range).toLong()).coerceIn(0L, duration)
                    }
                }
            },
    ) {
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.3f))) {
                Row(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RoundButton(Icons.Filled.Close, "Κλείσιμο", onClose)
                    Spacer(Modifier.weight(1f))
                    TextButton("${speed.toString().removeSuffix(".0")}×", "Ταχύτητα") {
                        speed = SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.size]
                        player.setPlaybackSpeed(speed)
                        touches++
                    }
                    RoundButton(
                        if (muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                        if (muted) "Με ήχο" else "Χωρίς ήχο",
                        {
                            muted = !muted
                            player.volume = if (muted) 0f else 1f
                            touches++
                        },
                    )
                    if (saving == null) {
                        RoundButton(Icons.Filled.Download, "Λήψη", {
                            touches++
                            onSave()
                        })
                    } else {
                        TextButton("$saving%", "Κατεβαίνει") { touches++ }
                    }
                    Box {
                        RoundButton(Icons.Filled.MoreVert, "Περισσότερα", { menu = true })
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Άνοιγμα στο Facebook") },
                                onClick = {
                                    menu = false
                                    onOpenOnFacebook()
                                },
                            )
                            if (onOpenElsewhere != null) {
                                DropdownMenuItem(
                                    text = { Text("Άνοιγμα με άλλο player") },
                                    onClick = {
                                        menu = false
                                        player.pause()
                                        onOpenElsewhere()
                                    },
                                )
                            }
                        }
                    }
                }
                Row(
                    Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    RoundButton(Icons.Filled.Replay10, "10 δευτερόλεπτα πίσω", { jump(-STEP_MS) }, size = 64.dp)
                    RoundButton(
                        when {
                            playbackState == Player.STATE_ENDED -> Icons.Filled.Replay
                            playing -> Icons.Filled.Pause
                            else -> Icons.Filled.PlayArrow
                        },
                        if (playing) "Παύση" else "Αναπαραγωγή",
                        ::togglePlay,
                        size = 84.dp,
                    )
                    RoundButton(Icons.Filled.Forward10, "10 δευτερόλεπτα μπροστά", { jump(STEP_MS) }, size = 64.dp)
                }
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TimeText(dragTarget ?: position)
                        Slider(
                            value = (dragTarget ?: position).toFloat(),
                            onValueChange = { dragTarget = it.toLong() },
                            onValueChangeFinished = {
                                landDrag()
                                touches++
                            },
                            valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                            enabled = duration > 0,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.35f),
                            ),
                            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                        )
                        TimeText(duration)
                    }
                }
            }
        }

        if (playbackState == Player.STATE_BUFFERING) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).size(100.dp), color = Color.White)
        }
        val target = dragTarget
        when {
            target != null -> Hint("${formatTime(target)} / ${formatTime(duration)}", Alignment.TopCenter)
            holding -> Hint("Ταχύτητα 2×", Alignment.TopCenter)
            jumped < 0 -> Hint("−${-jumped} δευτ.", Alignment.CenterStart)
            jumped > 0 -> Hint("+$jumped δευτ.", Alignment.CenterEnd)
        }
    }
}

@Composable
private fun RoundButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
) {
    Box(
        modifier.size(size).clip(CircleShape).background(SCRIM).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = Color.White, modifier = Modifier.size(size * 0.55f))
    }
}

/** As the round ones beside it, with a value in place of an icon. */
@Composable
private fun TextButton(text: String, description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(SCRIM)
            .clickable(onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1)
    }
}

@Composable
private fun TimeText(timeMs: Long) {
    Text(formatTime(timeMs), color = Color.White, style = MaterialTheme.typography.labelLarge)
}

/** What a gesture is doing, for as long as it does it. */
@Composable
private fun Hint(text: String, alignment: Alignment) {
    Box(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 72.dp), contentAlignment = alignment) {
        Text(
            text,
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(Color.Black.copy(alpha = 0.7f))
                .padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

private fun formatTime(timeMs: Long): String {
    val total = timeMs / 1000
    val minutes = total / 60 % 60
    val seconds = (total % 60).toString().padStart(2, '0')
    val hours = total / 3600
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$seconds" else "$minutes:$seconds"
}
