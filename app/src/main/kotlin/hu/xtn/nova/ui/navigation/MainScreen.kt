package hu.xtn.nova.ui.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import hu.xtn.nova.R
import hu.xtn.nova.ui.AppIntent
import hu.xtn.nova.ui.AppIntentHandler
import hu.xtn.nova.ui.AskForPermissions
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.NovaUriHandler
import hu.xtn.nova.ui.calls.CurrentCallBar
import hu.xtn.nova.ui.calls.callsScreen
import hu.xtn.nova.ui.chats.chatsScreens
import hu.xtn.nova.ui.conversation.conversationScreens
import hu.xtn.nova.ui.info.infoScreens
import hu.xtn.nova.ui.people.peopleScreens
import hu.xtn.nova.ui.search.searchScreen
import hu.xtn.nova.ui.settings.settingsScreens

private class Tab(val route: Any, val label: Int, val icon: ImageVector)

private val Tabs = listOf(
    Tab(ChatsRoute, R.string.tab_chats, Icons.Rounded.ChatBubble),
    Tab(CallsRoute, R.string.tab_calls, Icons.Rounded.Call),
    Tab(ContactsRoute, R.string.tab_contacts, Icons.Rounded.Person),
    Tab(SettingsRoute, R.string.tab_settings, Icons.Rounded.Settings),
)

@Composable
fun MainScreen(intent: AppIntent?, onIntent: (AppIntent?) -> Unit) {
    val navController = rememberNavController()
    val browser = LocalUriHandler.current
    CompositionLocalProvider(LocalUriHandler provides remember(browser) { NovaUriHandler(browser, onIntent) }) {
        Screens(navController)
        AppIntentHandler(intent, navController, onHandled = { onIntent(null) })
    }
    AskForPermissions()
}

@Composable
private fun Screens(navController: NavHostController) {
    val destination = navController.currentBackStackEntryAsState().value?.destination
    val currentTab = Tabs.firstOrNull { destination?.hasRoute(it.route::class) == true }
    Surface(color = MaterialTheme.colorScheme.background) {
        Column {
            val call by LocalSession.current.calls.current.collectAsStateWithLifecycle()
            call?.let { CurrentCallBar(it) }
            NavHost(
                navController,
                startDestination = ChatsRoute,
                modifier = Modifier.weight(1f)
                    .then(if (call != null) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)
                    .then(if (currentTab != null) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier),
                enterTransition = { fadeIn(tween(150)) },
                exitTransition = { fadeOut(tween(100)) },
            ) {
                chatsScreens(navController)
                conversationScreens(navController)
                infoScreens(navController)
                peopleScreens(navController)
                callsScreen(navController)
                searchScreen(navController)
                settingsScreens(navController)
            }
            if (currentTab != null) TabBar(currentTab) { navController.openTab(it.route) }
        }
    }
}

@Composable
private fun TabBar(current: Tab, onSelect: (Tab) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Tabs.forEach { tab ->
            NavigationBarItem(
                selected = tab === current,
                onClick = { onSelect(tab) },
                icon = { Icon(tab.icon, null) },
                label = { Text(stringResource(tab.label), maxLines = 1) },
            )
        }
    }
}

/**
 * Opens a tab as it was left. The chats lie below all other tabs, so they only need to be uncovered: to restore them would
 * bring back what was just taken off them, and the tab would seem dead.
 */
fun NavController.openTab(route: Any) {
    if (route == ChatsRoute) {
        popBackStack<ChatsRoute>(inclusive = false, saveState = true)
    } else {
        navigate(route) {
            popUpTo<ChatsRoute> { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
}
