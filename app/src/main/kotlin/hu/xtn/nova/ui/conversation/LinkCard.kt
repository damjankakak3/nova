package hu.xtn.nova.ui.conversation

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import hu.xtn.nova.R
import hu.xtn.nova.protocol.chat.LinkPreview

/** What a link leads to. Videos and music play right here, but nothing of the site's player is loaded before that. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LinkCard(link: LinkPreview, onLongClick: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val hasPlayer = link.player.isNotEmpty()
    val ratio = if (link.ratio > 0) link.ratio.coerceIn(9 / 16f, 2f) else 16 / 9f
    var isPlaying by remember(link.player) { mutableStateOf(false) }
    Column(
        Modifier.padding(6.dp).width(if (ratio < 1) 218.dp else 288.dp).clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .combinedClickable(onLongClick = onLongClick) { runCatching { uriHandler.openUri(link.url) } },
    ) {
        if (isPlaying) {
            EmbeddedPlayer(link.player, isWide = ratio > 1, Modifier.aspectRatio(ratio))
        } else if (hasPlayer || link.imageUrl.isNotEmpty()) {
            Box(Modifier.aspectRatio(ratio), contentAlignment = Alignment.Center) {
                AsyncImage(link.imageUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if (hasPlayer) PlayButton { isPlaying = true }
            }
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Text(
                link.site.ifEmpty { link.url.substringAfter("://").substringBefore('/') },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            if (link.title.isNotEmpty()) Text(link.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (link.description.isNotEmpty()) {
                Text(link.description, style = MaterialTheme.typography.bodyMedium, maxLines = 6, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun PlayButton(onClick: () -> Unit) = Box(
    Modifier.size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
) {
    Icon(Icons.Rounded.PlayArrow, stringResource(R.string.play), Modifier.size(34.dp), Color.White)
}
