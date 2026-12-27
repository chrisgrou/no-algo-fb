package com.chrisgrou.sanebook.settings

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** Shares text as a file, which has no practical size limit, unlike the clipboard. */
fun shareTextFile(context: Context, name: String, text: String) {
    val dir = File(context.cacheDir, "debug").apply { mkdirs() }
    val file = File(dir, "${name}_${System.currentTimeMillis()}.txt")
    file.writeText(text)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Αποστολή διαγνωστικών").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
