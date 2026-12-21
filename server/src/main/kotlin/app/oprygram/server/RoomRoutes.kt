package app.oprygram.server

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.time.Instant

private fun Transaction.roomMessageDto(
    r: ResultRow,
    senderUsername: String,
    senderDisplayName: String,
    urls: Urls,
) = RoomMessageDto(
    id = r[RoomMessages.id],
    roomId = r[RoomMessages.roomId],
    senderId = r[RoomMessages.senderId],
    senderUsername = senderUsername,
    senderDisplayName = senderDisplayName,
    clientMsgId = r[RoomMessages.clientMsgId],
    body = r[RoomMessages.body],
    attachmentUrl = urls.media(r[RoomMessages.attachmentFile]),
    attachmentType = r[RoomMessages.attachmentType],
    attachmentName = r[RoomMessages.attachmentName],
    attachmentSize = r[RoomMessages.attachmentSize],
    giftItemId = r[RoomMessages.giftItemId],
    createdAt = r[RoomMessages.createdAt].toString(),
)

private fun Transaction.roomDto(room: ResultRow, viewerId: Long, urls: Urls): RoomDto {
    val rid = room[Rooms.id]
    val members = RoomMembers.selectAll().where { RoomMembers.roomId eq rid }.toList()
    val myMembership = members.firstOrNull { it[RoomMembers.userId] == viewerId }
    val lastReadId = myMembership?.get(RoomMembers.lastReadMsgId) ?: 0L

    val lastMsgRow = RoomMessages.selectAll()
        .where { RoomMessages.roomId eq rid }
        .orderBy(RoomMessages.id, SortOrder.DESC)
        .limit(1)
        .singleOrNull()

    val lastMsg = lastMsgRow?.let { m ->
        val sender = Users.selectAll().where { Users.id eq m[RoomMessages.senderId] }.singleOrNull()
        roomMessageDto(
            m,
            sender?.get(Users.username) ?: "user",
            sender?.get(Users.displayName).orEmpty(),
            urls,
        )
    }

    val unreadCount = if (myMembership == null) {
        0
    } else {
        RoomMessages.selectAll().where {
            (RoomMessages.roomId eq rid) and
                (RoomMessages.id greater lastReadId) and
                (RoomMessages.senderId neq viewerId)
        }.count().toInt()
    }

    return RoomDto(
        id = rid,
        kind = room[Rooms.kind],
        title = room[Rooms.title],
        username = room[Rooms.username],
        description = room[Rooms.description],
        avatarUrl = urls.file(room[Rooms.avatarFile]),
        ownerId = room[Rooms.ownerId],
        isPublic = room[Rooms.isPublic],
        memberCount = members.size,
        myRole = myMembership?.get(RoomMembers.role),
        unreadCount = unreadCount,
        lastMessage = lastMsg,
        lastMessageAt = room[Rooms.lastMessageAt].toString(),
    )
}

