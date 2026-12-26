package app.oprygram.server

import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** Разбирает DATABASE_URL вида postgresql://user:pass@host[:port]/db[?sslmode=require] в (jdbcUrl, user, password). */
fun parseDatabaseUrl(raw: String): Triple<String, String, String>? {
    val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
    if (uri.scheme != "postgres" && uri.scheme != "postgresql") return null
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
    val userInfo = uri.rawUserInfo?.takeIf { it.isNotBlank() } ?: return null
    val sep = userInfo.indexOf(':')
    if (sep <= 0) return null
    val user = URLDecoder.decode(userInfo.substring(0, sep), StandardCharsets.UTF_8)
    val pass = URLDecoder.decode(userInfo.substring(sep + 1), StandardCharsets.UTF_8)
    val portPart = if (uri.port > 0) ":${uri.port}" else ""
    val path = uri.rawPath?.takeIf { it.isNotBlank() } ?: "/postgres"
    val query = uri.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
    return Triple("jdbc:postgresql://$host$portPart$path$query", user, pass)
}

data class AppConfig(
    val port: Int,
    val dbUrl: String,
    val dbUser: String,
    val dbPassword: String,
    val jwtSecret: String,
    val jwtIssuer: String,
    val storageDir: File,
    val publicBaseUrl: String,
    val webDir: File,
    val ownerUsername: String,
    val ownerPassword: String,
    val maxUploadBytes: Long,
    val releasesDir: File,
    val maxApkBytes: Long,
    val ciToken: String?,
    val botToken: String?,
    val botUsername: String,
    val authBotToken: String?,
    val authBotUsername: String,
    val botChannel: String?,
    val botApiUrl: String,
    val botMaxSendBytes: Long,
    val trustProxy: Boolean = false,
    val sharedBot: Boolean = false,
) {
    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): AppConfig {
            fun req(key: String): String =
                env[key]?.takeIf { it.isNotBlank() } ?: error("Не задана переменная окружения $key")

            val secret = req("JWT_SECRET")
            require(secret.length >= 32) { "JWT_SECRET должен быть не короче 32 символов" }
            val ownerUsername = req("OWNER_USERNAME").lowercase()
            require(Validation.username(ownerUsername) == null) { "OWNER_USERNAME: ${Validation.username(ownerUsername)}" }
            val ownerPassword = req("OWNER_PASSWORD")
            require(ownerPassword.length >= 12) { "OWNER_PASSWORD должен быть не короче 12 символов" }

            val explicitDbUrl = env["DB_URL"]?.takeIf { it.isNotBlank() }
            val parsedDb = if (explicitDbUrl == null) {
                env["DATABASE_URL"]?.takeIf { it.isNotBlank() }?.let {
                    parseDatabaseUrl(it) ?: error("Некорректный формат DATABASE_URL")
                }
            } else null

            val dbUrl = explicitDbUrl ?: parsedDb?.first ?: error("Не задана переменная окружения DB_URL (или DATABASE_URL)")
            val dbUser = env["DB_USER"]?.takeIf { it.isNotBlank() } ?: parsedDb?.second ?: error("Не задана переменная окружения DB_USER")
            val dbPassword = env["DB_PASSWORD"]?.takeIf { it.isNotBlank() } ?: parsedDb?.third ?: error("Не задана переменная окружения DB_PASSWORD")

            val trustProxy = env["TRUST_PROXY"]?.trim()?.lowercase() in setOf("1", "true", "yes")
            val botToken = env["BOT_TOKEN"]?.takeIf { it.isNotBlank() }
            val rawAuthBotToken = env["AUTH_BOT_TOKEN"]?.takeIf { it.isNotBlank() }
            val sharedBot = botToken != null && (rawAuthBotToken == null || rawAuthBotToken == botToken)
            val botUsername = (env["BOT_USERNAME"]?.takeIf { it.isNotBlank() } ?: "damongram_bot").removePrefix("@")
            val authBotToken = rawAuthBotToken ?: botToken
            val authBotUsername = if (sharedBot) {
                (env["AUTH_BOT_USERNAME"]?.takeIf { it.isNotBlank() && rawAuthBotToken != null } ?: botUsername).removePrefix("@")
            } else {
                (env["AUTH_BOT_USERNAME"]?.takeIf { it.isNotBlank() } ?: "damongram_bot").removePrefix("@")
            }

            return AppConfig(
                port = env["PORT"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 3000,
                dbUrl = dbUrl,
                dbUser = dbUser,
                dbPassword = dbPassword,
                jwtSecret = secret,
                jwtIssuer = env["JWT_ISSUER"] ?: "oprygram",
                storageDir = File(env["STORAGE_DIR"] ?: "./server-data/files"),
                // Пустое значение оставляет URL-ы файлов относительными. Это важно для
                // динамического HTTPS-домена localhost.run/Cloudflare Tunnel.
                publicBaseUrl = env["PUBLIC_BASE_URL"]?.trim()?.trimEnd('/').orEmpty(),
                webDir = File(env["WEB_DIR"] ?: "./docs"),
                ownerUsername = ownerUsername,
                ownerPassword = ownerPassword,
                maxUploadBytes = env["MAX_UPLOAD_BYTES"]?.toLongOrNull() ?: (25L * 1024 * 1024),
                releasesDir = File(env["RELEASES_DIR"] ?: "./server-data/releases"),
                maxApkBytes = env["MAX_APK_BYTES"]?.toLongOrNull() ?: (300L * 1024 * 1024),
                ciToken = env["CI_UPLOAD_TOKEN"]?.takeIf { it.length >= 24 },
                botToken = botToken,
                botUsername = botUsername,
                authBotToken = authBotToken,
                authBotUsername = authBotUsername,
                botChannel = env["BOT_CHANNEL"]?.takeIf { it.isNotBlank() },
                botApiUrl = (env["BOT_API_URL"]?.takeIf { it.isNotBlank() } ?: "https://api.telegram.org").trimEnd('/'),
                botMaxSendBytes = env["BOT_MAX_SEND_BYTES"]?.toLongOrNull() ?: (50L * 1024 * 1024),
                trustProxy = trustProxy,
                sharedBot = sharedBot,
            )
        }
    }
}
