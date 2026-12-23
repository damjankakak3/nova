package hu.xtn.nova.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.xtn.nova.R
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.components.InfoRow
import hu.xtn.nova.ui.components.SectionTitle
import hu.xtn.nova.ui.components.SettingsPage
import hu.xtn.nova.ui.people.PersonRow

/** With whom there are encrypted sessions, and whether their safety numbers have been compared. */
@Composable
fun EncryptionScreen(onBack: () -> Unit, onOpenSafetyNumber: (memberId: String) -> Unit) = SettingsPage(stringResource(R.string.encryption), onBack) {
    val keys = LocalSession.current.database.keys()
    val people by remember { keys.observeSecured() }.collectAsStateWithLifecycle(emptyList())
    val preKeys by remember { keys.observePreKeyCount() }.collectAsStateWithLifecycle(0)
    val groupKeys by remember { keys.observeGroupKeyCount() }.collectAsStateWithLifecycle(0)
    InfoRow(stringResource(R.string.one_time_keys), preKeys.toString())
    InfoRow(stringResource(R.string.group_keys), groupKeys.toString())
    SectionTitle(stringResource(R.string.safety_numbers))
    people.forEach { person ->
        PersonRow(
            person.contact, Modifier.clickable { onOpenSafetyNumber(person.contact.memberId) },
            detail = pluralStringResource(R.plurals.devices, person.devices, person.devices),
        ) { if (person.isVerified) Icon(Icons.Rounded.VerifiedUser, stringResource(R.string.verified), tint = MaterialTheme.colorScheme.tertiary) }
    }
}
