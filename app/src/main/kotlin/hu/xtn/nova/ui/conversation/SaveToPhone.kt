package hu.xtn.nova.ui.conversation

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Older versions of Android would need a permission for all files. */
@get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.Q)
val CanSaveToPhone: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

/** Copies [file] to where other apps look for such files: photos, videos, music or downloads. */
@RequiresApi(Build.VERSION_CODES.Q)
suspend fun Context.saveToPhone(file: File, name: String): Boolean = withContext(Dispatchers.IO) {
    val type = mimeType(name).takeIf { it != "*/*" } ?: mimeType(file.name)
    val (collection, directory) = when (type.substringBefore('/')) {
        "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
        "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
        "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC
        else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
    }
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name.ifEmpty { file.name })
        if (type != "*/*") put(MediaStore.MediaColumns.MIME_TYPE, type)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "$directory/Nova")
    }
    try {
        val target = contentResolver.insert(collection, values) ?: return@withContext false
        contentResolver.openOutputStream(target)?.use { output -> file.inputStream().use { it.copyTo(output) } } != null
    } catch (_: IOException) {
        false
    }
}
