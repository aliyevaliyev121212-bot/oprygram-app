package app.oprygram.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.oprygram.net.ApiClient
import app.oprygram.net.CreateRoomRequest
import app.oprygram.net.GiftItemDto
import app.oprygram.net.RoomDetailDto
import app.oprygram.net.RoomDto
import app.oprygram.net.RoomMessageDto
import app.oprygram.net.SendRoomMessageRequest
import app.oprygram.net.UserDto
import app.oprygram.net.userMessage
import app.oprygram.plugins.PluginManager
import app.oprygram.session.SessionViewModel
import app.oprygram.ui.theme.CrimsonErr
import app.oprygram.ui.theme.StarGold
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import java.util.UUID

/** Экран переписки в группе или чтения/публикации в канале. */
@Composable
fun RoomDetailScreen(
    vm: SessionViewModel,
    roomId: Long,
    initialTitle: String,
    currentUser: UserDto,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var detail by remember { mutableStateOf<RoomDetailDto?>(null) }
    var messages by remember { mutableStateOf<List<RoomMessageDto>>(emptyList()) }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var uploading by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var showGiftDialog by remember { mutableStateOf(false) }
    var myInventory by remember { mutableStateOf<List<GiftItemDto>>(emptyList()) }

    suspend fun loadRoom() {
        ApiClient.roomDetail(roomId).fold(
            onSuccess = { detail = it },
            onFailure = { error = it.userMessage() },
        )
        ApiClient.roomMessages(roomId).fold(
            onSuccess = {
                messages = it
                ApiClient.markRoomRead(roomId)
            },
            onFailure = { error = it.userMessage() },
        )
    }

    LaunchedEffect(roomId) { loadRoom() }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    LaunchedEffect(roomId) {
        ApiClient.wsEvents.collect { ev ->
            if (ev.type == "room_message" && ev.roomId == roomId) {
                val m = ev.roomMessage ?: return@collect
                if (messages.none { it.id == m.id }) {
                    messages = messages + m
                    scope.launch { ApiClient.markRoomRead(roomId) }
                }
            }
        }
    }

    val mediaLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            uploading = true; error = null
            scope.launch {
                runCatching { readPickedFile(context, uri) }
                    .mapCatching { f -> ApiClient.uploadRoomMedia(roomId, f.name, f.mime, f.bytes).getOrThrow() to f.name }
                    .mapCatching { (up, origName) ->
                        val processed = PluginManager.transformOutgoing(context, vm.pluginsEnabled, text.trim(), initialTitle)
                        ApiClient.sendRoomMessage(
                            roomId,
                            SendRoomMessageRequest(
                                body = processed,
                                clientMsgId = UUID.randomUUID().toString(),
                                attachmentFile = up.name,
                                attachmentType = up.attachmentType,
                                attachmentName = origName,
                                attachmentSize = up.size,
                            ),
                        ).getOrThrow()
                    }
                    .fold(
                        onSuccess = { msg ->
                            text = ""
                            if (messages.none { it.id == msg.id }) messages = messages + msg
                        },
                        onFailure = { error = it.userMessage() },
                    )
                uploading = false
            }
        }
    }

    val room = detail?.room
    val title = room?.title ?: initialTitle
    val isChannel = room?.kind == "CHANNEL"
    val myRole = room?.myRole
    val canPost = if (room == null) false else if (isChannel) myRole in setOf("OWNER", "ADMIN") else myRole != null

    Scaffold(
        topBar = {
            OpryGramTopBar(
                title = title,
                onBack = onBack,
                trailing = {
                    if (canPost) {
                        IconButton(onClick = {
                            scope.launch {
                                ApiClient.inventory().onSuccess { myInventory = it }
                                showGiftDialog = true
                            }
                        }) {
                            Icon(Icons.Filled.CardGiftcard, contentDescription = "Отправить подарок", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    IconButton(onClick = { showInfo = true }) {
                        Icon(Icons.Filled.Info, contentDescription = "Информация")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            room?.let { r ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable { showInfo = true }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${if (r.kind == "CHANNEL") "Канал" else "Группа"} · ${r.memberCount} участн." +
                            (r.username?.let { " · @$it" } ?: ""),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (r.myRole != null) {
                        Text(r.myRole, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            }

            StatusBanner(error, isError = true)

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(if (vm.compactChatMode) 4.dp else 8.dp),
            ) {
                items(messages, key = { it.id }) { m ->
                    val isMine = m.senderId == currentUser.id
                    val timeLen = if (vm.showSecondsInTime) 8 else 5
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isMine && !isChannel) Arrangement.End else Arrangement.Start,
                    ) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = if (isChannel) 340.dp else 290.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (isMine && !isChannel) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                )
                                .padding(if (vm.compactChatMode) 8.dp else 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (!isMine || isChannel) {
                                Text(
                                    if (isChannel) title else m.senderDisplayName.ifBlank { "@${m.senderUsername}" },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            if (m.attachmentType == "PHOTO" && !m.attachmentUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = m.attachmentUrl,
                                    contentDescription = m.attachmentName ?: "Фото",
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)),
                                    contentScale = ContentScale.FillWidth,
                                )
                            } else if (m.attachmentType != "NONE" && !m.attachmentUrl.isNullOrBlank()) {
                                Text(
                                    text = "${m.attachmentType}: ${m.attachmentName ?: "файл"} (${formatBytes(m.attachmentSize ?: 0)})",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.clickable {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("${m.attachmentUrl}?download=1")))
                                        }
                                    },
                                )
                            }
                            if (m.giftItemId != null) {
                                Text("🎁 Подарок #${m.giftItemId}", color = StarGold, fontWeight = FontWeight.SemiBold)
                            }
                            if (m.body.isNotBlank()) {
                                Text(m.body, style = MaterialTheme.typography.bodyMedium)
                            }
                            Text(
                                m.createdAt.drop(11).take(timeLen),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.End),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            if (canPost) {
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(enabled = !uploading, onClick = { mediaLauncher.launch("*/*") }) {
                        Icon(Icons.Filled.AttachFile, contentDescription = "Вложение")
                    }
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(if (uploading) "Загрузка файла…" else if (isChannel) "Опубликовать пост…" else "Сообщение…")
                        },
                        maxLines = 4,
                    )
                    IconButton(
                        enabled = !uploading && text.isNotBlank(),
                        onClick = {
                            val raw = text.trim()
                            text = ""
                            scope.launch {
                                val finalBody = PluginManager.transformOutgoing(context, vm.pluginsEnabled, raw, title)
                                ApiClient.sendRoomMessage(
                                    roomId,
                                    SendRoomMessageRequest(body = finalBody, clientMsgId = UUID.randomUUID().toString()),
                                ).fold(
                                    onSuccess = { msg -> if (messages.none { it.id == msg.id }) messages = messages + msg },
                                    onFailure = { error = it.userMessage() },
                                )
                            }
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Отправить", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            } else if (room != null) {
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (room.myRole == null) "Вы просматриваете публичный ${if (isChannel) "канал" else "чат"}"
                        else "Публикации доступны только администраторам",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (room.myRole == null) {
                        Button(onClick = {
                            scope.launch {
                                ApiClient.joinRoom(roomId).fold(
                                    onSuccess = { loadRoom() },
                                    onFailure = { error = it.userMessage() },
                                )
                            }
                        }) { Text(if (isChannel) "Подписаться" else "Вступить") }
                    }
                }
            }
        }
    }

    if (showGiftDialog) {
        AlertDialog(
            onDismissRequest = { showGiftDialog = false },
            title = { Text("Отправить подарок") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (myInventory.isEmpty()) {
                        Text("В инвентаре пока нет предметов.")
                    } else {
                        myInventory.take(10).forEach { item ->
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    showGiftDialog = false
                                    scope.launch {
                                        ApiClient.sendRoomMessage(
                                            roomId,
                                            SendRoomMessageRequest(
                                                body = "Отправлен подарок ${item.model.name} #${item.serial}",
                                                attachmentType = "GIFT",
                                                giftItemId = item.id,
                                                clientMsgId = UUID.randomUUID().toString(),
                                            ),
                                        ).onSuccess { msg ->
                                            if (messages.none { it.id == msg.id }) messages = messages + msg
                                        }.onFailure { error = it.userMessage() }
                                    }
                                },
                            ) {
                                Text("${item.model.name} #${item.serial} (${item.model.rarity})")
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showGiftDialog = false }) { Text("Закрыть") } },
        )
    }

    if (showInfo && detail != null) {
        RoomInfoDialog(
            detail = detail!!,
            currentUserId = currentUser.id,
            onDismiss = { showInfo = false },
            onChanged = { scope.launch { loadRoom() } },
            onLeft = { showInfo = false; onBack() },
        )
    }
}

