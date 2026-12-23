package hu.xtn.nova.ui.info

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.xtn.nova.R
import hu.xtn.nova.protocol.e2e.safetyNumber
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.components.BackButton
import hu.xtn.nova.ui.components.SwitchRow
import kotlinx.coroutines.launch

/** Lets two people check that nobody sits between them: both see the same number. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SafetyNumberScreen(memberId: String, onBack: () -> Unit) {
    val session = LocalSession.current
    val scope = rememberCoroutineScope()
    val keys = session.database.keys()
    val identity by remember(memberId) { keys.observeIdentity(memberId) }.collectAsStateWithLifecycle(null)
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.safety_number)) }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val peer = identity
            if (peer == null) {
                Text(stringResource(R.string.no_safety_number), color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            val number = remember(peer) { safetyNumber(session.account.keys.identity, peer.identityKey) }
            Text(
                number.split('-').chunked(3).joinToString("\n") { it.joinToString("  ") },
                style = MaterialTheme.typography.headlineMedium,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
            )
            SwitchRow(stringResource(R.string.verified), peer.isVerified, { scope.launch { keys.setVerified(memberId, it) } })
        }
    }
}
