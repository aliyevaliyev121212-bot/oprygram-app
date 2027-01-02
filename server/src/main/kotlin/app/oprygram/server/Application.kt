package app.oprygram.server

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.http.HttpStatusCode
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.callloging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.http.content.default
import io.ktor.server.http.content.staticFiles
import io.ktor.server.plugins.partialcontent.PartialContent
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

@Serializable
data class SystemStatusDto(
    val status: String,
    val version: String,
    val apkBotEnabled: Boolean,
    val authBotEnabled: Boolean,
    val botChannelConfigured: Boolean,
    val ciUploadEnabled: Boolean,
    val trustProxy: Boolean,
)

@Serializable
data class DamongramEndpointDto(
    val host: String,
    val port: Int,
    val address: String,
    val updatedAt: String,
)

const val APP_VERSION = "1.0.0"

fun main() {
    val cfg = AppConfig.fromEnv()
    Db.init(cfg)
    Db.ensureOwner(cfg)
    embeddedServer(Netty, port = cfg.port, host = "0.0.0.0") { module(cfg) }.start(wait = true)
}

fun Application.module(cfg: AppConfig) {
    val urls = Urls(cfg.publicBaseUrl)
    val storage = FileStorage(cfg.storageDir, cfg.maxUploadBytes)
    val releases = ReleaseService(cfg)
    val chatHub = ChatHub()

    val botScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val resolvedAuthBotUsername = AtomicReference(cfg.authBotUsername)
    val apkBot: BotService?
    val authBot: AuthBotService?
    var miniAppBotApi: TelegramApi? = null
    if (cfg.sharedBot && cfg.botToken != null) {
        val sharedApi = TelegramApi(cfg.botToken, cfg.botApiUrl)
        miniAppBotApi = sharedApi
        val sharedAuth = AuthBotService(cfg, sharedApi, log) { resolvedAuthBotUsername.set(it) }
        val sharedApk = BotService(cfg, sharedApi, releases, log, authBot = sharedAuth) { resolvedAuthBotUsername.set(it) }
        sharedApk.start(botScope)
        apkBot = sharedApk
        authBot = sharedAuth
    } else {
        val apkApi = cfg.botToken?.let { TelegramApi(it, cfg.botApiUrl) }
        miniAppBotApi = apkApi ?: cfg.authBotToken?.let { TelegramApi(it, cfg.botApiUrl) }
        apkBot = apkApi?.let { BotService(cfg, it, releases, log) }
        if (apkBot != null) apkBot.start(botScope) else log.warn("BOT_TOKEN не задан: DamonGram APK BOT отключён")

        authBot = cfg.authBotToken?.let {
            AuthBotService(cfg, TelegramApi(it, cfg.botApiUrl), log) { name -> resolvedAuthBotUsername.set(name) }
        }
        if (authBot != null) authBot.start(botScope) else log.warn("AUTH_BOT_TOKEN не задан: DamonGram AUTH BOT отключён")
    }

    if (cfg.ciToken == null) log.warn("CI_UPLOAD_TOKEN не задан или короче 24 символов: /api/ci/releases отключён")

    environment.monitor.subscribe(ApplicationStopped) { botScope.cancel() }

    botScope.launch {
        runCatching { CatalogSeeder.seed(storage) }
            .onSuccess { if (it > 0) log.info("Импортировано подарков в каталог: $it") }
            .onFailure { log.warn("Не удалось импортировать каталог подарков", it) }
    }

    // Логируем только путь без query string, чтобы JWT из /ws/chat?token=... не попадал в логи
    install(CallLogging) {
        format { call ->
            val status = call.response.status()
            val method = call.request.httpMethod.value
            val path = call.request.path()
            "$status: $method $path"
        }
    }
    intercept(ApplicationCallPipeline.Plugins) {
        call.response.header("X-Content-Type-Options", "nosniff")
        call.response.header("X-Frame-Options", "DENY")
        call.response.header("Referrer-Policy", "no-referrer")
    }
    install(PartialContent)
    if (cfg.trustProxy) {
        // localhost.run/Cloudflare завершают TLS снаружи и проксируют HTTP внутрь.
        // Плагин переносит схему/host из X-Forwarded-* в origin Ktor.
        install(XForwardedHeaders)
    }
    install(CORS) {
        // Web-клиент работает same-origin, но эти разрешения нужны для APK/внешних
        // интеграций, открытых через HTTPS-туннель.
        allowHost("*.lhr.life", schemes = listOf("http", "https"))
        allowHost("*.trycloudflare.com", schemes = listOf("http", "https"))
        allowHost("localhost", schemes = listOf("http", "https"))
        allowHost("127.0.0.1", schemes = listOf("http", "https"))
        envCorsHosts().forEach { allowHost(it, schemes = listOf("http", "https")) }
        allowMethod(HttpMethod.Get)
        allowMethod(HttpMethod.Post)
        allowMethod(HttpMethod.Put)
        allowMethod(HttpMethod.Patch)
        allowMethod(HttpMethod.Delete)
        allowMethod(HttpMethod.Options)
        allowHeader(HttpHeaders.Authorization)
        allowHeader(HttpHeaders.ContentType)
        allowHeader(HttpHeaders.Accept)
        allowHeader("X-CI-Token")
        maxAgeInSeconds = 3600
    }
    install(WebSockets) {
        pingPeriod = Duration.ofSeconds(20)
        timeout = Duration.ofSeconds(30)
        maxFrameSize = 1L * 1024 * 1024
        masking = false
    }
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
    }
    install(StatusPages) {
        exception<ApiException> { call, e -> call.respond(e.status, ErrorBody(e.message)) }
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorBody("Некорректный запрос"))
        }
        exception<SerializationException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorBody("Некорректный JSON"))
        }
        exception<Throwable> { call, e ->
            call.application.log.error("Необработанная ошибка", e)
            call.respond(HttpStatusCode.InternalServerError, ErrorBody("Внутренняя ошибка сервера"))
        }
    }
    install(Authentication) {
        jwt("auth") {
            verifier(JWT.require(Algorithm.HMAC256(cfg.jwtSecret)).withIssuer(cfg.jwtIssuer).build())
            validate { cred -> if (cred.payload.getClaim("uid").asLong() != null) JWTPrincipal(cred.payload) else null }
            challenge { _, _ -> call.respond(HttpStatusCode.Unauthorized, ErrorBody("Нужна авторизация")) }
        }
    }
    routing {
        get("/health") { call.respond(HealthDto("ok", APP_VERSION, Instant.now().toString())) }
        get("/api/damongram-endpoint") {
            val ep = dbQuery {
                val h = getSettingStr("mtproto_host", "172.234.161.68").trim().ifEmpty { "172.234.161.68" }
                val p = getSettingLong("mtproto_port", 41775L).toInt().takeIf { it in 1..65535 } ?: 41775
                val ts = PlatformSettings.selectAll()
                    .where { PlatformSettings.settingKey eq "mtproto_host" }
                    .singleOrNull()?.get(PlatformSettings.updatedAt)?.toString() ?: Instant.now().toString()
                DamongramEndpointDto(host = h, port = p, address = "$h:$p", updatedAt = ts)
            }
            call.response.header("Cache-Control", "no-store")
            call.respond(ep)
        }
        get("/api/system/status") {
            call.respond(
                SystemStatusDto(
                    status = "ok",
                    version = APP_VERSION,
                    apkBotEnabled = apkBot != null,
                    authBotEnabled = authBot != null,
                    botChannelConfigured = cfg.botChannel != null,
                    ciUploadEnabled = cfg.ciToken != null,
                    trustProxy = cfg.trustProxy,
                ),
            )
        }
        fileRoutes(storage, urls)
        authRoutes(
            cfg = cfg,
            storage = storage,
            urls = urls,
            sendAuthCodeToTelegram = authBot?.let { bot -> { tgId, html -> bot.sendDirect(tgId, html) } },
            authBotUsername = { resolvedAuthBotUsername.get() },
        )
        numberRoutes()
        economyRoutes()
        catalogRoutes(urls)
        marketRoutes(urls)
        chatRoutes(cfg, chatHub, urls)
        roomRoutes(chatHub, urls)
        botCatalogRoutes(urls)
        ownerRoutes(storage, urls)
        adminRoutes(urls)
        ownerToolsRoutes(releases)
        releaseRoutes(cfg, releases) { release -> if (apkBot != null) botScope.launch { apkBot.announce(release) } }
        fragmentStoreRoutes(cfg, urls, miniAppBotApi)
        get("/") { call.respondRedirect("/owner-studio-preview.html") }
        get("/admin") { call.respondRedirect("/owner-studio-preview.html") }
        get("/app") { call.respondRedirect("/miniapp.html?v=4") }
        get("/miniapp") { call.respondRedirect("/miniapp.html?v=4") }
        get("/owner") { call.respondRedirect("/owner-studio-preview.html") }
        get("/owner-studio") { call.respondRedirect("/owner-studio-preview.html") }
        staticFiles("/assets", File("assets"))
        staticFiles("/", cfg.webDir) { default("index.html") }
    }
}

private fun envCorsHosts(): List<String> =
    System.getenv("CORS_ORIGINS")
        ?.split(',')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.mapNotNull { origin ->
            origin.removePrefix("https://").removePrefix("http://")
                .substringBefore('/')
                .takeIf { it.isNotBlank() }
        }
        .orEmpty()