@Composable
private fun RoomInfoDialog(
    detail: RoomDetailDto,
    currentUserId: Long,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
    onLeft: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val r = detail.room
    var inviteUsername by remember { mutableStateOf("") }
    var inviteAdmin by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    val canManage = r.myRole in setOf("OWNER", "ADMIN")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(r.title) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "${if (r.kind == "CHANNEL") "Канал" else "Группа"} · ${if (r.isPublic) "Публичный" else "Закрытый"}" +
                        (r.username?.let { " · @$it" } ?: ""),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (r.description.isNotBlank()) {
                    Text(r.description, style = MaterialTheme.typography.bodySmall)
                }
                StatusBanner(status, isError = isError)

                if (canManage) {
                    HorizontalDivider()
                    Text("Пригласить участника", style = MaterialTheme.typography.labelLarge)
                    OutlinedTextField(
                        value = inviteUsername,
                        onValueChange = { inviteUsername = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("@username") },
                    )
                    if (r.myRole == "OWNER") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = inviteAdmin, onCheckedChange = { inviteAdmin = it })
                            Text("Назначить админом", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Button(
                        enabled = inviteUsername.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            scope.launch {
                                ApiClient.addRoomMember(r.id, inviteUsername.trim(), if (inviteAdmin) "ADMIN" else "MEMBER").fold(
                                    onSuccess = { isError = false; status = it; inviteUsername = ""; onChanged() },
                                    onFailure = { isError = true; status = it.userMessage() },
                                )
                            }
                        },
                    ) { Text("Добавить") }
                }

                HorizontalDivider()
                Text("Участники (${detail.members.size})", style = MaterialTheme.typography.labelLarge)
                detail.members.forEach { m ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(m.displayName.ifBlank { m.username }, fontWeight = FontWeight.Medium)
                            Text("@${m.username} · ${m.role}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (canManage && m.userId != currentUserId && m.role != "OWNER" && !(m.role == "ADMIN" && r.myRole != "OWNER")) {
                            IconButton(onClick = {
                                scope.launch {
                                    ApiClient.removeRoomMember(r.id, m.userId).fold(
                                        onSuccess = { isError = false; status = it; onChanged() },
                                        onFailure = { isError = true; status = it.userMessage() },
                                    )
                                }
                            }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Исключить", tint = CrimsonErr)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (r.myRole != null && r.myRole != "OWNER") {
                TextButton(onClick = {
                    scope.launch {
                        ApiClient.leaveRoom(r.id).fold(
                            onSuccess = { onLeft() },
                            onFailure = { isError = true; status = it.userMessage() },
                        )
                    }
                }) { Text("Покинуть", color = CrimsonErr) }
            }
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        },
    )
}

