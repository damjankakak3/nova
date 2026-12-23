package hu.xtn.nova.media

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import hu.xtn.nova.data.NovaDatabase
import java.io.File
import java.util.UUID

/** Where the files of messages are. The database refers to them by name. */
class MediaFiles(private val context: Context) {
    private val directory = File(context.filesDir, "media").apply { mkdirs() }
    private val photos = File(context.cacheDir, "photos").apply { mkdirs() }

    fun newName(extension: String): String = UUID.randomUUID().toString() + extension.ifEmpty { "bin" }.let { ".$it" }

    operator fun get(name: String): File = File(directory, name)

    fun find(name: String?): File? = name?.let(::get)?.takeIf(File::exists)

    fun photo(id: String): File = File(photos, id.replace(Regex("[^A-Za-z0-9-]"), "_"))

    /** A file for something that is needed only for a moment. */
    fun scratch(): File = File.createTempFile("nova", null, context.cacheDir)

    /** An address under which another app may read the file, which it gets to see as [displayName]. */
    fun share(name: String, displayName: String): Uri {
        val shared = File(context.cacheDir, "shared").apply { mkdirs() }.resolve(displayName.replace('/', '_').ifBlank { name })
        get(name).copyTo(shared, overwrite = true)
        return FileProvider.getUriForFile(context, "${context.packageName}.files", shared)
    }

    val cacheSize: Long get() = context.cacheDir.walk().filter(File::isFile).sumOf(File::length)

    fun clearCache() {
        context.cacheDir.walk().filter(File::isFile).forEach { it.delete() }
    }

    fun deleteAll() {
        directory.listFiles().orEmpty().forEach { it.delete() }
        photos.listFiles().orEmpty().forEach { it.delete() }
    }

    /** Deletes the files whose messages are gone. New files are spared, as their message may not be stored yet. */
    suspend fun deleteUnused(database: NovaDatabase) {
        val used = database.messages().localFiles().toSet()
        val newest = System.currentTimeMillis() - 10 * 60_000
        directory.listFiles().orEmpty().filter { it.name !in used && it.lastModified() < newest }.forEach { it.delete() }
    }
}
