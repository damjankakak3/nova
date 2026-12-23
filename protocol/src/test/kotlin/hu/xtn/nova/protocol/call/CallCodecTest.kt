package hu.xtn.nova.protocol.call

import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.wire.buildBytes
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CallCodecTest {
    private val offer = buildString {
        append("v=0\r\no=- 1 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n")
        repeat(120) { append("a=rtpmap:$it codec$it/90000\r\na=candidate:$it 1 udp 1 10.0.0.$it 9 typ host\r\n") }
    }

    @Test
    fun `a session description survives compression`() {
        assertEquals(offer, decompressSdp(compressSdp(offer)))
        assertEquals(offer, decodeSdp(encodeSdp(offer)))
    }

    @Test
    fun `a description for the peer has no candidates`() {
        val sent = sdpForPeer(offer)
        assertFalse("a=candidate" in sent)
        assertTrue("a=rtpmap:7 codec7/90000" in sent)
    }

    @Test
    fun `signals can be read with the key of the call only`() {
        val signals = listOf(
            CallSignal.Capabilities, CallSignal.Answer(offer),
            CallSignal.Candidates(listOf(IceCandidate("candidate:1 1 udp 1 1.2.3.4 5 typ relay", "0", 0))),
            CallSignal.Microphone(isOn = false), CallSignal.Video(isCameraOn = true, isScreenOn = false), CallSignal.TrackStateRequest,
        )
        val sealed = CallKey(offer).seal(encodeSignals(signals), KeyPair.generate())
        val body = buildBytes { string("peer").i32(3).u64(7).u64(8).string("").bytes(sealed) }
        val received = IncomingCallSignals.read(body)
        assertEquals(CallPeer("peer", 3), received.from)
        assertEquals(7, received.token)
        assertEquals(signals, received.open(CallKey(offer)))
        assertNull(received.open(null))
        assertNull(received.open(CallKey(offer + "x")))
    }

    @Test
    fun `the signature of an offer belongs to its text and key`() {
        val identity = KeyPair.generate()
        val message = "message".toByteArray()
        val signature = IdentitySignature.sign(identity, message)
        assertTrue(IdentitySignature.verify(signature, message, identity.public))
        assertFalse(IdentitySignature.verify(signature, "massage".toByteArray(), identity.public))
        assertFalse(IdentitySignature.verify(signature, message, KeyPair.generate().public))
    }

    @Test
    fun `a call that was created is read`() {
        val body = buildBytes {
            i32(0).u32(5).u64(99).u8(1).i32(0)
            u16(0) // no servers
        }
        val created = CallCreated.read(body)
        assertEquals(CallStatus.OK, created.status)
        assertEquals(99, created.token)
        assertTrue(created.allowsPeerToPeer)
    }

    @Test
    fun `a hang up carries the device and the reason`() {
        val udid = ByteArray(20) { it.toByte() }
        val body = hangUp(4, udid, 99, HangUpReason.CANCELLED, clientId = 3).body
        assertArrayEquals(buildBytes { raw(udid).i32(3).u64(99).u16(6).u32(4) }, body)
    }

    @Test
    fun `the bridge reports peers and a new offer`() {
        val update = BridgeUpdate.read(
            """{"colibriClass":"EndpointMessage","msgPayload":{"ConfInfoNotification":{"compressedSdpOffer":"${encodeSdp(offer)}","fullUpdate":true,
            "peers":[{"peerId":{"mid":"a","cid":2},"peerState":"connected","connectionStatus":"on_air","somethingNew":1,
            "tracks":[{"mid":"3","state":"on","source":"camera"},{"mid":"4","state":"brand_new"}]}]}}}""",
        )!!
        assertEquals(offer, update.offer)
        assertTrue(update.isComplete)
        val peer = update.peers.single()
        assertEquals(BridgePeer.ConnectionStatus.ON_AIR, peer.connectionStatus)
        assertEquals(BridgeTrack("3", BridgeTrack.State.ON, BridgeTrack.Source.CAMERA), peer.tracks[0])
        assertNull(peer.tracks[1].state)
        assertNull(BridgeUpdate.read("""{"colibriClass":"ServerHello"}"""))
    }
}
