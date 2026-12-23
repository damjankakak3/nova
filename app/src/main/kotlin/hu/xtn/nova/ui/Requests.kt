package hu.xtn.nova.ui

import android.util.Log
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import hu.xtn.nova.R
import hu.xtn.nova.engine.PeerUnreachable
import hu.xtn.nova.group.GroupRequestRefused
import hu.xtn.nova.protocol.group.GroupReply
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.io.IOException

/** Runs what a screen asks the server for, one request at a time, and tells when one fails. */
class Requests(private val scope: CoroutineScope) {
    private val _isBusy = MutableStateFlow(false)
    private val _errors = Channel<Int>(Channel.BUFFERED)

    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    /** String resources of short errors. */
    val errors: Flow<Int> = _errors.receiveAsFlow()

    fun run(request: suspend () -> Unit) {
        if (!_isBusy.compareAndSet(expect = false, update = true)) return
        scope.launch {
            try {
                request()
            } catch (failure: IOException) {
                fail(R.string.no_connection, failure)
            } catch (failure: PeerUnreachable) {
                fail(R.string.not_on_viber, failure)
            } catch (failure: GroupRequestRefused) {
                fail(failure.message(), failure)
            } finally {
                _isBusy.value = false
            }
        }
    }

    suspend fun fail(message: Int, cause: Exception? = null) {
        Log.i("Nova", "a request failed", cause)
        _errors.send(message)
    }

    private fun GroupRequestRefused.message() = when (reason) {
        GroupReply.Status.NOT_ALLOWED -> R.string.not_allowed
        GroupReply.Status.TOO_MANY_MEMBERS -> R.string.too_many_members
        GroupReply.Status.NOT_A_MEMBER -> R.string.not_a_member
        else -> R.string.request_failed
    }
}

/** Shows the errors in a snackbar. */
@Composable
fun Requests.rememberSnackbar(): SnackbarHostState {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(this) { errors.collect { snackbar.showSnackbar(context.getString(it)) } }
    return snackbar
}
