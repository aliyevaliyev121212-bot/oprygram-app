package app.oprygram.server

import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.time.Instant

/** Ограниченный доступ ADMIN. OWNER пользуется /api/owner и не обязан получать эти права. */
private const val MAX_ADMIN_GRANT_STARS = 100_000L

fun Route.adminRoutes(urls: Urls) {
    authenticate("auth") {
        route("/api/admin") {

            get("/me") {
                val admin = call.requireAdmin()
                val dto = dbQuery {
                    val u = Users.selectAll().where { Users.id eq admin }.singleOrNull()
                        ?: throw ApiException(io.ktor.http.HttpStatusCode.Unauthorized, "Аккаунт не найден")
                    val perms = AdminPermissions.selectAll()
                        .where { AdminPermissions.userId eq admin }.singleOrNull()
                    AdminUserDto(
                        id = u[Users.id],
                        username = u[Users.username],
                        displayName = u[Users.displayName],
                        role = u[Users.role],
                        permissions = AdminPermissionDto(
                            canBan = perms?.get(AdminPermissions.canBan) ?: false,
                            canUnban = perms?.get(AdminPermissions.canUnban) ?: false,
                            canGrantStars = perms?.get(AdminPermissions.canGrantStars) ?: false,
                            canGrantGift = perms?.get(AdminPermissions.canGrantGift) ?: false,
                        ),
                    )
                }
                call.respond(dto)
            }

            get("/users") {
                call.requireAdmin()
                val q = call.request.queryParameters["query"].orEmpty().trim().lowercase()
                val list = dbQuery {
                    Users.selectAll().orderBy(Users.id, SortOrder.DESC).limit(200)
                        .map { userDto(it, urls) }
                        .filter { q.isEmpty() || it.username.contains(q) || it.displayName.lowercase().contains(q) }
                }
                call.respond(list)
            }

            post("/users/ban") {
                val admin = call.requireAdmin()
                if (!dbQuery { adminCan(admin, "ban") }) forbidden("Нет права can_ban")
                val req = call.receive<BanUserRequest>()
                val msg = dbQuery {
                    val target = findUserByName(req.username)
                    if (target[Users.role] == "OWNER" || target[Users.role] == "ADMIN") {
                        forbidden("Нельзя блокировать привилегированный аккаунт")
                    }
                    val tid = target[Users.id]
                    val now = Instant.now()
                    Users.update({ Users.id eq tid }) {
                        it[Users.isBanned] = true
                        it[Users.banReason] = req.reason?.trim()?.take(256)
                        it[Users.updatedAt] = now
                    }
                    UserSessions.update({ (UserSessions.userId eq tid) and (UserSessions.revokedAt.isNull()) }) {
                        it[UserSessions.revokedAt] = now
                    }
                    audit(admin, "admin_user_ban", "to=${req.username} reason=${req.reason}")
                    "Пользователь ${req.username} заблокирован"
                }
                call.respond(OkBody(message = msg))
            }

            post("/users/unban") {
                val admin = call.requireAdmin()
                if (!dbQuery { adminCan(admin, "unban") }) forbidden("Нет права can_unban")
                val req = call.receive<BanUserRequest>()
                val msg = dbQuery {
                    val target = findUserByName(req.username)
                    if (target[Users.role] == "OWNER") forbidden("Нельзя разблокировать OWNER")
                    val tid = target[Users.id]
                    Users.update({ Users.id eq tid }) {
                        it[Users.isBanned] = false
                        it[Users.banReason] = null
                        it[Users.updatedAt] = Instant.now()
                    }
                    audit(admin, "admin_user_unban", "to=${req.username}")
                    "Пользователь ${req.username} разблокирован"
                }
                call.respond(OkBody(message = msg))
            }

            post("/grant/stars") {
                val admin = call.requireAdmin()
                if (!dbQuery { adminCan(admin, "grant_stars") }) forbidden("Нет права can_grant_stars")
                val req = call.receive<GrantStarsRequest>()
                if (req.amount <= 0 || req.amount > MAX_ADMIN_GRANT_STARS) {
                    badRequest("Количество: от 1 до $MAX_ADMIN_GRANT_STARS")
                }
                val msg = dbQuery {
                    val target = findUserByName(req.username)
                    if (target[Users.role] == "OWNER" || target[Users.role] == "ADMIN") {
                        forbidden("Нельзя изменять баланс привилегированного аккаунта")
                    }
                    val tid = target[Users.id]
                    changeStars(tid, req.amount, "admin_grant")
                    createNotification(
                        userId = tid,
                        type = "STARS_ADMIN",
                        title = "Начислено ${req.amount} STARS",
                        body = "Награда от администратора FocusGram",
                    )
                    audit(admin, "admin_grant_stars", "to=${req.username} amount=${req.amount}")
                    "Выдано ${req.amount} внутренних звёзд"
                }
                call.respond(OkBody(message = msg))
            }

            post("/grant/gift") {
                val admin = call.requireAdmin()
                if (!dbQuery { adminCan(admin, "grant_gift") }) forbidden("Нет права can_grant_gift")
                val req = call.receive<GrantGiftRequest>()
                val msg = dbQuery {
                    val target = findUserByName(req.username)
                    if (target[Users.role] == "OWNER" || target[Users.role] == "ADMIN") {
                        forbidden("Нельзя выдавать подарки привилегированным аккаунтам")
                    }
                    val tid = target[Users.id]
                    val itemId = mintItem(req.modelId, tid, transferType = "ADMIN_GRANT")
                    createNotification(
                        userId = tid,
                        type = "GIFT_RECEIVED",
                        title = "Выдан коллекционный подарок",
                        body = "Администратор выдал вам подарок (предмет #$itemId)",
                    )
                    audit(admin, "admin_grant_gift", "to=${req.username} model=${req.modelId} item=$itemId")
                    "Подарок выдан (предмет #$itemId)"
                }
                call.respond(OkBody(message = msg))
            }
        }
    }
}
