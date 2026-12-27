package com.chrisgrou.sanebook.feed

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView

/** Full-screen video. The address comes with the post and expires after a while, so
 *  there has to be a way on when it no longer plays. */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(url: String, onOpenOnFacebook: (() -> Unit)?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    val player = remember(url) {
        val source = ProgressiveMediaSource.Factory(DefaultHttpDataSource.Factory().setUserAgent(DESKTOP_USER_AGENT))
            .createMediaSource(MediaItem.fromUri(url))
        ExoPlayer.Builder(context).build().apply {
            // Takes over from music that is playing, and stops for a call.
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    failed = true
                }
            })
            setMediaSource(source)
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
                    if (onOpenOnFacebook != null) {
                        Button(onClick = onOpenOnFacebook) { Text("Άνοιγμα στο Facebook") }
                    }
                }
            } else {
                AndroidView(
                    factory = {
                        PlayerView(it).apply {
                            this.player = player
                            keepScreenOn = true
                            setShowNextButton(false)
                            setShowPreviousButton(false)
                        }
                    },
                    onRelease = { it.player = null },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Row(Modifier.fillMaxWidth().padding(4.dp)) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Κλείσιμο", tint = Color.White)
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { downloadVideo(context, url) }) {
                    Icon(Icons.Filled.Download, contentDescription = "Λήψη", tint = Color.White)
                }
                IconButton(onClick = {
                    player.pause()
                    openInOtherPlayer(context, url)
                }) {
                    Icon(Icons.Filled.OpenInNew, contentDescription = "Άνοιγμα με άλλη εφαρμογή", tint = Color.White)
                }
            }
        }
    }
}

/** Through the system's downloader: goes on with the app closed, and shows its progress. */
private fun downloadVideo(context: Context, url: String) {
    val name = "sanebook_${System.currentTimeMillis()}.mp4"
    val started = runCatching {
        val request = DownloadManager.Request(Uri.parse(url))
            .addRequestHeader("User-Agent", DESKTOP_USER_AGENT)
            .setTitle(name)
            .setMimeType("video/mp4")
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "SaneBook/$name")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        context.getSystemService(DownloadManager::class.java).enqueue(request)
    }.isSuccess
    val message = if (started) "Η λήψη ξεκίνησε, στον φάκελο Download/SaneBook" else "Η λήψη δεν ξεκίνησε"
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

private fun openInOtherPlayer(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/mp4")
    context.startActivity(Intent.createChooser(intent, "Αναπαραγωγή με"))
}
