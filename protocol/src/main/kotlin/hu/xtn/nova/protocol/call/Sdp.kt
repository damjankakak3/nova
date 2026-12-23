package hu.xtn.nova.protocol.call

import hu.xtn.nova.protocol.wire.MalformedMessage
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * A local offer or answer in the form that goes to the peer. Candidates travel on their own as
 * [CallSignal.Candidates]. A renegotiated description would repeat them, and with them the local address
 * of someone who must only be reached through a relay.
 *
 * Apply it once: the key of the call is the hash of exactly the offer that was sent.
 */
fun sdpForPeer(sdp: String): String = sdp.trimEnd().lineSequence()
    .filterNot { it.startsWith("a=candidate:") || it == "a=end-of-candidates" }
    .joinToString("\r\n", postfix = "\r\n") // peers reject a description that does not end with a line feed

/** Peers decompress with a window of only 4 KiB, which the dictionary shares with the start of the text. */
private const val WINDOW = 4096
private const val MAX_SDP_SIZE = 1 shl 20

/**
 * Compresses with a 4 KiB window. Java's deflater always uses 32 KiB, so the text is cut into blocks that do
 * not refer to earlier ones, and the header is changed to announce the smaller window.
 */
internal fun compressSdp(sdp: String): ByteArray {
    val input = sdp.toByteArray()
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(2 * WINDOW) // holds the output of one block at once
    val deflater = Deflater(8)
    try {
        deflater.setDictionary(DICTIONARY)
        var start = 0
        var blockSize = WINDOW - DICTIONARY.size
        while (input.size - start > blockSize) {
            deflater.setInput(input, start, blockSize)
            out.write(buffer, 0, deflater.deflate(buffer, 0, buffer.size, Deflater.FULL_FLUSH))
            start += blockSize
            blockSize = WINDOW
        }
        deflater.setInput(input, start, input.size - start)
        deflater.finish()
        out.write(buffer, 0, deflater.deflate(buffer))
    } finally {
        deflater.end()
    }
    return out.toByteArray().also(::announceSmallWindow)
}

private fun announceSmallWindow(compressed: ByteArray) {
    val method = 0x48 // deflate, 4 KiB window
    val flags = compressed[1].toInt() and 0xe0
    val check = (31 - (method * 256 + flags) % 31) % 31 // both bytes together are a multiple of 31
    compressed[0] = method.toByte()
    compressed[1] = (flags or check).toByte()
}

internal fun decompressSdp(compressed: ByteArray): String {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(WINDOW)
    val inflater = Inflater()
    try {
        inflater.setInput(compressed)
        while (!inflater.finished()) {
            val count = inflater.inflate(buffer)
            when {
                count > 0 -> out.write(buffer, 0, count)
                inflater.needsDictionary() -> inflater.setDictionary(DICTIONARY)
                inflater.needsInput() -> throw MalformedMessage("truncated session description")
            }
            if (out.size() > MAX_SDP_SIZE) throw MalformedMessage("session description too large")
        }
    } catch (failure: DataFormatException) {
        throw MalformedMessage("corrupt session description: ${failure.message}")
    } finally {
        inflater.end()
    }
    return out.toString("UTF-8")
}

internal fun encodeSdp(sdp: String): String = Base64.getEncoder().encodeToString(compressSdp(sdp))

/** Some peers send the description as it is, and some break the base64 text into lines. */
internal fun decodeSdp(encoded: String): String =
    if (encoded.startsWith("v=0")) encoded else decompressSdp(Base64.getMimeDecoder().decode(encoded))

/** Both ends need exactly these bytes. */
private val DICTIONARY = """
v=0
o=- 8742809932069213571 2 IN IP4 127.0.0.1
s=-
t=0 0
a=msid-semantic: WMS stream_label
m=audio 9 RTP/AVPF 111 107 103 102 0 8 85 84 105 13 110 113 126
c=IN IP4 0.0.0.0
a=rtcp:9 IN IP4 0.0.0.0
a=ice-ufrag:qqX5
a=ice-pwd:
a=mid:audio
a=extmap:1 urn:ietf:params:rtp-hdrext:ssrc-audio-level
a=sendrecv
a=rtcp-mux
a=rtpmap:111 opus/48000/2
a=rtcp-fb:111 transport-cc
a=fmtp:111 minptime=10;useinbandfec=1
a=rtpmap:107 opus/16000
a=rtcp-fb:107 transport-cc
a=fmtp:107 minptime=10;useinbandfec=1
a=rtpmap:103 ISAC/16000
a=rtpmap:102 ILBC/8000
a=rtpmap:0 PCMU/8000
a=rtpmap:8 PCMA/8000
a=rtpmap:85 speex/8000
a=rtpmap:84 speex/16000
a=rtpmap:105 CN/16000
a=rtpmap:13 CN/8000
a=rtpmap:110 telephone-event/48000
a=rtpmap:113 telephone-event/16000
a=rtpmap:126 telephone-event/8000
a=ssrc:920411394 cname:
a=ssrc:920411394 msid:stream_label audio_label
a=ssrc:920411394 mslabel:stream_label
a=ssrc:920411394 label:audio_label
m=video 9 RTP/AVPF 96 98 100 127 97 99 101
c=IN IP4 0.0.0.0
a=rtcp:9 IN IP4 0.0.0.0
a=ice-ufrag:
a=ice-pwd:
a=mid:video
a=extmap:2 urn:ietf:params:rtp-hdrext:toffset
a=extmap:3 http://www.webrtc.org/experiments/rtp-hdrext/abs-send-time
a=extmap:4 urn:3gpp:video-orientation
a=extmap:5 http://www.ietf.org/id/draft-holmer-rmcat-transport-wide-cc-extensions-01
a=extmap:6 http://www.webrtc.org/experiments/rtp-hdrext/playout-delay
a=recvonly
a=rtcp-mux
a=rtcp-rsize
a=rtpmap:96 VP8/90000
a=rtcp-fb:96 ccm fir
a=rtcp-fb:96 nack
a=rtcp-fb:96 nack pli
a=rtcp-fb:96 goog-remb
a=rtcp-fb:96 transport-cc
a=rtpmap:98 VP9/90000
a=rtcp-fb:98 ccm fir
a=rtcp-fb:98 nack
a=rtcp-fb:98 nack pli
a=rtcp-fb:98 goog-remb
a=rtcp-fb:98 transport-cc
a=rtpmap:100 red/90000
a=rtpmap:127 ulpfec/90000
a=rtpmap:97 rtx/90000
a=fmtp:97 apt=96
a=rtpmap:99 rtx/90000
a=fmtp:99 apt=98
a=rtpmap:101 rtx/90000
a=fmtp:101 apt=100
""".trimStart().replace("\n", "\r\n").toByteArray()
