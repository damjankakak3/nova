package hu.xtn.nova.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlin.math.absoluteValue

/** A person's or group's photo over their initials, which stay visible while it loads or when there is none. */
@Composable
fun Avatar(name: String, photo: Any?, modifier: Modifier = Modifier, size: Dp = 48.dp, isGroup: Boolean = false) {
    Box(
        modifier.size(size).clip(CircleShape).background(avatarColor(name)),
        contentAlignment = Alignment.Center,
    ) {
        val initials = initials(name)
        if (initials.isEmpty()) {
            Icon(if (isGroup) Icons.Rounded.Group else Icons.Rounded.Person, null, Modifier.size(size * 0.5f), Color.White)
        } else {
            Text(initials, color = Color.White, style = MaterialTheme.typography.titleMedium, fontSize = (size.value * 0.36f).sp)
        }
        if (photo != null) {
            AsyncImage(photo, contentDescription = null, Modifier.size(size), contentScale = ContentScale.Crop)
        }
    }
}

internal fun avatarColor(name: String) = Color.hsl((name.hashCode().absoluteValue % 360).toFloat(), saturation = 0.28f, lightness = 0.45f)

internal fun initials(name: String): String = name.split(' ')
    .mapNotNull { word -> word.firstOrNull(Char::isLetter)?.uppercaseChar() }
    .let { if (it.size > 2) listOf(it.first(), it.last()) else it }
    .joinToString("")
