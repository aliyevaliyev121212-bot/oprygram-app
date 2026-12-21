package app.oprygram.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.oprygram.net.AdminUserDto
import app.oprygram.net.ApiClient
import app.oprygram.net.GiftModelDto
import app.oprygram.net.UserDto
import app.oprygram.net.userMessage
import app.oprygram.ui.theme.CrimsonErr
import kotlinx.coroutines.launch

/** Экран ADMIN: только те действия, которые OWNER явно разрешил в /api/owner/admins/permissions. */
@Composable
fun AdminScreen() {
    val scope = rememberCoroutineScope()
    var me by remember { mutableStateOf<AdminUserDto?>(null) }
    var users by remember { mutableStateOf<List<UserDto>>(emptyList()) }
    var models by remember { mutableStateOf<List<GiftModelDto>>(emptyList()) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("1000") }
    var modelId by rememberSaveable { mutableStateOf("") }
    var reason by rememberSaveable { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun report(result: Result<String>) {
        isError = result.isFailure
        status = result.fold({ it }, { it.userMessage() })
    }

    LaunchedEffect(Unit) {
        ApiClient.adminMe().onSuccess { me = it }
        ApiClient.adminUsers("").onSuccess { users = it }
        ApiClient.giftModels().onSuccess { models = it }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("ADMIN-панель", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        val p = me?.permissions
        Text(
            "Права: бан ${if (p?.canBan == true) "да" else "нет"} · разбан ${if (p?.canUnban == true) "да" else "нет"} · " +
                "звёзды ${if (p?.canGrantStars == true) "да" else "нет"} · подарки ${if (p?.canGrantGift == true) "да" else "нет"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text("OWNER не получает эти права автоматически — они выдаются отдельно.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        HorizontalDivider()

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Поиск пользователя") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            enabled = !busy,
            onClick = {
                busy = true
                scope.launch {
                    ApiClient.adminUsers(query.trim())
                        .onSuccess { users = it; status = "Найдено: ${it.size}" }
                        .onFailure { isError = true; status = it.userMessage() }
                    busy = false
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (busy) "Поиск…" else "Найти") }

        OutlinedTextField(
            value = selected,
            onValueChange = { selected = it.trim() },
            label = { Text("Выбранный пользователь") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = amount,
                onValueChange = { amount = it.filter { c -> c.isDigit() } },
                label = { Text("Звёзды") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = modelId,
                onValueChange = { modelId = it.filter { c -> c.isDigit() } },
                label = { Text("ID подарка") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedTextField(
            value = reason,
            onValueChange = { reason = it },
            label = { Text("Причина бана (необязательно)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                enabled = !busy && p?.canGrantStars == true && selected.isNotBlank() && amount.toLongOrNull() != null,
                onClick = {
                    busy = true
                    scope.launch {
                        report(ApiClient.adminGrantStars(selected, amount.toLongOrNull() ?: 0L))
                        busy = false
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text("Выдать звёзды") }

            Button(
                enabled = !busy && p?.canGrantGift == true && selected.isNotBlank() && modelId.toLongOrNull() != null,
                onClick = {
                    busy = true
                    scope.launch {
                        report(ApiClient.adminGrantGift(selected, modelId.toLongOrNull() ?: 0L))
                        busy = false
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text("Выдать подарок") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                enabled = !busy && p?.canBan == true && selected.isNotBlank(),
                onClick = {
                    busy = true
                    scope.launch {
                        report(ApiClient.adminBanUser(selected, reason.takeIf { it.isNotBlank() }))
                        busy = false
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text("Заблокировать") }

            OutlinedButton(
                enabled = !busy && p?.canUnban == true && selected.isNotBlank(),
                onClick = {
                    busy = true
                    scope.launch {
                        report(ApiClient.adminUnbanUser(selected))
                        busy = false
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text("Разблокировать") }
        }

        status?.let {
            Text(it, color = if (isError) CrimsonErr else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        }

        HorizontalDivider()
        Text("Пользователи (${users.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        users.take(80).forEach { u ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("${u.displayName.ifBlank { u.username }} · @${u.username}", fontWeight = FontWeight.Medium)
                Text(
                    "ID ${u.id} · ${u.role} · ${u.stars} звёзд" + if (u.isBanned) " · ЗАБЛОКИРОВАН" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (u.isBanned) CrimsonErr else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = { selected = u.username }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (selected == u.username) "Выбран ✔" else "Выбрать")
                }
            }
            HorizontalDivider()
        }

        HorizontalDivider()
        Text("Модели подарков (${models.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        models.take(30).forEach { m ->
            Text("ID ${m.id} · ${m.name} · ${m.rarity} · ${m.priceStars ?: "—"} звёзд", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
