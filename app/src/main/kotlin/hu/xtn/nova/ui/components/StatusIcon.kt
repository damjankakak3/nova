package hu.xtn.nova.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import hu.xtn.nova.R
import hu.xtn.nova.data.MessageStatus

/** How far an own message has got. Read messages have the accent color. */
@Composable
fun StatusIcon(status: MessageStatus, color: Color, modifier: Modifier = Modifier) {
    val (icon, label) = when (status) {
        MessageStatus.RECEIVED -> return
        MessageStatus.QUEUED -> Icons.Rounded.Schedule to R.string.status_queued
        MessageStatus.SENT -> Icons.Rounded.Done to R.string.status_sent
        MessageStatus.DELIVERED -> Icons.Rounded.DoneAll to R.string.status_delivered
        MessageStatus.READ -> Icons.Rounded.DoneAll to R.string.status_read
        MessageStatus.FAILED -> Icons.Rounded.ErrorOutline to R.string.status_failed
    }
    val tint = when (status) {
        MessageStatus.READ -> MaterialTheme.colorScheme.tertiary
        MessageStatus.FAILED -> MaterialTheme.colorScheme.error
        else -> color
    }
    Icon(icon, stringResource(label), modifier.size(16.dp), tint)
}
