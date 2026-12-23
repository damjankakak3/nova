package hu.xtn.nova.call

import hu.xtn.nova.call.CallPerson.Presence
import hu.xtn.nova.protocol.call.BridgePeer
import hu.xtn.nova.protocol.call.BridgePeer.ConnectionStatus
import hu.xtn.nova.protocol.call.BridgePeer.DisconnectionReason
import hu.xtn.nova.protocol.call.BridgeTrack
import hu.xtn.nova.protocol.call.BridgeTrack.Source
import hu.xtn.nova.protocol.call.BridgeTrack.State
import hu.xtn.nova.protocol.call.BridgeUpdate
import hu.xtn.nova.protocol.call.CallPeer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ConferenceTest {
    private val conference = Conference("me")

    private fun here(id: String, vararg tracks: BridgeTrack) =
        BridgePeer(CallPeer(id, 1), connectionStatus = ConnectionStatus.ON_AIR, tracks = tracks.toList())

    private fun gone(id: String, reason: DisconnectionReason) = BridgePeer(CallPeer(id, 1), "disconnected", disconnectionReason = reason)

    private fun report(vararg peers: BridgePeer, isComplete: Boolean = false) = conference.apply(BridgeUpdate(null, peers.toList(), isComplete))

    private fun person(id: String) = conference.others.single { it.id.memberId == id }

    @Test
    fun `the call is over once everybody has left or declined`() {
        assertFalse(conference.isOver)
        report(gone("a", DisconnectionReason.INVITED), gone("b", DisconnectionReason.INVITED))
        assertFalse(conference.isOver)
        report(gone("a", DisconnectionReason.DECLINED))
        assertFalse(conference.isOver)
        report(here("b"))
        report(gone("b", DisconnectionReason.HUNG_UP))
        assertTrue(conference.isOver)
        assertEquals(listOf(Presence.DECLINED), conference.others.map { it.presence })
    }

    @Test
    fun `a section keeps its source and moves to whoever uses it now`() {
        report(here("a", BridgeTrack("3", State.ON, Source.CAMERA)))
        assertEquals("3", conference.videoSection(person("a")))
        report(here("a", BridgeTrack("3", State.OFF)))
        assertNull(conference.videoSection(person("a")))
        report(here("a", BridgeTrack("3", State.ON)))
        report(here("b", BridgeTrack("3", State.ON)))
        assertNull(conference.videoSection(person("a")))
        assertEquals("3", conference.videoSection(person("b")))
    }

    @Test
    fun `a shared screen is shown instead of the camera`() {
        report(here("a", BridgeTrack("3", State.ON, Source.CAMERA), BridgeTrack("4", State.ON, Source.SCREEN)))
        assertEquals("4", conference.videoSection(person("a")))
        assertEquals(mapOf(CallPeer("a", 1) to listOf("3", "4")), conference.wantedVideos)
    }

    @Test
    fun `a complete report removes those it does not list`() {
        report(here("a"), here("b"), gone("c", DisconnectionReason.INVITED))
        report(here("a"), isComplete = true)
        assertEquals(listOf("a", "c"), conference.others.map { it.id.memberId })
    }

    @Test
    fun `losing the own connection ends the call`() {
        report(here("a"))
        report(gone("me", DisconnectionReason.CONNECTION_LOST))
        assertTrue(conference.isOver)
    }
}
