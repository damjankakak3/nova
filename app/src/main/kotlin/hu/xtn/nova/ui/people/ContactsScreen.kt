package hu.xtn.nova.ui.people

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import hu.xtn.nova.AccountSession
import hu.xtn.nova.R
import hu.xtn.nova.account.Country
import hu.xtn.nova.ui.Requests
import hu.xtn.nova.ui.components.EmptyState
import hu.xtn.nova.ui.conversation.SheetRow
import hu.xtn.nova.ui.conversation.start
import hu.xtn.nova.ui.navigation.AddMembersRoute
import hu.xtn.nova.ui.navigation.ContactsRoute
import hu.xtn.nova.ui.navigation.ConversationRoute
import hu.xtn.nova.ui.navigation.NewGroupRoute
import hu.xtn.nova.ui.rememberSnackbar
import hu.xtn.nova.ui.sessionViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn

fun NavGraphBuilder.peopleScreens(navController: NavController) {
    composable<ContactsRoute> { ContactsScreen(navController) }
    composable<NewGroupRoute> { NewGroupScreen(navController) }
    composable<AddMembersRoute> { AddMembersScreen(it.toRoute<AddMembersRoute>().chatId, navController) }
}

class ContactsViewModel(private val session: AccountSession, private val country: Country) : ViewModel() {
    private val _opened = Channel<Long>(Channel.CONFLATED)
    private val _unknownNumber = MutableStateFlow<String?>(null)

    val requests = Requests(viewModelScope)

    /** Chats to go to. */
    val opened = _opened.receiveAsFlow()

    /** A number that turned out not to be on Viber. */
    val unknownNumber = _unknownNumber.asStateFlow()

    /** Null until the database has answered. */
    val contacts = session.database.contacts().observeKnown().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun open(memberId: String) = requests.run { _opened.send(session.chats.openDirect(memberId)) }

    fun openNumber(input: String) = requests.run {
        val number = country.parse(input) ?: return@run requests.fail(R.string.not_on_viber)
        val contact = session.contacts.lookUp(number.international)
        if (contact == null) _unknownNumber.value = number.international else _opened.send(session.chats.openDirect(contact.memberId))
    }

    fun forgetUnknownNumber() {
        _unknownNumber.value = null
    }

    fun join(link: String) = requests.run { _opened.send(session.groups.join(link.trim())) }

    fun readAddressBook() = requests.run { session.contacts.syncAddressBook() }
}

private enum class Input { NUMBER, LINK }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactsScreen(navController: NavController) {
    val context = LocalContext.current
    val viewModel = sessionViewModel { ContactsViewModel(it, Country.ofPhone(context)) }
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val unknownNumber by viewModel.unknownNumber.collectAsStateWithLifecycle()
    val snackbar = viewModel.requests.rememberSnackbar()
    var query by rememberSaveable { mutableStateOf("") }
    var input by remember { mutableStateOf<Input?>(null) }
    var canRead by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canRead = it
        if (it) viewModel.readAddressBook()
    }
    LaunchedEffect(viewModel) { viewModel.opened.collect { navController.navigate(ConversationRoute(it)) } }

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.tab_contacts)) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SearchField(query, { query = it }, Modifier.padding(horizontal = 16.dp))
            LazyColumn(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    item { SheetRow(Icons.Outlined.GroupAdd, stringResource(R.string.new_group)) { navController.navigate(NewGroupRoute) } }
                    item { SheetRow(Icons.Outlined.Dialpad, stringResource(R.string.phone_number)) { input = Input.NUMBER } }
                    item { SheetRow(Icons.Outlined.Link, stringResource(R.string.join_by_link)) { input = Input.LINK } }
                }
                items(contacts.orEmpty().matching(query), key = { it.memberId }) { contact ->
                    PersonRow(contact, Modifier.clickable { viewModel.open(contact.memberId) }, contact.phone)
                }
                if (!canRead) item {
                    Button({ permission.launch(Manifest.permission.READ_CONTACTS) }, Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(stringResource(R.string.show_address_book))
                    }
                } else if (contacts?.isEmpty() == true) item {
                    EmptyState(Icons.Rounded.PersonOutline, stringResource(R.string.no_contacts))
                }
            }
        }
    }
    when (input) {
        null -> Unit
        Input.NUMBER -> InputDialog(R.string.phone_number, KeyboardType.Phone, viewModel::openNumber) { input = null }
        Input.LINK -> InputDialog(R.string.invite_link, KeyboardType.Uri, viewModel::join) { input = null }
    }
    unknownNumber?.let { number -> InviteDialog(number, viewModel::forgetUnknownNumber) }
}

@Composable
private fun InviteDialog(number: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val invitation = stringResource(R.string.invitation, "https://www.viber.com/download/")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(number) },
        text = { Text(stringResource(R.string.not_on_viber)) },
        confirmButton = {
            TextButton({
                onDismiss()
                context.start(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).putExtra("sms_body", invitation))
            }) { Text(stringResource(R.string.invite_by_sms)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun InputDialog(label: Int, keyboard: KeyboardType, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            OutlinedTextField(
                text, { text = it }, label = { Text(stringResource(label)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            )
        },
        confirmButton = {
            TextButton({ onDismiss(); onDone(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.next)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
