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

@Serializable
data class Settings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Takes the colors from the wallpaper (Android 12 and later). */
    val useWallpaperColors: Boolean = false,
    val sendsReadReceipts: Boolean = true,
    val sendsTyping: Boolean = true,
    val sharesOnlineStatus: Boolean = true,
    val autoDownload: AutoDownload = AutoDownload.WIFI,
    val showsMessagePreviews: Boolean = true,
    /** Keeps a connection open in the background. Without it messages arrive only while the app is open. */
    val staysConnected: Boolean = true,
    val sendsWithEnter: Boolean = false,
)

class SettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val _settings = MutableStateFlow(
        preferences.getString(KEY, null)?.let { json.decodeFromString<Settings>(it) } ?: Settings(),
    )

    val settings: StateFlow<Settings> = _settings.asStateFlow()

    fun update(change: (Settings) -> Settings) {
        val updated = change(_settings.value)
        _settings.value = updated
        preferences.edit { putString(KEY, json.encodeToString(updated)) }
    }

    private companion object {
        const val KEY = "settings"
    }
}
