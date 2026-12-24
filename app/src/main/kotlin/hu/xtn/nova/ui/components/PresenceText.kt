package hu.xtn.nova.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import hu.xtn.nova.R
import hu.xtn.nova.protocol.contact.Presence

/** Null while nothing is known. */
@Composable
fun presenceText(presence: Presence?): String? {
    val lastOnline = presence?.lastOnlineMs
    return when {
        presence?.isOnline == true -> stringResource(R.string.online)
        lastOnline != null -> stringResource(R.string.last_online, formatListTime(LocalContext.current, lastOnline))
        presence?.isHidden == true -> stringResource(R.string.online_status_off)
        else -> null
    }
}
