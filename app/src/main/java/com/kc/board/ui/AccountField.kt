package com.kc.board.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One text field with inline error, masked + show/hide toggle when [secret]. */
@Composable
internal fun AccountField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    hint: String? = null,
    secret: Boolean = false,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onDone: () -> Unit = {},
) {
    val p = KBoardColors
    val focus = LocalFocusManager.current
    var shown by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        supportingText = (error ?: hint)?.let { text ->
            { Text(text, color = if (error != null) p.error else p.mutedInk) }
        },
        visualTransformation = if (secret && !shown) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (secret) KeyboardType.Password else keyboardType,
            imeAction = imeAction,
            autoCorrectEnabled = false,
        ),
        keyboardActions = KeyboardActions(
            onNext = { focus.moveFocus(FocusDirection.Down) },
            onDone = { focus.clearFocus(); onDone() },
        ),
        trailingIcon = if (secret) {
            {
                TextButton(onClick = { shown = !shown }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (shown) "隐藏" else "显示", color = p.jade, fontSize = 13.sp)
                }
            }
        } else null,
    )
}

@Composable
internal fun AccountRow(title: String, subtitle: String? = null, destructive: Boolean = false, onClick: () -> Unit) {
    val p = KBoardColors
    Column(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, color = if (destructive) p.error else p.ink, fontSize = 15.sp)
        if (subtitle != null) Text(subtitle, color = p.mutedInk, fontSize = 13.sp)
    }
}
