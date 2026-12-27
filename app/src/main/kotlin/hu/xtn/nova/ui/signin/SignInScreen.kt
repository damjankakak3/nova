package hu.xtn.nova.ui.signin

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import hu.xtn.nova.R
import hu.xtn.nova.account.Country
import hu.xtn.nova.container
import hu.xtn.nova.protocol.account.CodeChannel
import hu.xtn.nova.ui.components.Sheet
import hu.xtn.nova.ui.components.TextDialog
import kotlinx.coroutines.delay

@Composable
fun SignInScreen() {
    val context = LocalContext.current
    val viewModel = viewModel { SignInViewModel(context.container, Country.ofPhone(context), context.applicationContext) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    var isLinking by rememberSaveable { mutableStateOf(false) }
    if (isLinking) return LinkScreen(onBack = { isLinking = false })
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                val request = state.codeRequest
                if (request == null) PhoneStep(state, viewModel, onLink = { isLinking = true }) else CodeStep(state, request, viewModel)
            }
        }
    }
}

@Composable
private fun PhoneStep(state: SignInState, viewModel: SignInViewModel, onLink: () -> Unit) {
    val context = LocalContext.current
    var isChoosingCountry by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) viewModel.open(context, file)
    }
    Text(stringResource(R.string.sign_in), style = MaterialTheme.typography.headlineMedium)
    Text(
        stringResource(R.string.sign_in_hint),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Surface(
            onClick = { isChoosingCountry = true },
            shape = MaterialTheme.shapes.extraSmall,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.padding(top = 8.dp).height(56.dp),
        ) {
            Row(Modifier.padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${state.country.code} +${state.country.callingCode}", style = MaterialTheme.typography.bodyLarge)
                Icon(Icons.Rounded.ArrowDropDown, stringResource(R.string.country))
            }
        }
        OutlinedTextField(
            state.phone,
            viewModel::setPhone,
            Modifier.weight(1f),
            enabled = !state.isBusy,
            label = { Text(stringResource(R.string.phone_number)) },
            isError = state.error != null && state.phone.isNotEmpty(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions { if (state.canContinue) viewModel.requestCode() },
        )
    }
    ErrorText(state)
    ContinueButton(state) { viewModel.requestCode() }
    OutlinedButton(onLink, Modifier.fillMaxWidth().height(52.dp), enabled = !state.isBusy) {
        Icon(Icons.Rounded.QrCode2, null, Modifier.size(20.dp))
        Text(stringResource(R.string.link_with_code), Modifier.padding(start = 8.dp))
    }
    Text(
        stringResource(R.string.link_with_code_hint),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    TextButton({ picker.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), enabled = !state.isBusy) {
        Text(stringResource(R.string.open_backup))
    }
    state.backup?.let { file ->
        TextDialog(
            stringResource(R.string.password), stringResource(R.string.open),
            onConfirm = { viewModel.restore(context, file, it) }, onDismiss = viewModel::forgetBackup, keyboard = KeyboardType.Password,
        )
    }
    if (isChoosingCountry) CountrySheet(onSelect = viewModel::setCountry, onDismiss = { isChoosingCountry = false })
}

@Composable
private fun CodeStep(state: SignInState, request: CodeRequest, viewModel: SignInViewModel) {
    val focus = remember { FocusRequester() }
    BackHandler { viewModel.changeNumber() }
    LaunchedEffect(request) { focus.requestFocus() }
    Text(request.phone, style = MaterialTheme.typography.headlineMedium)
    Text(
        stringResource(
            when (request.channel) {
                CodeChannel.SMS -> R.string.code_by_sms
                CodeChannel.MISSED_CALL -> R.string.code_by_call
                CodeChannel.OTHER_DEVICE -> R.string.code_on_other_device
                CodeChannel.CARRIER -> R.string.number_checked_by_carrier
            },
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    if (request.channel.codeLength > 0) OutlinedTextField(
        state.code,
        viewModel::setCode,
        Modifier.fillMaxWidth().focusRequester(focus),
        enabled = !state.isBusy,
        label = { Text(stringResource(R.string.code)) },
        isError = state.error != null,
        singleLine = true,
        textStyle = MaterialTheme.typography.headlineSmall,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
    )
    if (request.needsPin) {
        OutlinedTextField(
            state.pin,
            viewModel::setPin,
            Modifier.fillMaxWidth().let { if (request.channel.codeLength == 0) it.focusRequester(focus) else it },
            enabled = !state.isBusy,
            label = { Text(stringResource(R.string.viber_pin)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        )
    }
    ErrorText(state)
    ContinueButton(state, viewModel::confirm)
    OtherWays(request, !state.isBusy, viewModel)
}

@Composable
private fun OtherWays(request: CodeRequest, isEnabled: Boolean, viewModel: SignInViewModel) {
    var secondsLeft by remember(request) { mutableIntStateOf(45) }
    LaunchedEffect(request) {
        while (secondsLeft > 0) {
            delay(1000)
            secondsLeft--
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        val suffix = if (secondsLeft > 0) " ($secondsLeft)" else ""
        TextButton({ viewModel.sendAgain(CodeChannel.SMS) }, enabled = isEnabled && secondsLeft == 0) {
            Text(stringResource(R.string.send_sms) + suffix)
        }
        TextButton({ viewModel.sendAgain(CodeChannel.MISSED_CALL) }, enabled = isEnabled && secondsLeft == 0) {
            Text(stringResource(R.string.call_me) + suffix)
        }
        TextButton(viewModel::changeNumber, enabled = isEnabled) { Text(stringResource(R.string.change_number)) }
    }
}

@Composable
private fun ErrorText(state: SignInState) {
    val error = state.error ?: return
    Text(stringResource(error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ContinueButton(state: SignInState, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().height(52.dp), enabled = state.canContinue) {
        if (state.isBusy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        else Text(stringResource(R.string.next))
    }
}

@Composable
private fun CountrySheet(onSelect: (Country) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val matches = remember(query) {
        Country.all.filter { it.name.contains(query, ignoreCase = true) || it.callingCode.startsWith(query.removePrefix("+")) }
    }
    Sheet(onDismiss) {
        OutlinedTextField(
            query,
            { query = it },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            placeholder = { Text(stringResource(R.string.search)) },
            singleLine = true,
        )
        LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
            items(matches, key = { it.code }) { country ->
                Row(
                    Modifier.fillMaxWidth().clickable { onSelect(country); onDismiss() }.padding(horizontal = 24.dp, vertical = 14.dp),
                ) {
                    Text(country.name)
                    Spacer(Modifier.weight(1f))
                    Text("+${country.callingCode}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
