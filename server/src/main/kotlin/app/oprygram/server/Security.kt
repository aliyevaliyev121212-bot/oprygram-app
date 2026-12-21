package app.oprygram.server

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal
import io.ktor.server.plugins.origin
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Date
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private val otpRandom = SecureRandom()
private const val RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

fun generateOtpCode(): String = "%06d".format(otpRandom.nextInt(1_000_000))

fun generateRecoveryKey(): String {
    val groups = (0 until 4).map {
        buildString(4) {
            repeat(4) { append(RECOVERY_ALPHABET[otpRandom.nextInt(RECOVERY_ALPHABET.length)]) }
        }
    }
    return "OPRY-" + groups.joinToString("-")
}

fun normalizeRecoveryKey(raw: String): String =
    raw.trim().uppercase().replace("-", "").replace(" ", "")

fun sha256Hex(input: String): String =
    MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

fun constantTimeEquals(a: String, b: String): Boolean =
    MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

fun Transaction.createSessionToken(cfg: AppConfig, userId: Long, deviceInfo: String = "Android"): String {
    val jti = UUID.randomUUID().toString().replace("-", "")
    val now = Instant.now()
    val expires = now.plusSeconds(30L * 24 * 3600)
    UserSessions.insert {
        it[UserSessions.jti] = jti
        it[UserSessions.userId] = userId
        it[UserSessions.deviceInfo] = deviceInfo.take(128).ifBlank { "Android" }
        it[UserSessions.expiresAt] = expires
    }
    return JWT.create()
        .withIssuer(cfg.jwtIssuer)
        .withClaim("uid", userId)
        .withClaim("jti", jti)
        .withExpiresAt(Date.from(expires))
        .sign(Algorithm.HMAC256(cfg.jwtSecret))
}

/** Сохранена сигнатура для обратной совместимости в тестах; в маршрутах используется createSessionToken. */
fun issueToken(cfg: AppConfig, userId: Long): String =
    JWT.create()
        .withIssuer(cfg.jwtIssuer)
        .withClaim("uid", userId)
        .withExpiresAt(Date(System.currentTimeMillis() + 30L * 24 * 3600 * 1000))
        .sign(Algorithm.HMAC256(cfg.jwtSecret))

fun ApplicationCall.userId(): Long =
    principal<JWTPrincipal>()?.payload?.getClaim("uid")?.asLong()
        ?: throw ApiException(HttpStatusCode.Unauthorized, "Нужна авторизация")

fun ApplicationCall.sessionJti(): String? =
    principal<JWTPrincipal>()?.payload?.getClaim("jti")?.asString()

suspend fun ApplicationCall.requireActiveUser(): Long {
    val uid = userId()
    val jti = sessionJti()
    val row = dbQuery {
        val user = Users.selectAll().where { Users.id eq uid }.singleOrNull()
            ?: throw ApiException(HttpStatusCode.Unauthorized, "Аккаунт не найден")
        if (jti != null) {
            val sess = UserSessions.selectAll().where {
                (UserSessions.jti eq jti) and (UserSessions.userId eq uid)
            }.singleOrNull()
            if (sess == null || sess[UserSessions.revokedAt] != null || sess[UserSessions.expiresAt].isBefore(Instant.now())) {
                throw ApiException(HttpStatusCode.Unauthorized, "Сессия завершена")
            }
        }
        user
    }
    if (row[Users.isBanned]) {
        val reason = row[Users.banReason]?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
        throw ApiException(HttpStatusCode.Forbidden, "Аккаунт заблокирован$reason")
    }
    return uid
}

/** Роль проверяется по БД при каждом запросе, поэтому отзыв прав OWNER/ADMIN действует сразу. */
suspend fun ApplicationCall.requireOwner(): Long {
    val id = requireActiveUser()
    val role = dbQuery { Users.selectAll().where { Users.id eq id }.singleOrNull()?.get(Users.role) }
    if (role == null) throw ApiException(HttpStatusCode.Unauthorized, "Аккаунт не найден")
    if (role != "OWNER") forbidden("Только для OWNER")
    return id
}

/** ADMIN — отдельная роль. OWNER тоже проходит проверку, но не получает права ADMIN автоматически. */
suspend fun ApplicationCall.requireAdmin(): Long {
    val id = requireActiveUser()
    val role = dbQuery { Users.selectAll().where { Users.id eq id }.singleOrNull()?.get(Users.role) }
    if (role == null) throw ApiException(HttpStatusCode.Unauthorized, "Аккаунт не найден")
    if (role != "ADMIN" && role != "OWNER") forbidden("Только для ADMIN или OWNER")
    return id
}

/** Проверка конкретного права ADMIN. OWNER обходит ограничение и может делать всё через owner-роуты. */
fun Transaction.adminCan(adminId: Long, permission: String): Boolean {
    val row = AdminPermissions.selectAll()
        .where { AdminPermissions.userId eq adminId }.singleOrNull() ?: return false
    return when (permission) {
        "ban" -> row[AdminPermissions.canBan]
        "unban" -> row[AdminPermissions.canUnban]
        "grant_stars" -> row[AdminPermissions.canGrantStars]
        "grant_gift" -> row[AdminPermissions.canGrantGift]
        else -> false
    }
}

/**
 * Извлекает IP клиента с защитой от подделки заголовков:
 * за доверенным одиночным reverse proxy (Render/Caddy/Nginx) берётся правый IP из X-Forwarded-For.
 */
fun extractClientIp(remoteHost: String, forwardedFor: String?, trustProxy: Boolean): String {
    if (!trustProxy || forwardedFor.isNullOrBlank()) return remoteHost
    val hops = forwardedFor.split(',').map { it.trim() }.filter { it.isNotEmpty() && it.length <= 64 }
    return hops.lastOrNull() ?: remoteHost
}

fun ApplicationCall.clientIp(trustProxy: Boolean): String =
    extractClientIp(request.origin.remoteHost, request.headers["X-Forwarded-For"], trustProxy)

class RateLimiter(private val maxHits: Int, private val windowMs: Long) {
    private val hits = ConcurrentHashMap<String, ArrayDeque<Long>>()

    fun allow(key: String, now: Long = System.currentTimeMillis()): Boolean {
        val q = hits.computeIfAbsent(key) { ArrayDeque() }
        synchronized(q) {
            while (q.isNotEmpty() && now - q.first() > windowMs) q.removeFirst()
            if (q.size >= maxHits) return false
            q.addLast(now)
            return true
        }
    }
}
