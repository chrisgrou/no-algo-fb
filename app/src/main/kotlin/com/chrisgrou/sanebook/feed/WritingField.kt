package com.chrisgrou.sanebook.feed

import android.annotation.SuppressLint
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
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

// As much as its place allows; beyond that it scrolls inside.
private const val MOST_LINES = 14

private class NameSpan(color: Int) : ForegroundColorSpan(color)

/** Tells where its cursor is. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
private class CaretEditText(context: Context) : EditText(context) {
    var onCaret: ((Int) -> Unit)? = null

    override fun onSelectionChanged(start: Int, end: Int) {
        super.onSelectionChanged(start, end)
        // Called by the constructor of what this is made from, before there is any.
        onCaret?.invoke(end)
    }
}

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
    /** Whether the keyboard is up. */
    keyboard: Boolean,
    modifier: Modifier = Modifier,
    /** For a [text] set from outside: where the cursor goes, the end if null. */
    caret: Int? = null,
    onCaret: (Int) -> Unit = {},
    /** Picked names, shown in the colour of links. */
    names: List<IntRange> = emptyList(),
) {
    val changed by rememberUpdatedState(onText)
    val moved by rememberUpdatedState(onCaret)
    var field by remember { mutableStateOf<EditText?>(null) }
    val colors = MaterialTheme.colorScheme
    val size = MaterialTheme.typography.bodyMedium.fontSize.value

    AndroidView(
        factory = { context ->
            CaretEditText(context).apply {
                background = null
                setPadding(0, 0, 0, 0)
                minHeight = 0
                gravity = Gravity.TOP or Gravity.START
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
                maxLines = MOST_LINES
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: Editable?) = changed(s?.toString().orEmpty())
                })
                this.onCaret = { moved(it) }
                field = this
            }
        },
        update = { view ->
            // Only what comes from elsewhere: setting back what was just typed would move
            // the cursor and break the keyboard's suggestions.
            if (view.text.toString() != text) {
                view.setText(text)
                view.setSelection((caret ?: text.length).coerceIn(0, text.length))
            }
            view.text.getSpans(0, view.text.length, NameSpan::class.java).forEach { view.text.removeSpan(it) }
            names.filter { it.last < view.text.length }.forEach {
                view.text.setSpan(NameSpan(colors.primary.toArgb()), it.first, it.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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
    // Going back only puts the keyboard away; the cursor would go on blinking.
    var wasUp by remember { mutableStateOf(false) }
    LaunchedEffect(keyboard) {
        if (wasUp && !keyboard) field?.clearFocus()
        wasUp = keyboard
    }
    LaunchedEffect(focusRequest, field) {
        val view = field ?: return@LaunchedEffect
        if (focusRequest == 0) return@LaunchedEffect
        view.requestFocus()
        // Not before the field is in its window.
        view.post { view.context.getSystemService(InputMethodManager::class.java).showSoftInput(view, 0) }
    }
}
