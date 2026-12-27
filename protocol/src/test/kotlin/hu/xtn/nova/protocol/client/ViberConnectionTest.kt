package hu.xtn.nova.protocol.client

import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.transport.ServerAddress
import hu.xtn.nova.protocol.transport.FakeServer
import hu.xtn.nova.protocol.transport.KeepAlive
import hu.xtn.nova.protocol.transport.LoginRejected
import hu.xtn.nova.protocol.transport.DeviceCredentials
import hu.xtn.nova.protocol.transport.DeviceProfile
import hu.xtn.nova.protocol.transport.ViberConnection
import hu.xtn.nova.protocol.wire.Frame
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ViberConnectionTest {
    private val credentials = DeviceCredentials(randomBytes(20), randomBytes(32), "member")
    private val profile = DeviceProfile("Phone", "15", "session", ByteArray(32), ByteArray(32), ByteArray(32))

    private suspend fun open(server: FakeServer) =
        ViberConnection.open(credentials, profile, startupCounter = 1, server = ServerAddress("127.0.0.1", server.port))

    @Test
    fun `logs in and exchanges messages`() = runBlocking {
        FakeServer(credentials).use { server ->
            server.start { frame -> Frame(KeepAlive.Reply.TYPE, frame.body) }
            open(server).use { connection ->
                assertEquals(FakeServer.CLIENT_ID, connection.clientId)
                connection.send(Frame(6, byteArrayOf(1, 2, 3)))
                val reply = connection.frames.first()
                assertEquals(KeepAlive.Reply.TYPE, reply.type)
                assertContentEquals(byteArrayOf(1, 2, 3), reply.body)
            }
        }
    }

    @Test
    fun `follows the server to another one`() = runBlocking {
        FakeServer(credentials).use { second ->
            FakeServer(credentials, redirectTo = second.port).use { first ->
                first.start { null }
                second.start { frame -> Frame(KeepAlive.Reply.TYPE, frame.body) }
                open(first).use { connection ->
                    connection.send(Frame(6, byteArrayOf(4)))
                    assertContentEquals(byteArrayOf(4), connection.frames.first().body)
                }
            }
        }
    }

    @Test
    fun `reports why a login was refused`() = runBlocking {
        FakeServer(credentials, refuseWith = 3).use { server ->
            server.start { null }
            val refused = assertFailsWith<LoginRejected> { open(server) }
            assertEquals(LoginRejected.Reason.NOT_REGISTERED, refused.reason)
        }
    }
}
