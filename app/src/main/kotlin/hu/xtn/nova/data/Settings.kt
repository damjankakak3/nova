package hu.xtn.nova.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class AutoDownload { ALWAYS, WIFI, NEVER }
enum class TextSize(val scale: Float) { SMALL(0.9f), NORMAL(1f), LARGE(1.15f), LARGEST(1.3f) }

/** The space inside and between the bubbles of a conversation, in dp. */
enum class BubbleSpacing(val inside: Int, val between: Int) { COMPACT(4, 1), NORMAL(7, 2), ROOMY(10, 5) }

/** How large photos and videos are when they are sent. The sides are the longer one of photos and the shorter one of videos. */
enum class MediaQuality(val photoSide: Int, val videoSide: Int, val videoBitrate: Long) {
    SMALL(1280, 480, 1_200_000), NORMAL(2048, 720, 2_500_000), HIGH(4096, 1080, 8_000_000)
}

/** How long after leaving the app it asks for the fingerprint or PIN again. */
enum class AppLock(val afterMs: Long) { OFF(0), AT_ONCE(0), MINUTE(60_000), FIVE_MINUTES(300_000) }

@Serializable
data class Settings(
    /** Off means that the user wants to stay offline. */
    val isConnected: Boolean = true,
    /** The server to use, or empty for any that answers. */
    val server: String = "",

    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Takes the colors from the wallpaper (Android 12 and later). */
    val useWallpaperColors: Boolean = false,
    val textSize: TextSize = TextSize.NORMAL,
    val bubbleSpacing: BubbleSpacing = BubbleSpacing.NORMAL,

    val sendsReadReceipts: Boolean = true,
    val sendsTyping: Boolean = true,
    /** Hides from others when this account is online. */
    val isInvisible: Boolean = false,
    /** What the server knows of [isInvisible]. */
    val isInvisibleOnServer: Boolean = false,
    /** Asks well-known sites what the links in messages lead to. */
    val showsLinkPreviews: Boolean = true,
    /** Shows messages that their senders have deleted for everyone. */
    val keepsDeletedMessages: Boolean = false,
    /** Routes calls through Viber's servers, so that the other person does not learn this phone's address. */
    val hidesAddressInCalls: Boolean = false,
    val lock: AppLock = AppLock.OFF,
    /** Keeps the app out of screenshots and the list of recent apps. */
    val hidesContent: Boolean = false,

    /** For photos, GIFs, voice and video messages. */
    val autoDownload: AutoDownload = AutoDownload.WIFI,
    /** For videos and files. */
    val autoDownloadLarge: AutoDownload = AutoDownload.NEVER,
    val mediaQuality: MediaQuality = MediaQuality.NORMAL,
    val sendsWithEnter: Boolean = false,

    val showsMessagePreviews: Boolean = true,
    /** Keeps a connection open in the background. Without it messages arrive only while the app is open. */
    val staysConnected: Boolean = true,
)

class SettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val _settings = MutableStateFlow(
        preferences.getString(KEY, null)?.let { json.decodeFromString<Settings>(it) } ?: Settings(),
    )

    val settings: StateFlow<Settings> = _settings.asStateFlow()

    fun encode(): ByteArray = json.encodeToString(settings.value).toByteArray()

    fun restore(encoded: ByteArray) = update { json.decodeFromString(String(encoded)) }

    @Synchronized
    fun update(change: (Settings) -> Settings) {
        val updated = change(_settings.value)
        _settings.value = updated
        preferences.edit { putString(KEY, json.encodeToString(updated)) }
    }

    private companion object {
        const val KEY = "settings"
    }
}
