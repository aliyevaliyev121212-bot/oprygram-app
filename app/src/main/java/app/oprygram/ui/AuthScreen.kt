package app.oprygram.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.oprygram.net.ApiClient
import app.oprygram.net.VerifyCodeRequest
import app.oprygram.net.userMessage
import app.oprygram.session.SessionViewModel
import app.oprygram.ui.theme.StarGold
import kotlinx.coroutines.launch

/**
 * Экран регистрации, авторизации и восстановления доступа FocusGram:
 * - Классический вход / регистрация с бесплатным виртуальным номером (+1, +52, +222)
 * - Авторизация через FocusGram AUTH BOT (виртуальный номер + одноразовый код)
 * - Восстановление доступа по резервному recovery-ключу или через привязанный Telegram ID.
 */
@Composable
fun AuthScreen(vm: SessionViewModel) {
    var modeTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Авторизация, 1 = Регистрация, 2 = Восстановление
    var useAuthBot by rememberSaveable { mutableStateOf(false) }
    var recoverViaTelegram by rememberSaveable { mutableStateOf(false) }

    var login by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var displayName by rememberSaveable { mutableStateOf("") }
    var region by rememberSaveable { mutableStateOf<String?>("+1") }

    // AUTH BOT одноразовый код
    var virtualNumber by rememberSaveable { mutableStateOf("") }
    var otpCode by rememberSaveable { mutableStateOf("") }
    var codeRequested by rememberSaveable { mutableStateOf(false) }

    // Восстановление доступа
    var recoveryKey by rememberSaveable { mutableStateOf("") }
    var newPassword by rememberSaveable { mutableStateOf("") }
    var resetCode by rememberSaveable { mutableStateOf("") }
    var resetCodeSent by rememberSaveable { mutableStateOf(false) }

    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { vm.loadRegions() }
    val freeRegions = vm.regions.filter { it.priceStars == 0L }
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Text("FocusGram", style = MaterialTheme.typography.headlineLarge, color = primary)
        Text(
            "Независимый мессенджер · собственные аккаунты и виртуальные номера",
            style = MaterialTheme.typography.bodyMedium,
            color = muted,
        )

        TabRow(selectedTabIndex = modeTab) {
            Tab(selected = modeTab == 0, onClick = { modeTab = 0; error = null; info = null }, text = { Text("Вход") })
            Tab(selected = modeTab == 1, onClick = { modeTab = 1; error = null; info = null }, text = { Text("Регистрация") })
            Tab(selected = modeTab == 2, onClick = { modeTab = 2; error = null; info = null }, text = { Text("Сброс") })
        }

        if (modeTab == 2) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !recoverViaTelegram,
                    onClick = { recoverViaTelegram = false; error = null; info = null },
                    label = { Text("Recovery-ключ") },
                )
                FilterChip(
                    selected = recoverViaTelegram,
                    onClick = { recoverViaTelegram = true; error = null; info = null },
                    label = { Text("Telegram ID") },
                )
            }

            if (!recoverViaTelegram) {
                SectionCard {
                    Text(
                        "Введите логин (или виртуальный номер) и резервный ключ вида OPRY-XXXX-XXXX-XXXX-XXXX, выданный при регистрации.",
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                }
                OutlinedTextField(
                    value = login,
                    onValueChange = { login = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Username или виртуальный номер") },
                )
                OutlinedTextField(
                    value = recoveryKey,
                    onValueChange = { recoveryKey = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Резервный recovery-ключ") },
                )
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { newPassword = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Новый пароль (от 8 символов)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                StatusBanner(info, isError = false)
                StatusBanner(error, isError = true)
                Button(
                    enabled = !busy && login.isNotBlank() && recoveryKey.isNotBlank() && newPassword.length >= 8,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        busy = true; error = null
                        scope.launch {
                            error = vm.recoverByKey(login, recoveryKey, newPassword)
                            busy = false
                        }
                    },
                ) { Text(if (busy) "Восстановление…" else "Сменить пароль и войти") }
            } else {
                SectionCard {
                    Text(
                        "Если к аккаунту привязан Telegram ID (через FocusGram AUTH BOT), запросите 6-значный код сброса пароля.",
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                }
                OutlinedTextField(
                    value = login,
                    onValueChange = { login = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Username, виртуальный номер или Telegram ID") },
                )
                OutlinedButton(
                    enabled = !busy && login.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        busy = true; error = null; info = null
                        scope.launch {
                            ApiClient.recoverTelegramRequest(login.trim()).fold(
                                onSuccess = { info = it; resetCodeSent = true },
                                onFailure = { error = it.userMessage() },
                            )
                            busy = false
                        }
                    },
                ) { Text(if (resetCodeSent) "Отправить код повторно" else "Отправить код в AUTH BOT") }

                OutlinedTextField(
                    value = resetCode,
                    onValueChange = { resetCode = it.filter(Char::isDigit).take(6) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("6-значный код из AUTH BOT") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { newPassword = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Новый пароль (от 8 символов)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                StatusBanner(info, isError = false)
                StatusBanner(error, isError = true)
                Button(
                    enabled = !busy && login.isNotBlank() && resetCode.length == 6 && newPassword.length >= 8,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        busy = true; error = null
                        scope.launch {
                            error = vm.recoverByTelegramConfirm(login, resetCode, newPassword)
                            busy = false
                        }
                    },
                ) { Text(if (busy) "Проверка…" else "Сбросить пароль и войти") }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !useAuthBot, onClick = { useAuthBot = false; error = null }, label = { Text("Логин и пароль") })
                FilterChip(selected = useAuthBot, onClick = { useAuthBot = true; error = null }, label = { Text("FocusGram AUTH BOT") })
            }

            if (modeTab == 1) {
                SectionCard {
                    Text("Приветственный бонус: 1000 STARS", style = MaterialTheme.typography.titleSmall, color = StarGold, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Начисляется сервером один раз при создании нового аккаунта. После регистрации также выдаётся резервный ключ доступа.",
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                }
            }

            if (!useAuthBot) {
                OutlinedTextField(
                    value = login,
                    onValueChange = { login = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (modeTab == 1) "Уникальный username (a-z, 0-9, _)" else "Username или виртуальный номер +…") },
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Пароль (от 8 символов)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                if (modeTab == 1 && freeRegions.isNotEmpty()) {
                    Text("Бесплатный виртуальный номер", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        freeRegions.forEach { r ->
                            FilterChip(selected = region == r.code, onClick = { region = r.code }, label = { Text(r.code) })
                        }
                        FilterChip(selected = region == null, onClick = { region = null }, label = { Text("Позже") })
                    }
                    Text("Платный номер +888 можно выбрать и купить после входа в разделе «Номера».", style = MaterialTheme.typography.bodySmall, color = muted)
                }
                StatusBanner(info, isError = false)
                StatusBanner(error, isError = true)
                Button(
                    enabled = !busy && login.isNotBlank() && password.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        busy = true; error = null
                        scope.launch {
                            error = if (modeTab == 1) vm.register(login, password, region) else vm.login(login, password)
                            busy = false
                        }
                    },
                ) { Text(if (busy) "Подождите…" else if (modeTab == 1) "Создать аккаунт (+1000 ★)" else "Войти") }
            } else {
                SectionCard {
                    Text(
                        if (modeTab == 1) "1. Получите виртуальный номер в FocusGram AUTH BOT\n2. Введите его ниже и запросите код\n3. Введите код из AUTH BOT — аккаунт создастся с бонусом 1000 STARS"
                        else "Введите привязанный виртуальный номер FocusGram и получите одноразовый код в AUTH BOT.",
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                }
                OutlinedTextField(
                    value = virtualNumber,
                    onValueChange = { virtualNumber = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Виртуальный номер (например +1… или +222…)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                )
                OutlinedButton(
                    enabled = !busy && virtualNumber.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        busy = true; error = null; info = null
                        scope.launch {
                            val purpose = if (modeTab == 1) "REGISTER" else "LOGIN"
                            ApiClient.requestAuthCode(virtualNumber.trim(), purpose).fold(
                                onSuccess = { info = it; codeRequested = true },
                                onFailure = { error = it.userMessage() },
                            )
                            busy = false
                        }
                    },
                ) { Text(if (codeRequested) "Отправить код повторно" else "Получить код в AUTH BOT") }

                OutlinedTextField(
                    value = otpCode,
                    onValueChange = { otpCode = it.filter(Char::isDigit).take(6) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Одноразовый 6-значный код FocusGram") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                if (modeTab == 1) {
                    OutlinedTextField(
                        value = login,
                        onValueChange = { login = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Username (a-z, 0-9, _)") },
                    )
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Имя профиля (необязательно)") },
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Пароль (от 8 символов)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                }
                StatusBanner(info, isError = false)
                StatusBanner(error, isError = true)
                Button(
                    enabled = !busy && virtualNumber.isNotBlank() && otpCode.length == 6 && (modeTab == 0 || (login.isNotBlank() && password.length >= 8)),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        busy = true; error = null
                        scope.launch {
                            val req = VerifyCodeRequest(
                                virtualNumber = virtualNumber.trim(),
                                code = otpCode,
                                username = if (modeTab == 1) login.trim() else null,
                                password = if (modeTab == 1) password else null,
                                displayName = if (modeTab == 1) displayName.trim() else null,
                            )
                            error = vm.verifyAuthCode(req)
                            busy = false
                        }
                    },
                ) { Text(if (busy) "Проверка…" else if (modeTab == 1) "Подтвердить и создать аккаунт" else "Войти по коду") }
            }

            if (modeTab == 0) {
                TextButton(onClick = { modeTab = 2; error = null; info = null }) {
                    Text("Забыли пароль? Восстановить доступ")
                }
            }
        }

        TextButton(onClick = { modeTab = if (modeTab == 0) 1 else 0; error = null; info = null }) {
            Text(if (modeTab == 1) "Уже есть аккаунт? Войти" else "Нет аккаунта? Регистрация (+1000 ★)")
        }
    }
}
