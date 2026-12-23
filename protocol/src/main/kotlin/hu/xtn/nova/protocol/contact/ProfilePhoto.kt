package hu.xtn.nova.protocol.contact

import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.transport.DeviceProfile
import java.net.URLEncoder

/**
 * Where to download the profile photo with this [photoId], as a JPEG of 720 pixels.
 *
 * The request needs the same authorization as other media and is answered by a redirect to the picture.
 * [countryCode] is the calling code of the account's own phone number.
 */
fun profilePhotoUrl(udid: ByteArray, countryCode: Int, photoId: String): String {
    val requestId = "%08x".format(System.currentTimeMillis() / 1000) + randomBytes(4).toHex()
    return "https://media.cdn.viber.com/media/user_photo" +
        "?dlid=${URLEncoder.encode(photoId, "UTF-8")}" +
        "&fltp=jpg" +
        "&rqvr=1" +
        "&sdcc=$countryCode" +
        "&styp=1" + // Android
        "&udid=${udid.toHex()}" +
        "&vcpv=51" +
        "&vrnt=720" +
        "&xuat=$requestId" +
        "&xuav=${DeviceProfile.APP_VERSION}-0000000"
}

private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
