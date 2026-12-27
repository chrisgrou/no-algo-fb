package com.chrisgrou.sanebook.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.WebSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Saves a photo into the device's own gallery (Pictures/SaneBook, via MediaStore). */
object PhotoSaver {

    private val client = OkHttpClient()

    suspend fun saveImage(context: Context, url: String): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val cookie = CookieManager.getInstance().getCookie(url)
            val requestBuilder = Request.Builder()
                .url(url)
                .header("Referer", "https://www.facebook.com/")
                // Matches the actual WebView's own default UA rather than OkHttp's —
                // some CDNs 403 a request whose User-Agent looks unlike a real browser,
                // and this request otherwise looks exactly like that: a bare OkHttp
                // client with none of the headers a real page load would carry.
                .header("User-Agent", WebSettings.getDefaultUserAgent(context))
            if (!cookie.isNullOrEmpty()) requestBuilder.header("Cookie", cookie)

            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) error("HTTP ${response.code}")
                val body = response.body ?: error("Empty response body")
                val mimeType = body.contentType()?.let { "${it.type}/${it.subtype}" } ?: "image/jpeg"
                writeToMediaStore(context, mimeType) { out -> body.byteStream().copyTo(out) }
            }
        }
    }

    private fun writeToMediaStore(context: Context, mimeType: String, writeBody: (java.io.OutputStream) -> Unit): Uri {
        val extension = when {
            mimeType.contains("png") -> "png"
            mimeType.contains("webp") -> "webp"
            mimeType.contains("gif") -> "gif"
            else -> "jpg"
        }
        val fileName = "sanebook_${System.currentTimeMillis()}.$extension"

        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/SaneBook")
            // "Not ready yet", so a half-written file never shows up in the gallery.
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore.insert returned null")

        resolver.openOutputStream(uri)?.use(writeBody) ?: error("Could not open output stream for $uri")

        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)

        return uri
    }
}
