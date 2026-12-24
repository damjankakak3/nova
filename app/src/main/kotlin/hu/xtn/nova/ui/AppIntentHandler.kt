package hu.xtn.nova.ui

import android.net.Uri
import android.util.Log
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import hu.xtn.nova.AccountSession
import hu.xtn.nova.R
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.ui.chats.ChatPicker
import hu.xtn.nova.ui.navigation.ChatsRoute
import hu.xtn.nova.ui.navigation.ConversationRoute
import java.io.IOException
import kotlinx.coroutines.launch

/** Carries out [intent], after asking the user where that is necessary. */
@Composable
fun AppIntentHandler(intent: AppIntent?, navController: NavController, onHandled: () -> Unit) {
    val session = LocalSession.current
    val openChat = { chatId: Long -> navController.navigate(ConversationRoute(chatId)) { popUpTo<ChatsRoute>() } }
    when (intent) {
        null -> Unit
        is AppIntent.OpenChat -> LaunchedEffect(intent) {
            openChat(intent.chatId)
            onHandled()
        }
        is AppIntent.Share -> ChatPicker(
            onPicked = { chatIds ->
                session.launch { session.share(intent, chatIds) }
                chatIds.singleOrNull()?.let(openChat)
            },
            onDismiss = onHandled,
        )
        is AppIntent.JoinGroup -> JoinDialog(intent.link, openChat, onHandled)
    }
}

private suspend fun AccountSession.share(shared: AppIntent.Share, chatIds: List<Long>) {
    var text = shared.text
    for (file in shared.files) {
        val attachment = try {
            preparer.prepare(file, caption = text)
        } catch (failure: IOException) {
            Log.w("Nova", "a shared file cannot be read", failure)
            continue
        }
        if (attachment.content is MessageContent.Photo || attachment.content is MessageContent.Video) text = ""
        chatIds.forEach { chats.send(it, attachment) }
    }
    if (text.isNotEmpty()) chatIds.forEach { chats.sendText(it, text) }
}

@Composable
private fun JoinDialog(link: String, onJoined: (chatId: Long) -> Unit, onDismiss: () -> Unit) {
    val session = LocalSession.current
    val scope = rememberCoroutineScope()
    val requests = remember { Requests(scope) }
    var error by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) { requests.errors.collect { error = it } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.join_group_question)) },
        text = { Text(error?.let { stringResource(it) } ?: link) },
        confirmButton = {
            TextButton({ requests.run { onJoined(session.groups.join(link)); onDismiss() } }) { Text(stringResource(R.string.join)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Opens links to Viber groups here and all others in the browser. */
class NovaUriHandler(private val browser: UriHandler, private val onIntent: (AppIntent) -> Unit) : UriHandler {
    override fun openUri(uri: String) {
        val intent = AppIntent.ofLink(Uri.parse(uri))
        if (intent != null) onIntent(intent) else runCatching { browser.openUri(uri) } // there may be no browser
    }
}