/** Диалог создания группы или канала. */
@Composable
fun CreateRoomDialog(
    onDismiss: () -> Unit,
    onCreated: (RoomDto) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf("GROUP") }
    var title by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var membersRaw by remember { mutableStateOf("") }
    var isPublic by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (kind == "CHANNEL") "Создать канал" else "Создать группу") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = kind == "GROUP",
                        onClick = { kind = "GROUP" },
                        leadingIcon = { Icon(Icons.Filled.Group, null) },
                        label = { Text("Группа") },
                    )
                    FilterChip(
                        selected = kind == "CHANNEL",
                        onClick = { kind = "CHANNEL" },
                        leadingIcon = { Icon(Icons.Filled.Campaign, null) },
                        label = { Text("Канал") },
                    )
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("Публичный @username (необяз.)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Описание") }, maxLines = 3, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = membersRaw,
                    onValueChange = { membersRaw = it },
                    label = { Text("Участники через запятую (необяз.)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isPublic, onCheckedChange = { isPublic = it })
                    Text("Публичный доступ (виден в поиске)")
                }
                StatusBanner(error, isError = true)
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && title.isNotBlank(),
                onClick = {
                    busy = true; error = null
                    scope.launch {
                        val members = membersRaw.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
                        ApiClient.createRoom(
                            CreateRoomRequest(
                                kind = kind,
                                title = title.trim(),
                                username = username.trim().takeIf { it.isNotEmpty() },
                                description = description.trim(),
                                isPublic = isPublic,
                                memberUsernames = members,
                            ),
                        ).fold(
                            onSuccess = { onCreated(it) },
                            onFailure = { error = it.userMessage(); busy = false },
                        )
                    }
                },
            ) { Text(if (busy) "Создание…" else "Создать") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Диалог поиска публичных групп и каналов для вступления. */
@Composable
fun DiscoverRoomsDialog(
    onDismiss: () -> Unit,
    onOpenRoom: (RoomDto) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf<String?>(null) }
    var rooms by remember { mutableStateOf<List<RoomDto>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    fun load() {
        scope.launch {
            ApiClient.discoverRooms(query.trim(), kind).fold(
                onSuccess = { rooms = it; error = null },
                onFailure = { error = it.userMessage() },
            )
        }
    }

    LaunchedEffect(kind) { load() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Публичные группы и каналы") },
        text = {
            Column(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Поиск…") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { load() }) { Text("Найти") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = kind == null, onClick = { kind = null }, label = { Text("Все") })
                    FilterChip(selected = kind == "GROUP", onClick = { kind = "GROUP" }, label = { Text("Группы") })
                    FilterChip(selected = kind == "CHANNEL", onClick = { kind = "CHANNEL" }, label = { Text("Каналы") })
                }
                StatusBanner(error, isError = true)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(rooms, key = { it.id }) { r ->
                        SectionCard {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(r.title, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${if (r.kind == "CHANNEL") "Канал" else "Группа"} · ${r.memberCount} участн." +
                                            (r.username?.let { " · @$it" } ?: ""),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Button(onClick = {
                                    scope.launch {
                                        if (r.myRole != null) {
                                            onOpenRoom(r)
                                        } else {
                                            ApiClient.joinRoom(r.id).fold(
                                                onSuccess = { onOpenRoom(it) },
                                                onFailure = { error = it.userMessage() },
                                            )
                                        }
                                    }
                                }) { Text(if (r.myRole != null) "Открыть" else "Войти") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}
