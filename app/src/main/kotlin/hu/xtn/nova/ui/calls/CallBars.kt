package hu.xtn.nova.ui.calls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.xtn.nova.R
import hu.xtn.nova.call.Call
import hu.xtn.nova.ui.LocalSession

/** Voice and video call. */
@Composable
fun CallButtons(chatId: Long) {
    val context = LocalContext.current
    val call by LocalSession.current.calls.current.collectAsStateWithLifecycle()
    IconButton({ CallActivity.dial(context, chatId, isVideo = false) }, enabled = call == null) {
        Icon(Icons.Outlined.Call, stringResource(R.string.voice_call))
    }
    IconButton({ CallActivity.dial(context, chatId, isVideo = true) }, enabled = call == null) {
        Icon(Icons.Outlined.Videocam, stringResource(R.string.video_call))
    }
}

/** Leads back to the call from everywhere in the app. */
@Composable
fun CurrentCallBar(call: Call) {
    val context = LocalContext.current
    val state by call.state.collectAsStateWithLifecycle()
    Surface(color = Color(0xFF16A34A), contentColor = Color.White) {
        Row(
            Modifier.fillMaxWidth().clickable { context.startActivity(CallActivity.show(context)) }.statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Call, null, Modifier.size(18.dp))
            Text(stringResource(R.string.back_to_call), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Text(statusOf(state), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Offers to join a call that others in the group have begun. */
@Composable
fun RunningCallBar(chatId: Long) {
    val calls = LocalSession.current.calls
    val context = LocalContext.current
    val running by calls.running.collectAsStateWithLifecycle()
    val current by calls.current.collectAsStateWithLifecycle()
    val call = running[chatId]?.takeIf { current == null } ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(if (call.isVideo) Icons.Outlined.Videocam else Icons.Outlined.Call, null, Modifier.size(20.dp))
            val people = call.memberIds.size
            Text(
                stringResource(R.string.group_call) + if (people > 0) "  ·  " + pluralStringResource(R.plurals.members, people, people) else "",
                Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
            )
            FilledTonalButton({ CallActivity.dial(context, chatId, call.isVideo) }) { Text(stringResource(R.string.join)) }
        }
    }
}
