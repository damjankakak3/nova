package hu.xtn.nova.ui.components

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import hu.xtn.nova.R

/** Asks for a text, starting behind the [current] one. */
@Composable
fun TextDialog(
    label: String,
    confirm: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    current: String = "",
    placeholder: String = "",
    keyboard: KeyboardType = KeyboardType.Text,
    isSingleLine: Boolean = true,
    isValid: (String) -> Boolean = String::isNotBlank,
) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(current, TextRange(current.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            OutlinedTextField(
                field, { field = it }, Modifier.focusRequester(focus),
                label = { Text(label) },
                placeholder = { Text(placeholder) },
                isError = field.text.isNotBlank() && !isValid(field.text),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard),
                singleLine = isSingleLine,
            )
        },
        confirmButton = {
            TextButton({ onDismiss(); onConfirm(field.text) }, enabled = field.text != current && isValid(field.text)) { Text(confirm) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
