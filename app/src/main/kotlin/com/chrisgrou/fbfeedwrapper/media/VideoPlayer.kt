package com.chrisgrou.fbfeedwrapper.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebSettings
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.DefaultDashChunkSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView

/**
 * A video over the whole screen, in the size the connection can take. The addresses come
 * with Facebook's page and expire after a while, so there is a way on when they no longer
 * play: first the small file, then Facebook itself.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(
    source: VideoSource,
    saving: Int?,
    onSave: () -> Unit,
    onOpenOnFacebook: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    val player = remember(source) {
        val http = DefaultHttpDataSource.Factory().setUserAgent(WebSettings.getDefaultUserAgent(context))
        val small: MediaSource? = source.file?.let { ProgressiveMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(it)) }
        val whole: MediaSource? = source.manifest?.let {
            DashMediaSource.Factory(DefaultDashChunkSource.Factory(http), null).createMediaSource(it)
        }
        val order = listOfNotNull(whole, small)
        ExoPlayer.Builder(context).build().apply {
            // Takes over from music that is playing, and stops for a call.
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            var tried = 0
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    tried++
                    if (tried < order.size) {
                        setMediaSource(order[tried])
                        prepare()
                    } else {
                        failed = true
                    }
                }
            })
            setMediaSource(order.first())
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (failed) {
                Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                ) {
                    Text("Το βίντεο δεν παίζει εδώ.", color = Color.White)
                    Button(onClick = onOpenOnFacebook) { Text("Άνοιγμα στο Facebook") }
                    OutlinedButton(onClick = onDismiss) { Text("Κλείσιμο", color = Color.White) }
                }
            } else {
                AndroidView(
                    factory = {
                        PlayerView(it).apply {
                            this.player = player
                            useController = false
                            keepScreenOn = true
                        }
                    },
                    // The view is made once; the player can be another by now.
                    update = { it.player = player },
                    onRelease = { it.player = null },
                    modifier = Modifier.fillMaxSize(),
                )
                VideoControls(
                    player = player,
                    saving = saving,
                    onSave = onSave,
                    onOpenOnFacebook = onOpenOnFacebook,
                    // Another app can only be given one address, which the small file has.
                    onOpenElsewhere = source.file?.let { file -> { openInOtherPlayer(context, file) } },
                    onClose = onDismiss,
                )
            }
        }
    }
}

private fun openInOtherPlayer(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/mp4")
    runCatching { context.startActivity(Intent.createChooser(intent, "Αναπαραγωγή με")) }
        .onFailure { Toast.makeText(context, "Δεν βρέθηκε άλλος player", Toast.LENGTH_SHORT).show() }
}
