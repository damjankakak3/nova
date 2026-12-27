package hu.xtn.nova.ui.signin

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import hu.xtn.nova.AppContainer
import hu.xtn.nova.R
import hu.xtn.nova.account.Account
import hu.xtn.nova.account.Country
import hu.xtn.nova.account.MobileData
import hu.xtn.nova.account.phoneNetwork
import hu.xtn.nova.backup.WrongPassword
import hu.xtn.nova.backup.isSealed
import hu.xtn.nova.protocol.account.CodeChannel
import hu.xtn.nova.protocol.account.PhoneModel
import hu.xtn.nova.protocol.account.Registration
import hu.xtn.nova.protocol.account.RegistrationRefused
import hu.xtn.nova.protocol.account.RegistrationRefused.Reason
import hu.xtn.nova.protocol.account.SessionFile
import hu.xtn.nova.protocol.transport.DeviceCredentials
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Where the code that was asked for is to be expected. */
data class CodeRequest(val phone: String, val channel: CodeChannel, val needsPin: Boolean)

data class SignInState(
    val country: Country,
    val phone: String = "",
    /** Null until a code is on its way. */
    val codeRequest: CodeRequest? = null,
    val code: String = "",
    val pin: String = "",
    val isBusy: Boolean = false,
    @StringRes val error: Int? = null,
    /** A backup that was picked and needs its password. */
    val backup: Uri? = null,
) {
    val canContinue: Boolean
        get() = !isBusy && if (codeRequest == null) country.parse(phone) != null
        else code.length == codeRequest.channel.codeLength && (!codeRequest.needsPin || pin.isNotEmpty())
}

class SignInViewModel(private val container: AppContainer, country: Country, private val context: Context) : ViewModel() {
    /** The registration follows redirects itself, keeping the request a POST. */
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val mobileData = MobileData(context)
    private var registration: Registration? = null
    private val _state = MutableStateFlow(SignInState(country))
    val state: StateFlow<SignInState> = _state.asStateFlow()

    fun setCountry(country: Country) = _state.update { it.copy(country = country, error = null) }
    fun setPhone(phone: String) = _state.update { it.copy(phone = phone, error = null) }
    fun setPin(pin: String) = _state.update { it.copy(pin = pin, error = null) }

    fun setCode(code: String) {
        val request = state.value.codeRequest ?: return
        _state.update { it.copy(code = code.filter(Char::isDigit).takeLast(request.channel.codeLength), error = null) }
        if (state.value.canContinue && !request.needsPin) confirm()
    }

    fun requestCode() {
        val phone = state.value.run { country.parse(phone) } ?: return
        val device = PhoneModel(Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Locale.getDefault().language)
        run {
            val started = Registration(http, phone, device, context.phoneNetwork(), mobileData::client)
            val credentials = started.begin()
            registration = started
            if (credentials != null) signIn(credentials) else expectCode(started)
        }
    }

    fun sendAgain(channel: CodeChannel) = run {
        val current = registration ?: return@run
        current.sendAgain(channel)
        expectCode(current)
    }

    fun confirm() = run {
        val current = registration ?: return@run
        signIn(current.confirm(state.value.code, state.value.pin))
    }

    fun changeNumber() {
        registration = null
        mobileData.release()
        _state.update { SignInState(it.country, it.phone) }
    }

    /** Takes over the account from a backup, which needs a password first, or from a session file. */
    fun open(context: Context, file: Uri) = run(failure = R.string.file_unreadable) {
        val start = withContext(Dispatchers.IO) { context.read(file).use { input -> ByteArray(16).also { input.read(it) } } }
        if (isSealed(start)) _state.update { it.copy(backup = file) } else importSession(context, file)
    }

    fun forgetBackup() = _state.update { it.copy(backup = null) }

    fun restore(context: Context, file: Uri, password: String) = run(failure = R.string.file_unreadable) {
        container.restore(withContext(Dispatchers.IO) { context.read(file) }, password)
    }

    private fun Context.read(file: Uri): InputStream = contentResolver.openInputStream(file) ?: throw IOException("the file cannot be read")

    private suspend fun importSession(context: Context, file: Uri) {
        val session = withContext(Dispatchers.IO) { context.read(file).use(SessionFile::read) }
        container.signIn(Account.create(session.credentials, state.value.country.code, session.keys, session.isLinked), preKeys = session.preKeys)
    }

    override fun onCleared() = mobileData.release()

    private fun expectCode(registration: Registration) = _state.update {
        val request = CodeRequest(registration.phone.international, registration.channel, registration.needsPin)
        it.copy(codeRequest = request, code = "")
    }

    private suspend fun signIn(credentials: DeviceCredentials) {
        val phone = checkNotNull(registration).phone
        container.signIn(Account.create(credentials, phone.country), phone.international)
    }

    /** Runs one step at a time and shows why it failed. */
    private fun run(@StringRes failure: Int? = null, step: suspend () -> Unit) {
        if (state.value.isBusy) return
        _state.update { it.copy(isBusy = true, error = null) }
        viewModelScope.launch {
            val error = try {
                step()
                null
            } catch (refusal: RegistrationRefused) {
                Log.w("Nova", refusal.message.orEmpty())
                registration?.let(::expectCode)
                refusal.reason.message()
            } catch (_: WrongPassword) {
                R.string.wrong_password
            } catch (problem: IOException) {
                Log.w("Nova", "sign-in step failed", problem)
                failure ?: if (state.value.codeRequest == null && registration == null) R.string.sign_in_failed else R.string.no_connection
            }
            _state.update { it.copy(isBusy = false, error = error, code = if (error == R.string.wrong_code) "" else it.code) }
        }
    }

    private fun Reason.message() = when (this) {
        Reason.BLOCKED -> R.string.number_blocked
        Reason.WRONG_NUMBER -> R.string.wrong_number
        Reason.WRONG_CODE -> R.string.wrong_code
        Reason.WRONG_PIN -> R.string.wrong_pin
        Reason.EXPIRED -> R.string.code_expired
        Reason.TOO_MANY_ATTEMPTS -> R.string.too_many_attempts
        Reason.OTHER -> R.string.sign_in_failed
    }
}
