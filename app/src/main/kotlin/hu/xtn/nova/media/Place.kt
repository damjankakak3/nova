package hu.xtn.nova.media

import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.RandomAccessFile

/** Blanks where [photo] was taken. The picture itself is not touched, nor encoded anew. */
fun removePlaceFromPhoto(photo: File) {
    val exif = ExifInterface(photo)
    // Some apps write the place down a second time, in the description they add as XMP.
    val isInXmp = exif.getAttributeBytes(ExifInterface.TAG_XMP)?.let { "GPS" in String(it) } == true
    val places = (if (isInXmp) PlaceTags + ExifInterface.TAG_XMP else PlaceTags).mapNotNull(exif::getAttributeRange).filter { it[0] > 0 }
    if (places.isNotEmpty()) RandomAccessFile(photo, "rw").use { file -> for ((start, length) in places) file.blank(start, length.toInt()) }
}

/** Blanks where [video] was taken. An MP4 file has that in the box "moov", next to the pictures and not in between them. */
fun removePlaceFromVideo(video: File) {
    RandomAccessFile(video, "rw").use(::removePlace)
}

private fun removePlace(file: RandomAccessFile) {
    var start = 0L
    while (start + 16 <= file.length()) {
        file.seek(start)
        val shortSize = file.readInt().toLong() and 0xFFFFFFFFL
        val type = file.readInt()
        val rest = file.length() - start
        val size = (if (shortSize == 1L) file.readLong() else if (shortSize == 0L) rest else shortSize).coerceAtMost(rest)
        if (size < 8) return
        if (type == MOOV && size <= LARGEST_MOOV) {
            val moov = ByteArray(size.toInt())
            file.seek(start)
            file.readFully(moov)
            for (place in Iso6709.findAll(String(moov, Charsets.ISO_8859_1))) file.blank(start + place.range.first, place.value.length)
        }
        start += size
    }
}

private fun RandomAccessFile.blank(start: Long, length: Int) {
    seek(start)
    write(ByteArray(length))
}

private const val MOOV = 0x6D6F6F76
private const val LARGEST_MOOV = 64L * 1024 * 1024

/** Such as `+47.4979+019.0402+110.000/`, which is how both Android and iPhones write it. */
private val Iso6709 = Regex("""[+-]\d{2}\.\d{2,}[+-]\d{3}\.\d{2,}(?:[+-]\d+(?:\.\d+)?)?/?""")

private val PlaceTags = listOf(
    ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
    ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
    ExifInterface.TAG_GPS_DEST_LATITUDE, ExifInterface.TAG_GPS_DEST_LATITUDE_REF, ExifInterface.TAG_GPS_DEST_LONGITUDE,
    ExifInterface.TAG_GPS_DEST_LONGITUDE_REF, ExifInterface.TAG_GPS_DEST_BEARING, ExifInterface.TAG_GPS_DEST_DISTANCE,
    ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_TRACK, ExifInterface.TAG_GPS_SPEED,
    ExifInterface.TAG_GPS_AREA_INFORMATION, ExifInterface.TAG_GPS_PROCESSING_METHOD,
)
