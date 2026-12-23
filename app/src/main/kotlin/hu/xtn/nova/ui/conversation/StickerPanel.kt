package hu.xtn.nova.ui.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import hu.xtn.nova.R
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.StickerPacks
import hu.xtn.nova.protocol.chat.stickerUrl

/** Offers the [recent] stickers of this account and Viber's free packs. */
@Composable
fun StickerPanel(recent: List<MessageContent.Sticker>, onPick: (MessageContent.Sticker) -> Unit) = Column(Modifier.fillMaxWidth().height(300.dp)) {
    var page by rememberSaveable { mutableIntStateOf(if (recent.isEmpty()) 1 else 0) }
    ScrollableTabRow(page, containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface, edgePadding = 8.dp) {
        Tab(page == 0, { page = 0 }) { Icon(Icons.Outlined.Schedule, stringResource(R.string.recent), Modifier.padding(12.dp).size(28.dp)) }
        StickerPacks.forEachIndexed { index, pack ->
            Tab(page == index + 1, { page = index + 1 }) {
                AsyncImage(stickerUrl(pack.stickers.first()), pack.name, Modifier.padding(8.dp).size(36.dp))
            }
        }
    }
    LazyVerticalGrid(GridCells.Adaptive(76.dp), Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        items(if (page == 0) recent else StickerPacks[page - 1].stickers) { sticker ->
            AsyncImage(
                stickerUrl(sticker), stringResource(R.string.sticker),
                Modifier.clip(MaterialTheme.shapes.medium).clickable { onPick(sticker) }.padding(6.dp).aspectRatio(1f),
            )
        }
    }
}
