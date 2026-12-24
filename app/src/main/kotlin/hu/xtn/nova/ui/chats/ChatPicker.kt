package hu.xtn.nova.ui.chats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.xtn.nova.R
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.components.Avatar

/** Asks which chats something should be sent to. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatPicker(onPicked: (chatIds: List<Long>) -> Unit, onDismiss: () -> Unit, onlyGroups: Boolean = false) {
    val session = LocalSession.current
    val chats by remember { session.database.chats().observeSummaries() }.collectAsStateWithLifecycle(emptyList())
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(emptySet<Long>()) }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                query, { query = it }, Modifier.weight(1f), placeholder = { Text(stringResource(R.string.search)) }, singleLine = true,
            )
            Button({ onDismiss(); onPicked(picked.toList()) }, enabled = picked.isNotEmpty()) { Text(stringResource(R.string.send)) }
        }
        LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
            items(chats.filter { it.chat.isMember && (it.chat.isGroup || !onlyGroups) }, key = { it.chat.id }) { summary ->
                val title = summary.title()
                if (!title.contains(query, ignoreCase = true)) return@items
                val id = summary.chat.id
                val toggle = { picked = if (id in picked) picked - id else picked + id }
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = toggle).padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(title, summary.photo, size = 40.dp, isGroup = summary.chat.isGroup)
                    Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Checkbox(id in picked, { toggle() })
                }
            }
        }
    }
}
