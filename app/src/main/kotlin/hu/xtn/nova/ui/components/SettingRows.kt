package hu.xtn.nova.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import hu.xtn.nova.R

/** A row that opens or does something. [value] is its current state, if it has one. */
@Composable
fun SettingRow(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    value: String = "",
    color: Color = Color.Unspecified,
    trailing: @Composable () -> Unit = {},
) = Row(
    modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) Icon(icon, null, tint = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else color)
    Column(Modifier.weight(1f)) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
        if (value.isNotEmpty()) {
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    trailing()
}

@Composable
fun SwitchRow(label: String, isOn: Boolean, onChange: (Boolean) -> Unit, icon: ImageVector? = null, value: String = "") = SettingRow(
    label, Modifier.toggleable(isOn, role = Role.Switch, onValueChange = onChange), icon, value,
) { Switch(isOn, onCheckedChange = null) }

/** A page of settings under [title]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Scaffold(
    topBar = { TopAppBar(title = { Text(title) }, navigationIcon = { BackButton(onBack) }) },
) { padding ->
    Column(Modifier.verticalScroll(rememberScrollState()).padding(padding).padding(bottom = 24.dp), content = content)
}

/** Shows something that cannot be changed. */
@Composable
fun InfoRow(label: String, value: String) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, Modifier.weight(1f), textAlign = TextAlign.End)
}

/** A row that lets the user choose one of [options], which are named by [nameOf]. */
@Composable
fun <T> ChoiceRow(label: String, options: List<T>, selected: T, nameOf: @Composable (T) -> String, onSelect: (T) -> Unit, icon: ImageVector? = null) {
    var isOpen by remember { mutableStateOf(false) }
    SettingRow(label, Modifier.clickable { isOpen = true }, icon, nameOf(selected))
    if (isOpen) {
        AlertDialog(
            onDismissRequest = { isOpen = false },
            title = { Text(label) },
            text = {
                Column {
                    options.forEach { option ->
                        Row(
                            Modifier.fillMaxWidth().selectable(option == selected, role = Role.RadioButton) { isOpen = false; onSelect(option) }
                                .padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(option == selected, onClick = null)
                            Text(nameOf(option), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ isOpen = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
