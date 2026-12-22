package app.oprygram.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.oprygram.net.UserDto
import app.oprygram.session.SessionState
import app.oprygram.session.SessionViewModel

sealed interface AppRoute {
    data object Home : AppRoute
    data object Chats : AppRoute
    data class ChatDetail(val chatId: Long, val title: String) : AppRoute
    data class RoomDetail(val roomId: Long, val title: String) : AppRoute
    data object UserSearch : AppRoute
    data object NumberPicker : AppRoute
    data object Stars : AppRoute
    data object Premium : AppRoute
    data object Gifts : AppRoute
    data object Collections : AppRoute
    data object Inventory : AppRoute
    data object Marketplace : AppRoute
    data object BotCatalog : AppRoute
    data object Notifications : AppRoute
    data object Settings : AppRoute
    data object Plugins : AppRoute
    data object About : AppRoute
    data object Profile : AppRoute
    data object Owner : AppRoute
    data object Admin : AppRoute
}

private enum class MainTab(val title: String, val icon: ImageVectorProxy, val route: AppRoute)

@Composable
fun RootScreen(vm: SessionViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    when (val s = state) {
        SessionState.Loading -> SplashScreen()
        SessionState.LoggedOut -> AuthScreen(vm)
        is SessionState.Failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(24.dp),
            ) {
                Text(s.message)
                Button(onClick = { vm.restore() }, modifier = Modifier.fillMaxWidth()) { Text("Повторить") }
                OutlinedButton(onClick = { vm.logout() }, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
            }
        }
        is SessionState.LoggedIn -> AuthenticatedShell(vm, s.user)
    }
}

private data class NavTab(val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val route: AppRoute)

@Composable
private fun AuthenticatedShell(vm: SessionViewModel, user: UserDto) {
    val clipboard = LocalClipboardManager.current
    val tabs = remember(user.role) {
        buildList {
            add(NavTab("Главная", Icons.Filled.Home, AppRoute.Home))
            add(NavTab("Чаты", Icons.Filled.Chat, AppRoute.Chats))
            add(NavTab("Маркет", Icons.Filled.Storefront, AppRoute.Marketplace))
            add(NavTab("Подарки", Icons.Filled.Apps, AppRoute.Gifts))
            add(NavTab("Профиль", Icons.Filled.Person, AppRoute.Profile))
            if (user.role == "OWNER") add(NavTab("OWNER", Icons.Filled.AdminPanelSettings, AppRoute.Owner))
            if (user.role == "ADMIN") add(NavTab("ADMIN", Icons.Filled.AdminPanelSettings, AppRoute.Admin))
        }
    }
    val backStack = remember { mutableStateListOf<AppRoute>(AppRoute.Home) }
    val current = backStack.lastOrNull() ?: AppRoute.Home

    fun navigate(route: AppRoute) {
        val isRootTab = tabs.any { it.route == route }
        if (isRootTab) {
            backStack.clear()
            backStack.add(route)
        } else {
            backStack.add(route)
        }
    }

    fun pop() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }

    val showBottomBar = tabs.any { it.route == current }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = tab.route == current,
                            onClick = { navigate(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = tab.title) },
                            label = { Text(tab.title, maxLines = 1) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (val r = current) {
                AppRoute.Home -> HomeScreen(vm, user, ::navigate)
                AppRoute.Chats -> ChatsScreen(
                    onOpenChat = { id, title -> navigate(AppRoute.ChatDetail(id, title)) },
                    onOpenRoom = { id, title -> navigate(AppRoute.RoomDetail(id, title)) },
                    onOpenSearch = { navigate(AppRoute.UserSearch) },
                )
                is AppRoute.ChatDetail -> ChatDetailScreen(vm, r.chatId, r.title, user, ::pop)
                is AppRoute.RoomDetail -> RoomDetailScreen(vm, r.roomId, r.title, user, ::pop)
                AppRoute.UserSearch -> UserSearchScreen(
                    onBack = ::pop,
                    onOpenChat = { id, title ->
                        pop()
                        navigate(AppRoute.ChatDetail(id, title))
                    },
                )
                AppRoute.NumberPicker -> NumberPickerScreen(vm, user, ::pop)
                AppRoute.Stars -> StarsScreen(vm, user, ::pop)
                AppRoute.Premium -> PremiumScreen(vm, user, ::pop)
                AppRoute.Gifts -> GiftsScreen(vm, ::pop)
                AppRoute.Collections -> CollectionsScreen(::pop)
                AppRoute.Inventory -> InventoryScreen(::pop)
                AppRoute.Marketplace -> MarketplaceScreen(vm, user)
                AppRoute.BotCatalog -> BotCatalogScreen(::pop)
                AppRoute.Notifications -> NotificationsScreen(vm, ::pop)
                AppRoute.Settings -> SettingsScreen(vm, user, ::navigate, ::pop)
                AppRoute.Plugins -> PluginsScreen(vm, ::pop)
                AppRoute.About -> AboutScreen(::pop)
                AppRoute.Profile -> ProfileScreen(vm, user, ::navigate)
                AppRoute.Owner -> if (user.role == "OWNER") OwnerScreen() else HomeScreen(vm, user, ::navigate)
                AppRoute.Admin -> if (user.role == "ADMIN") AdminScreen() else HomeScreen(vm, user, ::navigate)
            }
        }
    }

    vm.welcomeBanner?.let { bannerText ->
        AlertDialog(
            onDismissRequest = { vm.dismissWelcomeBanner() },
            title = { Text("FocusGram", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) },
            text = { Text(bannerText, style = MaterialTheme.typography.bodyLarge) },
            confirmButton = {
                Button(onClick = { vm.dismissWelcomeBanner() }) { Text("Отлично") }
            },
        )
    }

    vm.pendingRecoveryKey?.let { key ->
        var copied by remember(key) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { vm.dismissRecoveryKey() },
            title = { Text("Резервный ключ доступа", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Сохраните этот ключ в надёжном месте. С его помощью можно восстановить пароль без привязанного Telegram ID:",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        key,
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (copied) {
                        Text("Ключ скопирован в буфер обмена", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { vm.dismissRecoveryKey() }) { Text("Я сохранил") }
            },
            dismissButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(key))
                    copied = true
                }) { Text("Скопировать") }
            },
        )
    }
}

private typealias ImageVectorProxy = androidx.compose.ui.graphics.vector.ImageVector
