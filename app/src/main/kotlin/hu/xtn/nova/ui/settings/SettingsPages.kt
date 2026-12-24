package hu.xtn.nova.ui.settings

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE
import android.provider.Settings.EXTRA_CHANNEL_ID
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardReturn
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DensityMedium
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.RingVolume
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.xtn.nova.R
import hu.xtn.nova.container
import hu.xtn.nova.data.AppLock
import hu.xtn.nova.data.AutoDownload
import hu.xtn.nova.data.BubbleSpacing
import hu.xtn.nova.data.MediaQuality
import hu.xtn.nova.data.Settings
import hu.xtn.nova.data.TextSize
import hu.xtn.nova.data.ThemeMode
import hu.xtn.nova.notification.Notifications
import hu.xtn.nova.ui.components.ChoiceRow
import hu.xtn.nova.ui.components.SettingRow
import hu.xtn.nova.ui.components.SettingsPage
import hu.xtn.nova.ui.components.SwitchRow

@Composable
private fun rememberSettings(): Pair<Settings, ((Settings) -> Settings) -> Unit> {
    val store = LocalContext.current.container.settings
    val settings by store.settings.collectAsStateWithLifecycle()
    return settings to store::update
}

@Composable
fun AppearanceScreen(onBack: () -> Unit) = SettingsPage(stringResource(R.string.appearance), onBack) {
    val (settings, change) = rememberSettings()
    Sample(settings)
    ChoiceRow(
        stringResource(R.string.theme), ThemeMode.entries, settings.theme, { stringResource(it.label) },
        { theme -> change { it.copy(theme = theme) } }, Icons.Outlined.Contrast,
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) SwitchRow(
        stringResource(R.string.wallpaper_colors), settings.useWallpaperColors,
        { isOn -> change { it.copy(useWallpaperColors = isOn) } }, Icons.Outlined.Palette,
    )
    ChoiceRow(
        stringResource(R.string.text_size), TextSize.entries, settings.textSize, { stringResource(it.label) },
        { size -> change { it.copy(textSize = size) } }, Icons.Outlined.FormatSize,
    )
    ChoiceRow(
        stringResource(R.string.bubble_spacing), BubbleSpacing.entries, settings.bubbleSpacing, { stringResource(it.label) },
        { spacing -> change { it.copy(bubbleSpacing = spacing) } }, Icons.Outlined.DensityMedium,
    )
}

/** Two messages that look as they will in a conversation. */
@Composable
private fun Sample(settings: Settings) = ScaledText(settings.textSize) {
    @Composable
    fun Bubble(text: String, isOwn: Boolean) = Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = settings.bubbleSpacing.between.dp),
        if (isOwn) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (isOwn) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        ) { Text(text, Modifier.padding(horizontal = 12.dp, vertical = settings.bubbleSpacing.inside.dp)) }
    }
    Bubble(stringResource(R.string.sample_question), isOwn = false)
    Bubble(stringResource(R.string.sample_answer), isOwn = true)
}

@Composable
fun PrivacyScreen(onBack: () -> Unit) = SettingsPage(stringResource(R.string.privacy), onBack) {
    val (settings, change) = rememberSettings()
    val context = LocalContext.current
    SwitchRow(
        stringResource(R.string.read_receipts), settings.sendsReadReceipts,
        { isOn -> change { it.copy(sendsReadReceipts = isOn) } }, Icons.Outlined.DoneAll,
    )
    SwitchRow(
        stringResource(R.string.typing_status), settings.sendsTyping,
        { isOn -> change { it.copy(sendsTyping = isOn) } }, Icons.Outlined.Keyboard,
    )
    SwitchRow(
        stringResource(R.string.invisible_mode), settings.isInvisible,
        { isOn -> change { it.copy(isInvisible = isOn) } }, Icons.Outlined.PersonOff,
        value = if (settings.isInvisible == settings.isInvisibleOnServer) "" else stringResource(R.string.waiting_for_server),
    )
    SwitchRow(
        stringResource(R.string.link_previews), settings.showsLinkPreviews,
        { isOn -> change { it.copy(showsLinkPreviews = isOn) } }, Icons.Outlined.Link,
    )
    SwitchRow(
        stringResource(R.string.keep_deleted), settings.keepsDeletedMessages,
        { isOn -> change { it.copy(keepsDeletedMessages = isOn) } }, Icons.Outlined.DeleteSweep,
    )
    SwitchRow(
        stringResource(R.string.hide_address), settings.hidesAddressInCalls,
        { isOn -> change { it.copy(hidesAddressInCalls = isOn) } }, Icons.Outlined.Shield,
    )
    if (context.getSystemService(KeyguardManager::class.java).isDeviceSecure) ChoiceRow(
        stringResource(R.string.app_lock), AppLock.entries, settings.lock, { stringResource(it.label) },
        { lock -> change { it.copy(lock = lock) } }, Icons.Outlined.Lock,
    ) else SettingRow(stringResource(R.string.app_lock), icon = Icons.Outlined.Lock, value = stringResource(R.string.needs_screen_lock))
    SwitchRow(
        stringResource(R.string.hide_content), settings.hidesContent,
        { isOn -> change { it.copy(hidesContent = isOn) } }, Icons.Outlined.VisibilityOff,
    )
}

