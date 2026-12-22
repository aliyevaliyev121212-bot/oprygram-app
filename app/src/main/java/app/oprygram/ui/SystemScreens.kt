package app.oprygram.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.oprygram.BuildConfig
import app.oprygram.net.ApiClient
import app.oprygram.net.NotificationDto
import app.oprygram.net.ReleaseMetaDto
import app.oprygram.net.SessionDto
import app.oprygram.net.UserDto
import app.oprygram.net.userMessage
import app.oprygram.session.SessionViewModel
import kotlinx.coroutines.launch

/** Экран 17: Уведомления FocusGram. */
@Composable
fun NotificationsScreen(vm: SessionViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<NotificationDto>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        ApiClient.notifications().onSuccess { list = it }
        vm.refreshNotificationsCount()
    }

    LaunchedEffect(Unit) { load() }

    Scaffold(
        topBar = {
            OpryGramTopBar(
                title = "Уведомления",
                onBack = onBack,
                trailing = {
                    if (list.any { !it.isRead }) {
                        Button(onClick = {
                            scope.launch {
                                ApiClient.markNotificationsRead().onSuccess { status = it; load() }
                            }
                        }) { Text("Прочитать") }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatusBanner(status, isError = false)
            if (list.isEmpty()) {
                SectionCard { Text("Уведомлений пока нет", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                list.forEach { n ->
                    SectionCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                n.title,
                                fontWeight = FontWeight.SemiBold,
                                color = if (!n.isRead) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                            if (!n.isRead) Text("Новое", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                        }
                        Text(n.body, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            n.createdAt.take(19).replace('T', ' '),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** Экран 18: Расширенные настройки в стиле exteraGram, Material You, плагины, восстановление доступа и сессии. */
@Composable
fun SettingsScreen(
    vm: SessionViewModel,
    user: UserDto,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var sessions by remember { mutableStateOf<List<SessionDto>>(emptyList()) }
    var serverHealth by remember { mutableStateOf("Проверка…") }
    var recoveryError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        ApiClient.sessions().onSuccess { sessions = it }
        serverHealth = ApiClient.health().fold(
            onSuccess = { "Подключено · v${it.version}" },
            onFailure = { it.userMessage() },
        )
    }

    Scaffold(topBar = { OpryGramTopBar("Настройки", onBack = onBack) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard {
                Text("Оформление (Telegram Dark & Material You)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                SettingSwitchRow(
                    title = "Material You (Dynamic Color на Android 12+)",
                    checked = vm.dynamicColorEnabled,
                    onCheckedChange = { vm.setDynamicColor(it) },
                )
                SettingSwitchRow(
                    title = "Компактный режим списков и чатов",
                    checked = vm.compactChatMode,
                    onCheckedChange = { vm.setCompactChat(it) },
                )
                SettingSwitchRow(
                    title = "Показывать секунды во времени сообщений",
                    checked = vm.showSecondsInTime,
                    onCheckedChange = { vm.setShowSeconds(it) },
                )
                SettingSwitchRow(
                    title = "Скрывать виртуальные номера в профиле",
                    checked = vm.hideVirtualNumbers,
                    onCheckedChange = { vm.setHideNumbers(it) },
                )
            }

            SectionCard {
                Text("Чаты и Python-плагины (exteraGram)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                SettingSwitchRow(
                    title = "Push-уведомления о событиях",
                    checked = vm.pushAlertsEnabled,
                    onCheckedChange = { vm.setPushAlerts(it) },
                )
                SettingSwitchRow(
                    title = "Отправка сообщений по клавише Enter",
                    checked = vm.sendOnEnter,
                    onCheckedChange = { vm.setSendOnEnterMode(it) },
                )
                SettingSwitchRow(
                    title = "Включить движок Python-плагинов (Chaquopy)",
                    checked = vm.pluginsEnabled,
                    onCheckedChange = { vm.setPluginsEngine(it) },
                )
                Button(
                    onClick = { onNavigate(AppRoute.Plugins) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Открыть менеджер Python-плагинов (.py)") }
            }

            SectionCard {
                Text("Восстановление доступа", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Telegram ID: ${if (user.telegramLinked) "привязан (FocusGram AUTH BOT)" else "не привязан"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Резервный recovery-ключ: ${if (user.hasRecoveryKey) "настроен" else "ещё не выпущен"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                StatusBanner(recoveryError, isError = true)
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            recoveryError = null
                            ApiClient.regenerateRecoveryKey().fold(
                                onSuccess = {
                                    vm.showRecoveryKeyDialog(it.recoveryKey)
                                    vm.refreshUser()
                                },
                                onFailure = { recoveryError = it.userMessage() },
                            )
                        }
                    },
                ) { Text("Выпустить новый recovery-ключ") }
            }

            SectionCard {
                Text("Сервер и связь", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("URL: ${ApiClient.baseUrl}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Статус: $serverHealth", color = MaterialTheme.colorScheme.primary)
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            serverHealth = ApiClient.health().fold(
                                onSuccess = { "Подключено · v${it.version}" },
                                onFailure = { it.userMessage() },
                            )
                        }
                    },
                ) { Text("Проверить соединение") }
            }

            SectionCard {
                Text("Безопасные сессии (${sessions.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                sessions.forEach { s ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text(s.deviceInfo + if (s.current) " (текущая)" else "", fontWeight = FontWeight.Medium)
                            Text(
                                "Создана ${s.createdAt.take(10)} · до ${s.expiresAt.take(10)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider()
                }
                Button(onClick = { vm.logoutAll() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Завершить все сессии")
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** Экран 19: Информация о приложении FocusGram и проверка обновлений APK. */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    var releases by remember { mutableStateOf<List<ReleaseMetaDto>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        ApiClient.releases().fold(
            onSuccess = { releases = it },
            onFailure = { error = it.userMessage() },
        )
    }

    Scaffold(topBar = { OpryGramTopBar("О приложении", onBack = onBack) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard {
                Text("FocusGram", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                Text("Версия приложения: ${BuildConfig.VERSION_NAME} (код ${BuildConfig.VERSION_CODE})")
                Text("Сервер: ${ApiClient.baseUrl}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "Самостоятельный мессенджер и цифровая экосистема: личные чаты, группы, каналы, виртуальные номера, FocusGram STARS, подарки/NFT, Marketplace и Python-плагины.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard {
                Text("Официальные APK-релизы (FocusGram APK BOT)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                StatusBanner(error, isError = true)
                if (releases.isEmpty() && error == null) {
                    Text("История релизов пуста", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    releases.forEach { r ->
                        Text(
                            "v${r.versionName} (сборка ${r.versionCode}) · ${formatBytes(r.sizeBytes)}",
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text("SHA-256: ${r.sha256}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (r.notes.isNotBlank()) Text(r.notes, style = MaterialTheme.typography.bodySmall)
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
