package hu.xtn.nova.device

import hu.xtn.nova.account.Account
import hu.xtn.nova.protocol.client.ViberClient
import hu.xtn.nova.protocol.device.DeviceLinked
import hu.xtn.nova.protocol.device.LinkedDevice
import hu.xtn.nova.protocol.device.LinkedDevices
import hu.xtn.nova.protocol.device.OtherDeviceData
import hu.xtn.nova.protocol.device.PairingCode
import hu.xtn.nova.protocol.device.PairingFailed
import hu.xtn.nova.protocol.device.PairingReply
import hu.xtn.nova.protocol.device.PairingRequest
import hu.xtn.nova.protocol.device.PeerKeyList
import hu.xtn.nova.protocol.device.SharedIdentity
import hu.xtn.nova.protocol.device.confirmPairing
import hu.xtn.nova.protocol.device.deviceLinkedAck
import hu.xtn.nova.protocol.device.linkedDevicesQuery
import hu.xtn.nova.protocol.device.otherDeviceDataAck
import hu.xtn.nova.protocol.device.pairingRequestAck
import hu.xtn.nova.protocol.device.peerKeyListAck
import hu.xtn.nova.protocol.device.sharedIdentityAck
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** The computers and tablets that use this account too. */
class DeviceService(private val account: Account, private val client: ViberClient) {
    private val listing = Mutex()

    /** Whether a pairing worked, once it is over. */
    private val pairings = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)

    fun register() {
        client.on(PairingRequest.TYPE) { client.send(pairingRequestAck(PairingRequest.read(it))) }
        client.on(DeviceLinked.TYPE) { body ->
            val event = DeviceLinked.read(body)
            client.send(deviceLinkedAck(event))
            pairings.emit(event.isLinked)
        }
        client.on(PairingFailed.TYPE) { pairings.emit(false) }
        client.on(OtherDeviceData.TYPE) {
            client.send(otherDeviceDataAck(account.credentials.udid, OtherDeviceData.read(it).token))
        }
        if (account.isLinked) {
            // The connection that this device was linked on may have closed before the server got to read that the key arrived.
            client.on(SharedIdentity.TYPE) { client.send(sharedIdentityAck(SharedIdentity.read(it))) }
            client.on(PeerKeyList.TYPE) { client.send(peerKeyListAck(PeerKeyList.read(it).token)) }
        }
    }

    suspend fun list(): List<LinkedDevice> = listing.withLock {
        val reply = LinkedDevices.read(client.request(linkedDevicesQuery()) { it.type == LinkedDevices.TYPE }.body)
        if (!reply.isAccepted) throw IOException("the server refused to list the linked devices")
        reply.devices.filterNot { it.udid.contentEquals(account.credentials.udid) }
    }

    /** Links the device that shows [code]. Returns whether it has signed in. */
    suspend fun link(code: PairingCode): Boolean = coroutineScope {
        val outcome = async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(PAIRING_TIMEOUT_MS) { pairings.first() } }
        val sequence = client.nextSequence()
        val reply = client.request(confirmPairing(code, sequence)) {
            it.type == PairingReply.TYPE && PairingReply.read(it.body).sequence == sequence
        }
        if (!PairingReply.read(reply.body).isAccepted) {
            outcome.cancel()
            return@coroutineScope false
        }
        outcome.await() == true
    }

    private companion object {
        const val PAIRING_TIMEOUT_MS = 60_000L
    }
}
