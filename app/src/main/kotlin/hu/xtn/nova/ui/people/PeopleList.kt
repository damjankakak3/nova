package hu.xtn.nova.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import hu.xtn.nova.R
import hu.xtn.nova.data.Contact
import hu.xtn.nova.media.ViberPhoto
import hu.xtn.nova.ui.components.Avatar

fun List<Contact>.matching(query: String): List<Contact> =
    filter { it.displayName.contains(query, ignoreCase = true) || it.phone.contains(query) }

@Composable
fun PersonRow(contact: Contact, modifier: Modifier = Modifier, detail: String = "", trailing: @Composable () -> Unit = {}) = Row(
    modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(14.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val name = contact.displayName.ifEmpty { stringResource(R.string.unknown_person) }
    Avatar(name, contact.photoId.ifEmpty { null }?.let(::ViberPhoto), size = 44.dp)
    Column(Modifier.weight(1f)) {
        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail.isNotEmpty()) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    trailing()
}

/** Lets the user choose several people. */
@Composable
fun PeoplePicker(people: List<Contact>, picked: Set<String>, onToggle: (memberId: String) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier, contentPadding = PaddingValues(vertical = 8.dp)) {
        items(people, key = { it.memberId }) { contact ->
            PersonRow(contact, Modifier.clickable { onToggle(contact.memberId) }, contact.phone) {
                Checkbox(contact.memberId in picked, { onToggle(contact.memberId) })
            }
        }
    }
}

/** A text field without a frame for the top of a screen. */
@Composable
fun SearchField(query: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) = TextField(
    query,
    onChange,
    modifier.fillMaxWidth(),
    placeholder = { Text(stringResource(R.string.search)) },
    leadingIcon = { Icon(Icons.Rounded.Search, null) },
    trailingIcon = {
        if (query.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) }
    },
    singleLine = true,
    shape = MaterialTheme.shapes.extraLarge,
    colors = TextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
    ),
)
