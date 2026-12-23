package com.kc.board.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * One line of text with a limit on its length. Letters a keyboard has not turned into characters yet (pinyin on the iPhone)
 * stand in the field as well; cutting them short would break the word, so [limit] waits until the word is done. Whoever
 * keeps [value] applies it once more.
 */
@Composable
internal fun ShortTextField(
    value: String,
    onValueChange: (String) -> Unit,
    limit: (String) -> String,
    label: String,
    placeholder: String? = null,
    error: String = "",
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    var typed by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    // The words are the caller's, who may have changed them; the cursor and the unfinished word are this field's.
    val shown = if (typed.text == value) typed else TextFieldValue(value, TextRange(value.length))
    OutlinedTextField(
        shown,
        { now ->
            typed = shortened(now, limit)
            onValueChange(typed.text)
        },
        Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(label) }, placeholder = placeholder?.let { { Text(it) } }, trailingIcon = trailingIcon,
        isError = error.isNotEmpty(), supportingText = if (error.isEmpty()) null else ({ Text(error) }),
    )
}

internal fun shortened(now: TextFieldValue, limit: (String) -> String): TextFieldValue {
    if (now.composition != null) return now
    val text = limit(now.text)
    return if (text == now.text) now else TextFieldValue(text, TextRange(minOf(now.selection.end, text.length)))
}
