package app.oprygram.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import app.oprygram.net.ChatDto
import app.oprygram.net.GiftItemDto
import app.oprygram.net.MessageDto
import app.oprygram.net.PublicUserDto
import app.oprygram.net.RoomDto
import app.oprygram.net.SendMessageRequest
import app.oprygram.net.UserDto
import app.oprygram.net.userMessage
import app.oprygram.plugins.PluginManager
import app.oprygram.session.SessionViewModel
import app.oprygram.ui.theme.StarGold
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import java.util.UUID

private sealed interface ChatListItem {
    val sortTime: String
    val key: String

    data class Direct(val chat: ChatDto) : ChatListItem {
        override val sortTime: String get() = chat.lastMessageAt
        override val key: String get() = "dm_${chat.id}"
    }

    data class Room(val room: RoomDto) : ChatListItem {
        override val sortTime: String get() = room.lastMessageAt
        override val key: String get() = "room_${room.id}"
    }
}

/** Экран 6: Список личных чатов, групп и каналов OPRYGRAM с WebSocket-обновлением в реальном времени. */
@Composable
fun ChatsScreen(
    onOpenChat: (Long, String) -> Unit,
    onOpenRoom: (Long, String) -> Unit,
    onOpenSearch: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var chats by remember { mutableStateOf<List<ChatDto>>(emptyList()) }
    var rooms by remember { mutableStateOf<List<RoomDto>>(emptyList()) }
    var filter by remember { mutableStateOf("ALL") } // ALL, DM, GROUP, CHANNEL
    var error by remember { mutableStateOf<String?>(null) }
    var showCreateRoom by remember { mutableStateOf(false) }
    var showDiscover by remember { mutableStateOf(false) }

    suspend fun load() {
        ApiClient.chats().fold(
            onSuccess = { chats = it; error = null },
            onFailure = { error = it.userMessage() },
        )
        ApiClient.rooms().onSuccess { rooms = it }
    }

    LaunchedEffect(Unit) { load() }
    LaunchedEffect(Unit) {
        ApiClient.wsEvents.collect { ev ->
            if (ev.type == "message" || ev.type == "status" || ev.type == "room_message") load()
        }
    }

    val items = remember(chats, rooms, filter) {
        val list = buildList {
            if (filter == "ALL" || filter == "DM") {
                chats.forEach { add(ChatListItem.Direct(it)) }
            }
            if (filter == "ALL" || filter == "GROUP") {
                rooms.filter { it.kind == "GROUP" }.forEach { add(ChatListItem.Room(it)) }
            }
            if (filter == "ALL" || filter == "CHANNEL") {
                rooms.filter { it.kind == "CHANNEL" }.forEach { add(ChatListItem.Room(it)) }
            }
        }
        list.sortedByDescending { it.sortTime }
    }

    Scaffold(
        topBar = {
            OpryGramTopBar(
                title = "Чаты",
                trailing = {
                    IconButton(onClick = { showDiscover = true }) {
                        Icon(Icons.Filled.Public, contentDescription = "Публичные группы и каналы")
                    }
                    IconButton(onClick = { showCreateRoom = true }) {
                        Icon(Icons.Filled.Add, contentDescription = "Создать группу или канал")
                    }
                    IconButton(onClick = onOpenSearch) {
                        Icon(Icons.Filled.PersonSearch, contentDescription = "Найти пользователя")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = filter == "ALL", onClick = { filter = "ALL" }, label = { Text("Все") })
                FilterChip(selected = filter == "DM", onClick = { filter = "DM" }, label = { Text("Личные") })
                FilterChip(selected = filter == "GROUP", onClick = { filter = "GROUP" }, label = { Text("Группы") })
                FilterChip(selected = filter == "CHANNEL", onClick = { filter = "CHANNEL" }, label = { Text("Каналы") })
            }

            StatusBanner(error, isError = true)
            if (items.isEmpty() && error == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Здесь пока пусто", style = MaterialTheme.typography.titleMedium)
                        Text("Начните диалог, создайте группу или подпишитесь на канал", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onOpenSearch) { Text("Найти людей") }
                            OutlinedButton(onClick = { showCreateRoom = true }) { Text("Создать группу") }
                        }
                        OutlinedButton(onClick = { showDiscover = true }) { Text("Обзор каналов и групп") }
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(items, key = { it.key }) { item ->
                        when (item) {
                            is ChatListItem.Direct -> {
                                val chat = item.chat
                                val title = chat.partner.displayName.ifBlank { chat.partner.username }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surface)
                                        .clickable { onOpenChat(chat.id, title) }
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    UserAvatar(title, chat.partner.avatarUrl, chat.partner.premiumUntil != null)
                                    Column(Modifier.weight(1f)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(title, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                chat.lastMessage?.createdAt?.drop(11)?.take(5) ?: "",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            val preview = chat.lastMessage?.let { m ->
                                                when {
                                                    m.body.isNotBlank() -> m.body
                                                    m.attachmentType != "NONE" -> "[${m.attachmentType}]"
                                                    else -> "Сообщение"
                                                }
                                            } ?: "Начните переписку"
                                            Text(preview, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                            if (chat.unreadCount > 0) {
                                                UnreadBadge(chat.unreadCount)
                                            }
                                        }
                                    }
                                }
                            }
                            is ChatListItem.Room -> {
                                val room = item.room
                                val isChannel = room.kind == "CHANNEL"
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surface)
                                        .clickable { onOpenRoom(room.id, room.title) }
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            if (isChannel) Icons.Filled.Campaign else Icons.Filled.Group,
                                            contentDescription = room.kind,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(
                                                "${if (isChannel) "📢 " else "👥 "}${room.title}",
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                room.lastMessage?.createdAt?.drop(11)?.take(5) ?: "",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            val preview = room.lastMessage?.let { m ->
                                                val prefix = if (isChannel) "" else "${m.senderUsername}: "
                                                when {
                                                    m.body.isNotBlank() -> "$prefix${m.body}"
                                                    m.attachmentType != "NONE" -> "$prefix[${m.attachmentType}]"
                                                    else -> "${prefix}Сообщение"
                                                }
                                            } ?: "${if (isChannel) "Канал" else "Группа"} · ${room.memberCount} участн."
                                            Text(preview, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                            if (room.unreadCount > 0) {
                                                UnreadBadge(room.unreadCount)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateRoom) {
        CreateRoomDialog(
            onDismiss = { showCreateRoom = false },
            onCreated = { created ->
                showCreateRoom = false
                scope.launch { load() }
                onOpenRoom(created.id, created.title)
            },
        )
    }

    if (showDiscover) {
        DiscoverRoomsDialog(
            onDismiss = { showDiscover = false },
            onOpenRoom = { r ->
                showDiscover = false
                scope.launch { load() }
                onOpenRoom(r.id, r.title)
            },
        )
    }
}

@Composable
private fun UnreadBadge(count: Int) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "$count",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimary,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** Экран 7: Личная переписка (текст, фото, видео, документы, подарки, статусы SENT/DELIVERED/READ, хуки Python-плагинов). */
@Composable
fun ChatDetailScreen(
    vm: SessionViewModel,
    chatId: Long,
    title: String,
    currentUser: UserDto,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var messages by remember { mutableStateOf<List<MessageDto>>(emptyList()) }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var uploading by remember { mutableStateOf(false) }
    var showGiftDialog by remember { mutableStateOf(false) }
    var myInventory by remember { mutableStateOf<List<GiftItemDto>>(emptyList()) }

    suspend fun loadMessages() {
        ApiClient.chatMessages(chatId).fold(
            onSuccess = {
                messages = it
                ApiClient.markChatRead(chatId)
            },
            onFailure = { error = it.userMessage() },
        )
    }

    LaunchedEffect(chatId) {
        loadMessages()
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    LaunchedEffect(chatId) {
        ApiClient.wsEvents.collect { ev ->
            if (ev.chatId != chatId) return@collect
            when (ev.type) {
                "message" -> {
                    val m = ev.message ?: return@collect
                    if (messages.none { it.id == m.id }) {
                        messages = messages + m
                        if (m.senderId != currentUser.id) {
                            scope.launch { ApiClient.markChatRead(chatId) }
                        }
                    }
                }
                "status" -> {
                    val ids = ev.messageIds?.toSet() ?: emptySet()
                    val st = ev.status ?: return@collect
                    messages = messages.map { if (it.id in ids) it.copy(status = st) else it }
                }
            }
        }
    }

    val mediaLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            uploading = true; error = null
            scope.launch {
                runCatching { readPickedFile(context, uri) }
                    .mapCatching { f -> ApiClient.uploadChatMedia(chatId, f.name, f.mime, f.bytes).getOrThrow() to f.name }
                    .mapCatching { (up, origName) ->
                        val processed = PluginManager.transformOutgoing(context, vm.pluginsEnabled, text.trim(), title)
                        ApiClient.sendMessage(
                            chatId,
                            SendMessageRequest(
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

    Scaffold(
        topBar = {
            OpryGramTopBar(
                title = title,
                onBack = onBack,
                trailing = {
                    IconButton(onClick = {
                        scope.launch {
                            ApiClient.inventory().onSuccess { myInventory = it }
                            showGiftDialog = true
                        }
                    }) {
                        Icon(Icons.Filled.CardGiftcard, contentDescription = "Отправить подарок", tint = MaterialTheme.colorScheme.primary)
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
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
                        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
                    ) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 290.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isMine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                                .padding(if (vm.compactChatMode) 8.dp else 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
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
                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("${m.attachmentUrl}?download=1"))
                                            context.startActivity(intent)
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
                            Row(
                                Modifier.align(Alignment.End),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    m.createdAt.drop(11).take(timeLen),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (isMine) {
                                    val icon = if (m.status == "SENT") Icons.Filled.Done else Icons.Filled.DoneAll
                                    val tint = if (m.status == "READ") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    Icon(icon, contentDescription = m.status, tint = tint, modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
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
                    placeholder = { Text(if (uploading) "Загрузка файла…" else "Сообщение…") },
                    maxLines = 4,
                )
                IconButton(
                    enabled = !uploading && text.isNotBlank(),
                    onClick = {
                        val raw = text.trim()
                        text = ""
                        scope.launch {
                            val payload = PluginManager.transformOutgoing(context, vm.pluginsEnabled, raw, title)
                            ApiClient.sendMessage(
                                chatId,
                                SendMessageRequest(body = payload, clientMsgId = UUID.randomUUID().toString()),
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
        }
    }

    if (showGiftDialog) {
        AlertDialog(
            onDismissRequest = { showGiftDialog = false },
            title = { Text("Отправить подарок из инвентаря") },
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
                                        ApiClient.sendMessage(
                                            chatId,
                                            SendMessageRequest(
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
}

/** Экран 8: Поиск пользователей OPRYGRAM и просмотр публичного профиля. */
@Composable
fun UserSearchScreen(
    onBack: () -> Unit,
    onOpenChat: (Long, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var users by remember { mutableStateOf<List<PublicUserDto>>(emptyList()) }
    var selectedUser by remember { mutableStateOf<PublicUserDto?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun runSearch() {
        scope.launch {
            ApiClient.searchUsers(query.trim()).fold(
                onSuccess = { users = it; error = null },
                onFailure = { error = it.userMessage() },
            )
        }
    }

    LaunchedEffect(Unit) { runSearch() }

    Scaffold(topBar = { OpryGramTopBar("Поиск пользователей", onBack = onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("Username, имя или номер +…") },
                )
                Button(onClick = { runSearch() }) { Text("Найти") }
            }
            StatusBanner(error, isError = true)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(users, key = { it.id }) { u ->
                    SectionCard {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            UserAvatar(u.displayName.ifBlank { u.username }, u.avatarUrl, u.premiumUntil != null)
                            Column(Modifier.weight(1f)) {
                                Text(u.displayName.ifBlank { u.username }, fontWeight = FontWeight.SemiBold)
                                Text("@${u.username}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (u.numbers.isNotEmpty()) {
                                    Text(u.numbers.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            OutlinedButton(onClick = { selectedUser = u }) { Text("Профиль") }
                        }
                    }
                }
            }
        }
    }

    selectedUser?.let { u ->
        AlertDialog(
            onDismissRequest = { selectedUser = null },
            title = { Text(u.displayName.ifBlank { u.username }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("@${u.username}", color = MaterialTheme.colorScheme.primary)
                    if (u.bio.isNotBlank()) Text(u.bio)
                    if (u.numbers.isNotEmpty()) Text("Номера: ${u.numbers.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                    Text("Подарков: ${u.giftsCount} · В системе с ${u.createdAt.take(10)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val target = u.username
                    selectedUser = null
                    scope.launch {
                        ApiClient.openChat(target).fold(
                            onSuccess = { c -> onOpenChat(c.id, c.partner.displayName.ifBlank { c.partner.username }) },
                            onFailure = { error = it.userMessage() },
                        )
                    }
                }) { Text("Написать сообщение") }
            },
            dismissButton = { TextButton(onClick = { selectedUser = null }) { Text("Закрыть") } },
        )
    }
}
