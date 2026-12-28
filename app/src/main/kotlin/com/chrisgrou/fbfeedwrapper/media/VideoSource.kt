package com.chrisgrou.fbfeedwrapper.media

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.dash.manifest.Representation
import org.json.JSONObject

/**
 * Where a video's data is, as Facebook's page has it for its own player (see
 * video_player.js): [manifest] with every size, picture and sound apart, and [file] with a
 * small one, both together. Either can be missing, not both.
 */
@OptIn(UnstableApi::class)
class VideoSource private constructor(val file: String?, val manifest: DashManifest?) {

    /** The largest picture there is in H.264, which every phone and app can play. */
    val bestPicture: String? get() = largest(C.TRACK_TYPE_VIDEO, "avc")

    val bestSound: String? get() = largest(C.TRACK_TYPE_AUDIO, "mp4a")

    private fun largest(type: Int, codec: String): String? = all(type)
        .filter { it.format.codecs?.startsWith(codec) == true }
        .maxByOrNull { it.format.bitrate }
        ?.address

    companion object {
        fun parse(json: String): VideoSource? = runCatching {
            val said = JSONObject(json)
            val file = said.optString("file").takeIf(::isFacebooks)
            val manifest = said.optString("manifest").takeIf { it.isNotBlank() }?.let(::readManifest)
            if (file == null && manifest == null) null else VideoSource(file, manifest)
        }.getOrNull()

        private fun readManifest(xml: String): DashManifest? = runCatching {
            DashManifestParser().parse(Uri.parse("https://m.facebook.com/"), xml.byteInputStream())
        }.getOrNull()?.takeIf { manifest ->
            // Played as it was given, with nowhere to ask for more of it.
            val pictures = manifest.all(C.TRACK_TYPE_VIDEO)
            !manifest.dynamic && pictures.isNotEmpty() &&
                (pictures + manifest.all(C.TRACK_TYPE_AUDIO)).all { isFacebooks(it.address) }
        }

        // It comes from a page: only ever its own files are fetched.
        private fun isFacebooks(url: String): Boolean = Uri.parse(url).let {
            it.scheme == "https" && it.host?.endsWith(".fbcdn.net") == true
        }

        private val Representation.address get() = baseUrls.first().url

        private fun DashManifest.all(type: Int): List<Representation> =
            (0 until periodCount).flatMap { getPeriod(it).adaptationSets }.filter { it.type == type }.flatMap { it.representations }
    }

    private fun all(type: Int) = manifest?.all(type).orEmpty()
}
