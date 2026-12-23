package hu.xtn.nova.connection

import android.content.Context
import hu.xtn.nova.R
import hu.xtn.nova.protocol.client.ConnectionState
import hu.xtn.nova.protocol.transport.LoginRejected
import hu.xtn.nova.protocol.wire.MalformedMessage
import java.io.EOFException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** The state of the connection in a few words. */
fun ConnectionState.describe(context: Context, network: ActiveNetwork?): String = context.getString(
    when {
        this is ConnectionState.Online -> R.string.connected
        this is ConnectionState.SignedOut -> R.string.signed_out
        this is ConnectionState.Offline && retryAtMs == null -> R.string.disconnected
        network == null -> R.string.no_network
        this is ConnectionState.Connecting -> R.string.connecting
        else -> R.string.no_connection_now
    },
)

/** Why the connection ended or could not be made. */
fun describeFailure(context: Context, cause: Exception): String = context.getString(
    when (cause) {
        is LoginRejected -> when (cause.reason) {
            LoginRejected.Reason.TOO_MANY_CLIENTS, LoginRejected.Reason.SERVER_BUSY -> R.string.server_busy
            LoginRejected.Reason.NOT_REGISTERED -> R.string.signed_out
            LoginRejected.Reason.OUTDATED_CLIENT -> R.string.client_outdated
            LoginRejected.Reason.REFUSED, LoginRejected.Reason.UNKNOWN -> R.string.login_refused
        }
        is UnknownHostException, is ConnectException, is NoRouteToHostException -> R.string.server_unreachable
        is SocketTimeoutException -> R.string.server_silent
        is EOFException -> R.string.server_hung_up
        is MalformedMessage -> R.string.server_unintelligible
        is SocketException -> R.string.connection_broke
        else -> R.string.server_silent
    },
)