fun Route.roomRoutes(hub: ChatHub, urls: Urls) {
    authenticate("auth") {
        route("/api/rooms") {
            /** Список групп и каналов, в которых состоит пользователь. */
            get {
                val uid = call.requireActiveUser()
                val kindFilter = call.request.queryParameters["kind"]?.trim()?.uppercase()
                if (kindFilter != null && kindFilter !in setOf("GROUP", "CHANNEL")) {
                    badRequest("kind: GROUP или CHANNEL")
                }
                val list = dbQuery {
                    val roomIds = RoomMembers.selectAll()
                        .where { RoomMembers.userId eq uid }
                        .map { it[RoomMembers.roomId] }
                        .toSet()
                    if (roomIds.isEmpty()) return@dbQuery emptyList()
                    Rooms.selectAll()
                        .where {
                            if (kindFilter != null) (Rooms.id inList roomIds) and (Rooms.kind eq kindFilter)
                            else Rooms.id inList roomIds
                        }
                        .orderBy(Rooms.lastMessageAt, SortOrder.DESC)
                        .map { roomDto(it, uid, urls) }
                }
                call.respond(list)
            }

            /** Поиск публичных групп и каналов. */
            get("/discover") {
                val uid = call.requireActiveUser()
                val q = call.request.queryParameters["q"].orEmpty().trim().lowercase().removePrefix("@")
                val kindFilter = call.request.queryParameters["kind"]?.trim()?.uppercase()
                if (kindFilter != null && kindFilter !in setOf("GROUP", "CHANNEL")) {
                    badRequest("kind: GROUP или CHANNEL")
                }
                val list = dbQuery {
                    Rooms.selectAll()
                        .where {
                            if (kindFilter != null) (Rooms.isPublic eq true) and (Rooms.kind eq kindFilter)
                            else (Rooms.isPublic eq true)
                        }
                        .orderBy(Rooms.lastMessageAt, SortOrder.DESC)
                        .limit(100)
                        .toList()
                        .filter { r ->
                            q.isEmpty() ||
                                r[Rooms.title].lowercase().contains(q) ||
                                (r[Rooms.username]?.lowercase()?.contains(q) == true) ||
                                r[Rooms.description].lowercase().contains(q)
                        }
                        .take(40)
                        .map { roomDto(it, uid, urls) }
                }
                call.respond(list)
            }

            /** Создание новой группы или канала. */
            post {
                val uid = call.requireActiveUser()
                val req = call.receive<CreateRoomRequest>()
                val kind = req.kind.trim().uppercase()
                if (kind !in setOf("GROUP", "CHANNEL")) badRequest("kind: GROUP или CHANNEL")
                val title = req.title.trim()
                if (title.isBlank() || title.length > 128) badRequest("Название: от 1 до 128 символов")
                val uname = req.username?.trim()?.removePrefix("@")?.lowercase()?.takeIf { it.isNotEmpty() }
                if (uname != null) {
                    Validation.username(uname)?.let { badRequest(it) }
                }

                val dto = dbQuery {
                    if (uname != null && Rooms.selectAll().where { Rooms.username eq uname }.any()) {
                        conflict("Публичное имя @$uname уже занято")
                    }
                    val now = Instant.now()
                    val rid = Rooms.insert {
                        it[Rooms.kind] = kind
                        it[Rooms.title] = title
                        it[Rooms.username] = uname
                        it[Rooms.description] = req.description.trim().take(500)
                        it[Rooms.ownerId] = uid
                        it[Rooms.isPublic] = req.isPublic
                        it[Rooms.lastMessageAt] = now
                    }[Rooms.id]

                    RoomMembers.insert {
                        it[RoomMembers.roomId] = rid
                        it[RoomMembers.userId] = uid
                        it[RoomMembers.role] = "OWNER"
                    }

                    req.memberUsernames
                        .map { it.trim().removePrefix("@").lowercase() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .take(50)
                        .forEach { targetName ->
                            val target = Users.selectAll().where { Users.username eq targetName }.singleOrNull()
                            if (target != null && target[Users.id] != uid && !target[Users.isBanned]) {
                                val tid = target[Users.id]
                                RoomMembers.insert {
                                    it[RoomMembers.roomId] = rid
                                    it[RoomMembers.userId] = tid
                                    it[RoomMembers.role] = "MEMBER"
                                }
                                createNotification(
                                    userId = tid,
                                    type = "ROOM_INVITE",
                                    title = if (kind == "CHANNEL") "Вас добавили в канал" else "Вас добавили в группу",
                                    body = title,
                                )
                            }
                        }

                    val created = Rooms.selectAll().where { Rooms.id eq rid }.single()
                    roomDto(created, uid, urls)
                }
                call.respond(HttpStatusCode.Created, dto)
            }

            /** Информация о группе/канале и список участников. */
            get("/{id}") {
                val uid = call.requireActiveUser()
                val roomId = call.parameters["id"]?.toLongOrNull() ?: badRequest("Некорректный id")
                val detail = dbQuery {
                    val room = Rooms.selectAll().where { Rooms.id eq roomId }.singleOrNull()
                        ?: notFound("Группа или канал не найдены")
                    val memberships = RoomMembers.selectAll().where { RoomMembers.roomId eq roomId }.toList()
                    val isMember = memberships.any { it[RoomMembers.userId] == uid }
                    if (!isMember && !room[Rooms.isPublic]) {
                        forbidden("Нет доступа к закрытой группе или каналу")
                    }
                    val userIds = memberships.map { it[RoomMembers.userId] }.toSet()
                    val usersMap = if (userIds.isEmpty()) emptyMap() else {
                        Users.selectAll().where { Users.id inList userIds }.associateBy { it[Users.id] }
                    }
                    val members = memberships.mapNotNull { m ->
                        val u = usersMap[m[RoomMembers.userId]] ?: return@mapNotNull null
                        RoomMemberDto(
                            userId = u[Users.id],
                            username = u[Users.username],
                            displayName = u[Users.displayName],
                            avatarUrl = urls.file(u[Users.avatarFile]),
                            role = m[RoomMembers.role],
                            joinedAt = m[RoomMembers.joinedAt].toString(),
                        )
                    }.sortedBy {
                        when (it.role) {
                            "OWNER" -> 0
                            "ADMIN" -> 1
                            else -> 2
                        }
                    }
                    RoomDetailDto(roomDto(room, uid, urls), members)
                }
                call.respond(detail)
            }

            /** Вступить в публичную группу / подписаться на публичный канал. */
            post("/{id}/join") {
                val uid = call.requireActiveUser()
                val roomId = call.parameters["id"]?.toLongOrNull() ?: badRequest("Некорректный id")
                val dto = dbQuery {
                    val room = Rooms.selectAll().where { Rooms.id eq roomId }.singleOrNull()
                        ?: notFound("Группа или канал не найдены")
                    val already = RoomMembers.selectAll().where {
                        (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq uid)
                    }.any()
                    if (!already) {
                        if (!room[Rooms.isPublic]) forbidden("Вступить можно только по приглашению администратора")
                        RoomMembers.insert {
                            it[RoomMembers.roomId] = roomId
                            it[RoomMembers.userId] = uid
                            it[RoomMembers.role] = "MEMBER"
                        }
                    }
                    roomDto(room, uid, urls)
                }
                call.respond(dto)
            }

            /** Выйти из группы / отписаться от канала. */
            post("/{id}/leave") {
                val uid = call.requireActiveUser()
                val roomId = call.parameters["id"]?.toLongOrNull() ?: badRequest("Некорректный id")
                dbQuery {
                    val member = RoomMembers.selectAll().where {
                        (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq uid)
                    }.singleOrNull() ?: notFound("Вы не состоите в этой группе/канале")
                    if (member[RoomMembers.role] == "OWNER") {
                        conflict("Владелец не может покинуть группу/канал")
                    }
                    RoomMembers.deleteWhere {
                        (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq uid)
                    }
                }
                call.respond(OkBody(message = "Вы вышли"))
            }

            /** Добавить участника или изменить роль (OWNER / ADMIN комнаты). */
            post("/{id}/members") {
                val uid = call.requireActiveUser()
                val roomId = call.parameters["id"]?.toLongOrNull() ?: badRequest("Некорректный id")
                val req = call.receive<AddRoomMemberRequest>()
                val role = req.role.trim().uppercase()
                if (role !in setOf("MEMBER", "ADMIN")) badRequest("role: MEMBER или ADMIN")
                val targetName = req.username.trim().removePrefix("@").lowercase()
                if (targetName.isBlank()) badRequest("Укажите username участника")

                val msg = dbQuery {
                    val caller = RoomMembers.selectAll().where {
                        (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq uid)
                    }.singleOrNull() ?: forbidden("Нет доступа")
                    if (caller[RoomMembers.role] !in setOf("OWNER", "ADMIN")) {
                        forbidden("Добавлять участников могут только владелец и администраторы")
                    }
                    if (role == "ADMIN" && caller[RoomMembers.role] != "OWNER") {
                        forbidden("Назначать администраторов может только владелец")
                    }
                    val room = Rooms.selectAll().where { Rooms.id eq roomId }.singleOrNull()
                        ?: notFound("Группа или канал не найдены")
                    val target = findUserByName(targetName)
                    if (target[Users.isBanned]) conflict("Пользователь заблокирован")
                    val tid = target[Users.id]
                    val existing = RoomMembers.selectAll().where {
                        (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq tid)
                    }.singleOrNull()
                    if (existing != null) {
                        if (existing[RoomMembers.role] == "OWNER") conflict("Роль владельца нельзя менять")
                        RoomMembers.update({ (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq tid) }) {
                            it[RoomMembers.role] = role
                        }
                        "Роль @$targetName обновлена: $role"
                    } else {
                        RoomMembers.insert {
                            it[RoomMembers.roomId] = roomId
                            it[RoomMembers.userId] = tid
                            it[RoomMembers.role] = role
                        }
                        createNotification(
                            userId = tid,
                            type = "ROOM_INVITE",
                            title = if (room[Rooms.kind] == "CHANNEL") "Вас добавили в канал" else "Вас добавили в группу",
                            body = room[Rooms.title],
                        )
                        "Пользователь @$targetName добавлен"
                    }
                }
                call.respond(OkBody(message = msg))
            }

            /** Исключить участника из группы/канала. */
            delete("/{id}/members/{userId}") {
                val uid = call.requireActiveUser()
                val roomId = call.parameters["id"]?.toLongOrNull() ?: badRequest("Некорректный id")
                val targetId = call.parameters["userId"]?.toLongOrNull() ?: badRequest("Некорректный userId")
                dbQuery {
                    val caller = RoomMembers.selectAll().where {
                        (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq uid)
                    }.singleOrNull() ?: forbidden("Нет доступа")
                    if (caller[RoomMembers.role] !in setOf("OWNER", "ADMIN")) {
                        forbidden("Удалять участников могут только владелец и администраторы")
                    }
                    val target = RoomMembers.selectAll().where {
                        (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq targetId)
                    }.singleOrNull() ?: notFound("Участник не найден")
                    if (target[RoomMembers.role] == "OWNER") conflict("Нельзя удалить владельца")
                    if (target[RoomMembers.role] == "ADMIN" && caller[RoomMembers.role] != "OWNER") {
                        forbidden("Удалить администратора может только владелец")
                    }
                    RoomMembers.deleteWhere {
                        (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq targetId)
                    }
                }
                call.respond(OkBody(message = "Участник удалён"))
            }

            /** История сообщений группы или канала. */
            get("/{id}/messages") {
                val uid = call.requireActiveUser()
                val roomId = call.parameters["id"]?.toLongOrNull() ?: badRequest("Некорректный id")
                val limit = (call.request.queryParameters["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 200)
                val beforeId = call.request.queryParameters["beforeId"]?.toLongOrNull()

                val list = dbQuery {
                    val room = Rooms.selectAll().where { Rooms.id eq roomId }.singleOrNull()
                        ?: notFound("Группа или канал не найдены")
                    val isMember = RoomMembers.selectAll().where {
                        (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq uid)
                    }.any()
                    if (!isMember && !room[Rooms.isPublic]) {
                        forbidden("Нет доступа к сообщениям")
                    }
                    val rows = RoomMessages.selectAll()
                        .where {
                            if (beforeId != null) (RoomMessages.roomId eq roomId) and (RoomMessages.id less beforeId)
                            else (RoomMessages.roomId eq roomId)
                        }
                        .orderBy(RoomMessages.id, SortOrder.DESC)
                        .limit(limit)
                        .toList()
                        .reversed()
                    val senderIds = rows.map { it[RoomMessages.senderId] }.toSet()
                    val senders = if (senderIds.isEmpty()) emptyMap() else {
                        Users.selectAll().where { Users.id inList senderIds }.associateBy { it[Users.id] }
                    }
                    rows.map { m ->
                        val s = senders[m[RoomMessages.senderId]]
                        roomMessageDto(
                            m,
                            s?.get(Users.username) ?: "user",
                            s?.get(Users.displayName).orEmpty(),
                            urls,
                        )
                    }
                }
                call.respond(list)
            }

            /** Отправка сообщения в группу или публикация поста в канал. */
            post("/{id}/messages") {
                val uid = call.requireActiveUser()
                val roomId = call.parameters["id"]?.toLongOrNull() ?: badRequest("Некорректный id")
                val req = call.receive<SendRoomMessageRequest>()
                val bodyTrimmed = req.body.trim()
                if (bodyTrimmed.isEmpty() && req.attachmentFile == null && req.giftItemId == null) {
                    badRequest("Сообщение не может быть пустым")
                }
                if (bodyTrimmed.length > 4000) badRequest("Сообщение слишком длинное (макс. 4000 символов)")
                val attType = req.attachmentType.uppercase()
                if (attType !in setOf("NONE", "PHOTO", "VIDEO", "DOCUMENT", "GIFT")) {
                    badRequest("Некорректный тип вложения")
                }
                val clientMsgId = req.clientMsgId?.trim()?.takeIf { it.isNotEmpty() }?.take(64)

                val (memberIds, dto) = dbQuery {
                    val room = Rooms.selectAll().where { Rooms.id eq roomId }.singleOrNull()
                        ?: notFound("Группа или канал не найдены")
                    val membership = RoomMembers.selectAll().where {
                        (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq uid)
                    }.singleOrNull() ?: forbidden("Вы не состоите в этой группе/канале")
                    if (room[Rooms.kind] == "CHANNEL" && membership[RoomMembers.role] !in setOf("OWNER", "ADMIN")) {
                        forbidden("Публиковать в канал могут только владелец и администраторы")
                    }

                    val sender = Users.selectAll().where { Users.id eq uid }.single()
                    val allMembers = RoomMembers.selectAll().where { RoomMembers.roomId eq roomId }
                        .map { it[RoomMembers.userId] }

                    if (clientMsgId != null) {
                        val dup = RoomMessages.selectAll().where {
                            (RoomMessages.senderId eq uid) and (RoomMessages.clientMsgId eq clientMsgId)
                        }.singleOrNull()
                        if (dup != null) {
                            return@dbQuery allMembers to roomMessageDto(
                                dup,
                                sender[Users.username],
                                sender[Users.displayName],
                                urls,
                            )
                        }
                    }

                    if (req.attachmentFile != null) {
                        if (!Validation.fileName(req.attachmentFile)) badRequest("Некорректное имя файла")
                        val media = MediaAccess.selectAll().where { MediaAccess.fileName eq req.attachmentFile }.singleOrNull()
                            ?: badRequest("Вложение не загружено")
                        if (media[MediaAccess.ownerId] != uid) forbidden("Нельзя использовать чужое вложение")
                        if (media[MediaAccess.roomId] == null) {
                            MediaAccess.update({ MediaAccess.fileName eq req.attachmentFile }) {
                                it[MediaAccess.roomId] = roomId
                            }
                        } else if (media[MediaAccess.roomId] != roomId) {
                            forbidden("Вложение принадлежит другой группе/каналу")
                        }
                    }

                    if (req.giftItemId != null) {
                        val item = GiftItems.selectAll().where { GiftItems.id eq req.giftItemId }.singleOrNull()
                            ?: notFound("Подарок не найден")
                        if (item[GiftItems.ownerId] != uid) forbidden("Можно прикреплять только свой подарок")
                    }

                    val now = Instant.now()
                    val msgId = RoomMessages.insert {
                        it[RoomMessages.roomId] = roomId
                        it[RoomMessages.senderId] = uid
                        it[RoomMessages.clientMsgId] = clientMsgId
                        it[RoomMessages.body] = bodyTrimmed
                        it[RoomMessages.attachmentFile] = req.attachmentFile
                        it[RoomMessages.attachmentType] = attType
                        it[RoomMessages.attachmentName] = req.attachmentName?.take(255)
                        it[RoomMessages.attachmentSize] = req.attachmentSize
                        it[RoomMessages.giftItemId] = req.giftItemId
                    }[RoomMessages.id]

                    Rooms.update({ Rooms.id eq roomId }) { it[Rooms.lastMessageAt] = now }
                    RoomMembers.update({ (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq uid) }) {
                        it[RoomMembers.lastReadMsgId] = msgId
                    }
                    val row = RoomMessages.selectAll().where { RoomMessages.id eq msgId }.single()
                    allMembers to roomMessageDto(row, sender[Users.username], sender[Users.displayName], urls)
                }

                val ev = WsEvent(type = "room_message", roomId = roomId, roomMessage = dto)
                memberIds.forEach { memberId -> hub.sendTo(memberId, ev) }
                call.respond(HttpStatusCode.Created, dto)
            }

            /** Отметка сообщений группы/канала как прочитанных. */
            post("/{id}/read") {
                val uid = call.requireActiveUser()
                val roomId = call.parameters["id"]?.toLongOrNull() ?: badRequest("Некорректный id")
                dbQuery {
                    val lastId = RoomMessages.selectAll()
                        .where { RoomMessages.roomId eq roomId }
                        .orderBy(RoomMessages.id, SortOrder.DESC)
                        .limit(1)
                        .singleOrNull()
                        ?.get(RoomMessages.id) ?: 0L
                    RoomMembers.update({ (RoomMembers.roomId eq roomId) and (RoomMembers.userId eq uid) }) {
                        it[RoomMembers.lastReadMsgId] = lastId
                    }
                }
                call.respond(OkBody(message = "Прочитано"))
            }
        }
    }
}
