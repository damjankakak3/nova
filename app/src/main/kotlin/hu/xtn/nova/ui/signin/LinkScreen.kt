package hu.xtn.nova.ui.signin

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import hu.xtn.nova.AppContainer
import hu.xtn.nova.OtherAccount
import hu.xtn.nova.R
import hu.xtn.nova.account.Account
import hu.xtn.nova.container
import hu.xtn.nova.protocol.account.RegistrationRefused
import hu.xtn.nova.protocol.device.DeviceLinking
import hu.xtn.nova.protocol.device.LinkingCodeExpired
import hu.xtn.nova.protocol.transport.LoginRejected
import hu.xtn.nova.ui.components.BackButton
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.IOException

sealed interface LinkState {
    data object Preparing : LinkState
    data class Waiting(val code: String) : LinkState
    data object Scanned : LinkState
    data class Failed(@StringRes val reason: Int) : LinkState
}

class LinkViewModel(private val container: AppContainer) : ViewModel() {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
    private val _state = MutableStateFlow<LinkState>(LinkState.Preparing)
    private var job: Job? = null

    val state = _state.asStateFlow()

    fun start() {
        if (job?.isActive == true) return
        _state.value = LinkState.Preparing
        job = viewModelScope.launch {
            try {
                link()
            } catch (failure: IOException) {
                ensureActive() // leaving the screen is not a failure
                Log.w("Nova", "linking failed", failure)
                _state.value = LinkState.Failed(failure.describe())
            } catch (_: OtherAccount) {
                _state.value = LinkState.Failed(R.string.other_account)
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    /** Shows a new code when nobody has scanned the last one in time, but not forever. */
    private suspend fun link() {
        repeat(MAX_CODES) {
            try {
                val linking = DeviceLinking(http, Account.LINKED_NAME) { message, failure -> Log.i("Nova", message, failure) }
                val account = linking.link(onCode = { _state.value = LinkState.Waiting(it) }, onScanned = { _state.value = LinkState.Scanned })
                return container.link(account)
            } catch (_: LinkingCodeExpired) {
                _state.value = LinkState.Preparing
            }
        }
        throw LinkingCodeExpired()
    }

    private fun IOException.describe() = when (this) {
        is LinkingCodeExpired -> R.string.code_expired
        is RegistrationRefused, is LoginRejected -> R.string.linking_failed
        else -> if (state.value == LinkState.Scanned) R.string.linking_failed else R.string.no_connection
    }

    private companion object {
        const val MAX_CODES = 6
    }
}

/** Shows a code that Viber on another phone scans to share its account with this one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinkScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val viewModel = viewModel { LinkViewModel(context.container) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The other phone lists this one as soon as it has scanned the code, so there is no going back from there.
    val leave = { if (state != LinkState.Scanned) { viewModel.stop(); onBack() } }

    LaunchedEffect(viewModel) { viewModel.start() }
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    BackHandler(onBack = leave)
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.link_with_code)) }, navigationIcon = { BackButton(leave) }) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(296.dp), contentAlignment = Alignment.Center) {
                when (val current = state) {
                    is LinkState.Waiting -> QrCode(current.code)
                    is LinkState.Failed -> Button(viewModel::start) { Text(stringResource(R.string.new_code)) }
                    else -> CircularProgressIndicator()
                }
            }
            val failure = state as? LinkState.Failed
            Text(
                stringResource(failure?.reason ?: if (state == LinkState.Scanned) R.string.code_scanned else R.string.scan_this_code),
                style = MaterialTheme.typography.bodyLarge,
                color = if (failure == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Always black on white, as many scanners cannot read it the other way round. */
@Composable
private fun QrCode(text: String) {
    val code = remember(text) { Encoder.encode(text, ErrorCorrectionLevel.L).matrix }
    Canvas(Modifier.fillMaxSize().background(Color.White, MaterialTheme.shapes.large).padding(28.dp)) {
        val side = size.minDimension / code.width
        for (y in 0 until code.height) for (x in 0 until code.width) {
            // Slightly too large, or thin lines would show between the squares.
            if (code[x, y].toInt() == 1) drawRect(Color.Black, Offset(x * side, y * side), Size(side + 0.5f, side + 0.5f))
        }
    }
}