@Composable
fun ChatSettingsScreen(onBack: () -> Unit) = SettingsPage(stringResource(R.string.tab_chats), onBack) {
    val (settings, change) = rememberSettings()
    SwitchRow(
        stringResource(R.string.send_with_enter), settings.sendsWithEnter,
        { isOn -> change { it.copy(sendsWithEnter = isOn) } }, Icons.AutoMirrored.Outlined.KeyboardReturn,
    )
    ChoiceRow(
        stringResource(R.string.media_quality), MediaQuality.entries, settings.mediaQuality, { stringResource(it.label) },
        { quality -> change { it.copy(mediaQuality = quality) } }, Icons.Outlined.HighQuality,
    )
    ChoiceRow(
        stringResource(R.string.download_photos), AutoDownload.entries, settings.autoDownload, { stringResource(it.label) },
        { choice -> change { it.copy(autoDownload = choice) } }, Icons.Outlined.Download,
    )
    ChoiceRow(
        stringResource(R.string.download_videos), AutoDownload.entries, settings.autoDownloadLarge, { stringResource(it.label) },
        { choice -> change { it.copy(autoDownloadLarge = choice) } }, Icons.Outlined.VideoFile,
    )
}

@Composable
fun NotificationSettingsScreen(onBack: () -> Unit) = SettingsPage(stringResource(R.string.notifications), onBack) {
    val (settings, change) = rememberSettings()
    val context = LocalContext.current
    fun openChannel(id: String) = context.startActivity(
        Intent(ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, context.packageName).putExtra(EXTRA_CHANNEL_ID, id),
    )
    SwitchRow(
        stringResource(R.string.notification_previews), settings.showsMessagePreviews,
        { isOn -> change { it.copy(showsMessagePreviews = isOn) } }, Icons.Outlined.Preview,
    )
    SettingRow(
        stringResource(R.string.message_sound), Modifier.clickable { openChannel(Notifications.MESSAGES) }, Icons.Outlined.Notifications,
    )
    SettingRow(stringResource(R.string.call_notifications), Modifier.clickable { openChannel(Notifications.CALLS) }, Icons.Outlined.RingVolume)
    SettingRow(
        stringResource(R.string.all_notifications),
        Modifier.clickable { context.startActivity(Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, context.packageName)) },
        Icons.Outlined.Notifications,
    )
}

private val ThemeMode.label: Int
    get() = when (this) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    }

private val TextSize.label: Int
    get() = when (this) {
        TextSize.SMALL -> R.string.small
        TextSize.NORMAL -> R.string.normal
        TextSize.LARGE -> R.string.large
        TextSize.LARGEST -> R.string.largest
    }

private val BubbleSpacing.label: Int
    get() = when (this) {
        BubbleSpacing.COMPACT -> R.string.compact
        BubbleSpacing.NORMAL -> R.string.normal
        BubbleSpacing.ROOMY -> R.string.roomy
    }

private val MediaQuality.label: Int
    get() = when (this) {
        MediaQuality.SMALL -> R.string.quality_small
        MediaQuality.NORMAL -> R.string.normal
        MediaQuality.HIGH -> R.string.quality_high
    }

private val AutoDownload.label: Int
    get() = when (this) {
        AutoDownload.ALWAYS -> R.string.always
        AutoDownload.WIFI -> R.string.on_wifi
        AutoDownload.NEVER -> R.string.never
    }

private val AppLock.label: Int
    get() = when (this) {
        AppLock.OFF -> R.string.off
        AppLock.AT_ONCE -> R.string.lock_at_once
        AppLock.MINUTE -> R.string.lock_minute
        AppLock.FIVE_MINUTES -> R.string.lock_five_minutes
    }
