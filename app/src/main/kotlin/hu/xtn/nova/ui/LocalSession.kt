package hu.xtn.nova.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import hu.xtn.nova.AccountSession

/** The signed-in account's services. Available on every screen except sign-in. */
val LocalSession = staticCompositionLocalOf<AccountSession> { error("not signed in") }

/** The screen's view model, built from the session: `sessionViewModel { ChatsViewModel(it.database.chats()) }`. */
@Composable
inline fun <reified VM : ViewModel> sessionViewModel(
    crossinline create: CreationExtras.(session: AccountSession) -> VM,
): VM {
    val session = LocalSession.current
    return viewModel(factory = viewModelFactory { initializer { create(session) } })
}
