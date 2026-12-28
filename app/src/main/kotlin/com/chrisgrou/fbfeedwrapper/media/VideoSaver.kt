package com.chrisgrou.fbfeedwrapper.media

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.WebSettings
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Saves a video into the gallery (Movies/SaneBook). Facebook keeps the good sizes as two
 * files, picture and sound, which are fetched and put together here; if that fails, the
 * small one that has both.
 */
object VideoSaver {

    private val client = OkHttpClient()

    /** How it went: where it is, and whether it is the [small] one. */
    class Saved(val uri: Uri, val small: Boolean)

    suspend fun save(context: Context, source: VideoSource, onProgress: (Int) -> Unit): Result<Saved> =
        withContext(Dispatchers.IO) {
            val folder = File(context.cacheDir, "video_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                val whole = source.bestPicture?.let { picture ->
                    attempt { join(context, folder, picture, source.bestSound, onProgress) }
                }
                val ready = whole?.getOrNull()
                attempt {
                    val file = ready ?: File(folder, "small.mp4").also { small ->
                        val url = source.file ?: throw whole?.exceptionOrNull() ?: IllegalStateException("No video")
                        fetch(context, listOf(url to small), onProgress)
                    }
                    Saved(toGallery(context, file), small = ready == null)
                }
            } finally {
                folder.deleteRecursively()
            }
        }

    private inline fun <T> attempt(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun join(
        context: Context,
        folder: File,
        picture: String,
        sound: String?,
        onProgress: (Int) -> Unit,
    ): File {
        val files = listOfNotNull(picture, sound).mapIndexed { i, url -> url to File(folder, "part$i.mp4") }
        fetch(context, files, onProgress)
        return File(folder, "whole.mp4").also { mux(files.map { it.second }, it) }
    }

    private suspend fun fetch(context: Context, files: List<Pair<String, File>>, onProgress: (Int) -> Unit) =
        withContext(Dispatchers.IO) {
            val agent = WebSettings.getDefaultUserAgent(context)
            val buffer = ByteArray(64 * 1024)
            files.forEachIndexed { i, (url, file) ->
                // The sound, if apart, is small.
                val (from, share) = if (files.size == 1) 0 to 100 else if (i == 0) 0 to 90 else 90 to 10
                var told = -1
                client.newCall(Request.Builder().url(url).header("User-Agent", agent).build()).execute().use { response ->
                    if (!response.isSuccessful) error("HTTP ${response.code}")
                    val body = response.body ?: error("Empty response body")
                    val total = body.contentLength()
                    var done = 0L
                    file.outputStream().use { out ->
                        val input = body.byteStream()
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            done += read
                            val percent = if (total > 0) from + (done * share / total).toInt() else from
                            if (percent != told) {
                                told = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
        }

    /** One track from each of [parts], as they are, in the order they are to be played. */
    private fun mux(parts: List<File>, into: File) {
        val muxer = MediaMuxer(into.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val extractors = parts.map { MediaExtractor() }
        try {
            var largest = 1 shl 20
            val tracks = extractors.mapIndexed { i, extractor ->
                extractor.setDataSource(parts[i].path)
                val track = (0 until extractor.trackCount).first {
                    val mime = extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty()
                    mime.startsWith(if (i == 0) "video/" else "audio/")
                }
                extractor.selectTrack(track)
                val format = extractor.getTrackFormat(track)
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    largest = maxOf(largest, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
                if (i == 0 && format.containsKey(MediaFormat.KEY_ROTATION)) {
                    muxer.setOrientationHint(format.getInteger(MediaFormat.KEY_ROTATION))
                }
                muxer.addTrack(format)
            }
            muxer.start()
            val buffer = ByteBuffer.allocateDirect(largest)
            val info = MediaCodec.BufferInfo()
            while (true) {
                // sampleTime is -1 at the end.
                val next = extractors.indices.filter { extractors[it].sampleTime >= 0 }
                    .minByOrNull { extractors[it].sampleTime } ?: break
                val extractor = extractors[next]
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val key = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                info.set(0, size, extractor.sampleTime, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(tracks[next], buffer, info)
                extractor.advance()
            }
            muxer.stop()
        } finally {
            extractors.forEach { it.release() }
            muxer.release()
        }
    }

    private fun toGallery(context: Context, file: File): Uri {
        val resolver = context.contentResolver
        val scoped = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "sanebook_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (scoped) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SaneBook")
                // Out of sight until all of it is there.
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore.insert returned null")
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: error("Could not open output stream for $uri")
            if (scoped) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            }
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }
}
