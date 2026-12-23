package hu.xtn.nova.protocol.e2e

import hu.xtn.nova.protocol.crypto.KeyPair

/**
 * A pre-key as this protocol uses it: the key a peer starts a session with, and the first ratchet key
 * this device will use in that session. The server hands out each public pair once.
 */
class PreKey(val key: KeyPair, val ratchet: KeyPair) {
    companion object {
        fun generate() = PreKey(KeyPair.generate(), KeyPair.generate())
    }
}

/** The long-lived keys of this device. [fallback] is used when the server has run out of pre-keys. */
class DeviceKeys(val identity: KeyPair, val fallback: PreKey) {
    companion object {
        fun generate() = DeviceKeys(KeyPair.generate(), PreKey.generate())
    }
}
