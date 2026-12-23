package hu.xtn.nova.protocol.client

import hu.xtn.nova.protocol.wire.ByteReader

/** Arrives after the last message that waited for this device. Nothing asks for it, and it may stay out. */
object OfflineMessagesDelivered {
    const val TYPE = 134
}

/** The state of the account's communities. Nova only remembers [cursor], for [ClientStore.communitiesCursor]. */
class CommunitiesUpdate(
    /** 0 if the server did not send one; keep the old one then. */
    val cursor: Long,
) {
    companion object {
        const val TYPE = 217

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            list(25) { community() }
            if (hasMore) {
                list(41) {
                    community()
                    skip(16)
                }
            }
            CommunitiesUpdate(u64OrDefault())
        }

        private fun ByteReader.community() {
            skip(21)
            string()
            string()
        }
    }
}
