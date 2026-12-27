package com.chrisgrou.sanebook.feed

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView

private const val MOST_LINES = 5

/**
 * Where comments are written: Android's own field and not Compose's, which on touch knows
 * nothing of a double tap to select a word. [focusRequest] going up asks for the keyboard.
 */
@Composable
fun WritingField(
    text: String,
    onText: (String) -> Unit,
    hint: String,
    enabled: Boolean,
    focusRequest: Int,
    modifier: Modifier = Modifier,
) {
    val changed by rememberUpdatedState(onText)
    var field by remember { mutableStateOf<EditText?>(null) }
    val colors = MaterialTheme.colorScheme
    val size = MaterialTheme.typography.bodyMedium.fontSize.value

    AndroidView(
        factory = { context ->
            EditText(context).apply {
                background = null
                setPadding(0, 0, 0, 0)
                minHeight = 0
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
                maxLines = MOST_LINES
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: Editable?) = changed(s?.toString().orEmpty())
                })
                field = this
            }
        },
        update = { view ->
            // Only what comes from elsewhere: setting back what was just typed would move
            // the cursor and break the keyboard's suggestions.
            if (view.text.toString() != text) {
                view.setText(text)
                view.setSelection(text.length)
            }
            view.hint = hint
            view.isEnabled = enabled
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            view.setTextColor(colors.onSurface.toArgb())
            view.setHintTextColor(colors.onSurfaceVariant.toArgb())
            view.highlightColor = colors.primary.copy(alpha = 0.35f).toArgb()
            listOf(view.textCursorDrawable, view.textSelectHandle, view.textSelectHandleLeft, view.textSelectHandleRight)
                .forEach { it?.setTint(colors.primary.toArgb()) }
        },
        modifier = modifier,
    )
    LaunchedEffect(focusRequest, field) {
        val view = field ?: return@LaunchedEffect
        if (focusRequest == 0) return@LaunchedEffect
        view.requestFocus()
        // Not before the field is in its window.
        view.post { view.context.getSystemService(InputMethodManager::class.java).showSoftInput(view, 0) }
    }
}
