package app.oprygram.server

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.slf4j.Logger

/** Текст подписи к APK. Лимит Telegram на подпись — 1024 символа. */
fun releaseCaption(r: ReleaseInfo): String {
    val sb = StringBuilder()
    sb.append("<b>DamonGram ${Fmt.escapeHtml(r.versionName)}</b> (сборка ${r.versionCode})\n")
    sb.append("Размер: ${Fmt.size(r.sizeBytes)}\n")
    sb.append("SHA-256: <code>${r.sha256}</code>\n")
    r.certSha256?.let { sb.append("Подпись: <code>$it</code>\n") }
    if (r.notes.isNotBlank()) sb.append("\n").append(Fmt.escapeHtml(r.notes.take(400)))
    return sb.toString().take(1024)
}

/** Разбор данных inline-кнопок: "dl:latest", "dl:<id>", "list". */
sealed interface BotAction {
    data object Latest : BotAction
    data object Versions : BotAction
    data class Download(val id: Long) : BotAction
}

fun parseCallback(data: String): BotAction? = when {
    data == "dl:latest" -> BotAction.Latest
    data == "list" -> BotAction.Versions
    data.startsWith("dl:") -> data.removePrefix("dl:").toLongOrNull()?.let { BotAction.Download(it) }
    else -> null
}

class BotService(
    private val cfg: AppConfig,
    private val api: TelegramApi,
    private val releases: ReleaseService,
    private val log: Logger,
    private val authBot: AuthBotService? = null,
    private val onUsernameResolved: ((String) -> Unit)? = null,
) {
    private val downloadLimiter = RateLimiter(maxHits = 5, windowMs = 60_000)
    private val hex64 = Regex("^[0-9a-fA-F]{64}$")

    fun start(scope: CoroutineScope): Job = scope.launch(Dispatchers.IO) { pollLoop() }

    private fun commandsList(): List<Pair<String, String>> = buildList {
        add("start" to "Открыть меню")
        add("app" to "Открыть DamonGram Mini App")
        add("latest" to "Скачать последнюю версию APK")
        add("apk" to "Скачать последнюю версию APK")
        add("versions" to "Список доступных версий APK")
        add("verify" to "Проверить SHA-256 файла APK")
        if (authBot != null) addAll(authBot.commandsList())
        add("subscribe" to "Включить уведомления о релизах")
        add("stop" to "Отключить уведомления о релизах")
    }

    private suspend fun pollLoop() {
        runCatching { api.call("deleteWebhook") } // getUpdates не работает, пока установлен webhook
        val actualUsername = api.getMeUsername()?.also { onUsernameResolved?.invoke(it) } ?: cfg.botUsername
        runCatching { api.setMyCommands(commandsList()) }
        var offset = 0L
        val mode = if (authBot != null) " (APK + AUTH)" else ""
        log.info("Telegram-бот @$actualUsername запущен$mode")
        while (currentCoroutineContext().isActive) {
            try {
                val updates = api.call(
                    "getUpdates",
                    buildJsonObject {
                        put("offset", offset)
                        put("timeout", 30)
                        putJsonArray("allowed_updates") { add("message"); add("callback_query"); add("pre_checkout_query") }
                    },
                    timeoutSec = 45,
                ).jsonArray
                for (u in updates) {
                    val obj = u.jsonObject
                    offset = obj["update_id"]!!.jsonPrimitive.long + 1
                    try {
                        handle(obj)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        log.warn("Ошибка обработки обновления: ${e.message}")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: TelegramException) {
                log.warn("Telegram API: ${e.code} ${e.message}")
                delay(((e.retryAfter ?: if (e.code == 409) 15 else 5) * 1000L))
            } catch (e: Exception) {
                log.warn("Сбой опроса Telegram: ${e.message}")
                delay(5_000)
            }
        }
    }

    internal suspend fun handle(update: JsonObject) {
        update["pre_checkout_query"]?.jsonObject?.let { pcq ->
            val pcqId = pcq["id"]!!.jsonPrimitive.content
            val payload = pcq["invoice_payload"]?.jsonPrimitive?.content.orEmpty()
            val ok = payload.startsWith("fragment:")
            withContext(Dispatchers.IO) {
                api.call(
                    "answerPreCheckoutQuery",
                    buildJsonObject {
                        put("pre_checkout_query_id", pcqId)
                        put("ok", ok)
                        if (!ok) put("error_message", "Неизвестный тип заказа DamonGram")
                    },
                )
            }
            return
        }
        update["callback_query"]?.jsonObject?.let { cb ->
            val data = cb["data"]?.jsonPrimitive?.content.orEmpty()
            if (data.startsWith("auth:") && authBot != null) {
                authBot.handleCallback(cb)
            } else {
                handleCallback(cb)
            }
            return
        }
        val msg = update["message"]?.jsonObject ?: return
        val chat = msg["chat"]!!.jsonObject
        if (chat["type"]?.jsonPrimitive?.content != "private") return // работаем только в личных чатах
        val chatId = chat["id"]!!.jsonPrimitive.long
        msg["successful_payment"]?.jsonObject?.let { sp ->
            val payload = sp["invoice_payload"]?.jsonPrimitive?.content.orEmpty()
            val chargeId = sp["telegram_payment_charge_id"]?.jsonPrimitive?.content
            val orderId = payload.removePrefix("fragment:").toLongOrNull()
            if (orderId != null) {
                val resMsg = runCatching { dbQuery { fulfillFragmentOrder(orderId, chargeId) } }
                    .getOrElse { "Ошибка активации заказа: ${it.message}" }
                send(chatId, "✅ $resMsg")
            }
            return
        }
        val from = msg["from"]?.jsonObject
        val firstName = Fmt.escapeHtml(from?.get("first_name")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "Вампир")
        val usernameTag = from?.get("username")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { " @$it" }.orEmpty()
        val text = msg["text"]?.jsonPrimitive?.content?.trim() ?: return
        val parts = text.split(Regex("\\s+"), limit = 2)
        val cmd = parts[0].substringBefore('@').lowercase()
        val arg = parts.getOrNull(1)?.trim().orEmpty()

        when (cmd) {
            "/start" -> {
                setSubscribed(chatId, true)
                send(
                    chatId,
                    welcomeText(firstName, usernameTag),
                    mainVampireMenuKeyboard(isClassic = false),
                )
            }
            "/app" -> {
                val markup = api.styledKeyboard(
                    listOf(
                        listOf(TelegramApi.InlineBtn("⚡ Открыть DamonGram Mini App", style = "primary", webAppUrl = miniAppUrl())),
                        listOf(TelegramApi.InlineBtn("🩸 Скачать DamonGram APK", callbackData = "dl:latest", style = "danger")),
                    ),
                )
                send(
                    chatId,
                    "╔═══ ⚡ <b>DamonGram Mini App</b> ═══╗\n" +
                        "◈ Fragment Store · Номера · Профиль ◈\n" +
                        "╚═════════ 🦇 ◈ 🦇 ═════════╝",
                    markup,
                )
            }
            "/latest", "/apk" -> sendRelease(chatId, releases.latest())
            "/versions" -> sendVersions(chatId)
            "/subscribe" -> { setSubscribed(chatId, true); send(chatId, "Уведомления о новых версиях включены.") }
            "/stop" -> { setSubscribed(chatId, false); send(chatId, "Уведомления отключены. Включить: /subscribe") }
            "/verify" -> verify(chatId, arg)
            "/number", "/code", "/reset", "/status" -> {
                if (authBot != null) {
                    authBot.handleMessage(msg)
                } else {
                    send(chatId, "Не понял команду. Доступно: /latest, /apk, /versions, /verify, /stop")
                }
            }
            else -> {
                val hint = if (authBot != null) {
                    "Доступно: /latest, /apk, /versions, /verify, /number, /code, /reset, /status, /stop"
                } else {
                    "Доступно: /latest, /apk, /versions, /verify, /stop"
                }
                send(chatId, "Не понял команду. $hint")
            }
        }
    }

    private fun baseUrl(): String = cfg.publicBaseUrl.ifBlank { "https://oprygram-server.onrender.com" }.trimEnd('/')

    private fun miniAppUrl(): String = "${baseUrl()}/miniapp"

    private fun downloadApkUrl(): String = "${baseUrl()}/download-apk"

    private fun welcomeText(firstName: String, usernameTag: String): String =
        "╔════ 🩸 <b>DamonGram</b> ════╗\n" +
            "◈ <i>The Vampire Diaries Edition</i> ◈\n\n" +
            "Привет, <b>$firstName</b>$usernameTag!\n\n" +
            "✦ Темы: <b>Damon Red</b> · <b>White</b> · <b>Black</b>\n" +
            "✦ 3D-орбита пузырей вокруг аватара\n" +
            "✦ Виртуальные номера <code>+1</code> / <code>+222</code> / <code>+888</code>\n" +
            "✦ Стартовый дар: <b>1000 STARS</b>\n\n" +
            "╚═══════ 🦇 ◈ 🦇 ═══════╝"

    private fun menuHintText(): String =
        "╔════ 🩸 <b>DamonGram</b> ════╗\n" +
            "Выбери раздел ниже или нажми <b>Скачать APK</b>.\n" +
            "╚═══════ 🦇 ◈ 🦇 ═══════╝"

    private fun designPickerKeyboard(): JsonObject = api.styledKeyboard(
        listOf(
            listOf(TelegramApi.InlineBtn("🩸 Новый вампирский дизайн", "menu:vampire", "danger")),
            listOf(TelegramApi.InlineBtn("🦇 Классический дизайн", "menu:classic", "success")),
        ),
    )

    private fun mainVampireMenuKeyboard(isClassic: Boolean): JsonObject {
        val accent = if (isClassic) "primary" else "danger"
        val rows = mutableListOf<List<TelegramApi.InlineBtn>>()
        rows += listOf(TelegramApi.InlineBtn("🩸 Скачать DamonGram APK", callbackData = "dl:latest", style = accent))
        rows += listOf(
            TelegramApi.InlineBtn("⚡ Mini App", style = "primary", webAppUrl = miniAppUrl()),
            TelegramApi.InlineBtn("🌐 Прямая ссылка", style = "success", url = downloadApkUrl()),
        )
        rows += listOf(TelegramApi.InlineBtn("📜 Каталог версий", callbackData = "list"))
        if (authBot != null) {
            rows += listOf(
                TelegramApi.InlineBtn("🕯️ Номер +1/+222", callbackData = "auth:regions", style = "success"),
                TelegramApi.InlineBtn("📞 Мои номера", callbackData = "auth:status"),
            )
            rows += listOf(
                TelegramApi.InlineBtn("🔑 Код входа", callbackData = "auth:code"),
                TelegramApi.InlineBtn("🛡 Сброс пароля", callbackData = "auth:reset"),
            )
        }
        rows += listOf(TelegramApi.InlineBtn("🔄 Сменить дизайн меню", callbackData = "menu:design"))
        return api.styledKeyboard(rows)
    }

    private suspend fun edit(chatId: Long, messageId: Long?, html: String, markup: JsonObject) {
        if (messageId == null) {
            send(chatId, html, markup)
            return
        }
        withContext(Dispatchers.IO) {
            runCatching { api.editMessageText(chatId.toString(), messageId, html, markup) }
                .onFailure { api.sendMessage(chatId.toString(), html, markup) }
        }
    }

    private suspend fun handleCallback(cb: JsonObject) {
        val id = cb["id"]!!.jsonPrimitive.content
        val msgObj = cb["message"]?.jsonObject
        val msgId = msgObj?.get("message_id")?.jsonPrimitive?.long
        val chatId = msgObj?.get("chat")?.jsonObject?.get("id")?.jsonPrimitive?.long
            ?: cb["from"]!!.jsonObject["id"]!!.jsonPrimitive.long
        val data = cb["data"]?.jsonPrimitive?.content.orEmpty()
        withContext(Dispatchers.IO) { runCatching { api.answerCallback(id) } }
        when (data) {
            "menu:design" -> {
                edit(
                    chatId,
                    msgId,
                    "🩸 <b>DamonGram · The Vampire Diaries</b>\n\nВыбери стиль интерфейса бота:",
                    designPickerKeyboard(),
                )
                return
            }
            "menu:vampire", "menu:classic" -> {
                val isClassic = data == "menu:classic"
                edit(
                    chatId,
                    msgId,
                    menuHintText(),
                    mainVampireMenuKeyboard(isClassic),
                )
                return
            }
        }
        when (val action = parseCallback(data)) {
            BotAction.Latest -> sendRelease(chatId, releases.latest())
            BotAction.Versions -> sendVersions(chatId)
            is BotAction.Download -> sendRelease(chatId, releases.byId(action.id))
            null -> Unit
        }
    }

    private suspend fun send(chatId: Long, html: String, markup: JsonObject? = null) =
        withContext(Dispatchers.IO) { api.sendMessage(chatId.toString(), html, markup) }

    private suspend fun sendVersions(chatId: Long) {
        val list = releases.recent(10)
        if (list.isEmpty()) { send(chatId, "Релизов пока нет."); return }
        val rows = list.map { listOf("v${it.versionName} · ${Fmt.size(it.sizeBytes)}" to "dl:${it.id}") }
        send(chatId, "Выберите версию (последние ${list.size}):", api.inlineKeyboard(rows))
    }

    private suspend fun verify(chatId: Long, arg: String) {
        if (arg.isEmpty()) {
            val r = releases.latest()
            val hash = r?.sha256 ?: "—"
            send(
                chatId,
                "Проверка файла: вычислите SHA-256 скачанного APK (на телефоне — Termux: <code>sha256sum файл.apk</code>) " +
                    "и отправьте мне: <code>/verify хеш</code>.\n\nХеш последней версии:\n<code>$hash</code>",
            )
            return
        }
        if (!hex64.matches(arg)) { send(chatId, "Нужен SHA-256: 64 символа 0–9 и a–f."); return }
        val r = releases.bySha256(arg.lowercase())
        if (r != null) {
            send(chatId, "✅ Совпадает с официальной сборкой <b>${Fmt.escapeHtml(r.versionName)}</b> (сборка ${r.versionCode}).")
        } else {
            send(chatId, "❌ Такого хеша нет среди официальных сборок. Не устанавливайте этот файл.")
        }
    }

    /** Отправляет APK. Перед первой загрузкой в Telegram файл на сервере проверяется по SHA-256. */
    private suspend fun sendRelease(chatId: Long, r: ReleaseInfo?) {
        val fallbackMarkup = api.styledKeyboard(
            listOf(
                listOf(TelegramApi.InlineBtn("🌐 Скачать с сервера APK", style = "danger", url = downloadApkUrl())),
                listOf(TelegramApi.InlineBtn("📦 Скачать из GitHub Releases", style = "primary", url = "https://github.com/aliyevaliyev121212-bot/oprygram-android/releases/latest/download/DamonGram.apk")),
                listOf(TelegramApi.InlineBtn("⚡ Открыть Mini App", style = "success", webAppUrl = miniAppUrl())),
            ),
        )
        if (r == null) {
            send(
                chatId,
                "╔═══ 🩸 <b>DamonGram APK</b> ═══╗\n" +
                    "Локальный релиз на сервере ещё не загружен, но вы можете скачать актуальную сборку напрямую:\n" +
                    "╚════════ 🦇 ◈ 🦇 ════════╝",
                fallbackMarkup,
            )
            return
        }
        if (!downloadLimiter.allow("dl:$chatId")) { send(chatId, "Слишком часто. Подождите минуту."); return }
        if (r.sizeBytes > cfg.botMaxSendBytes) {
            log.error("APK ${r.fileName} (${r.sizeBytes} Б) больше лимита отправки ботом (${cfg.botMaxSendBytes} Б)")
            send(
                chatId,
                "╔═══ 🩸 <b>DamonGram ${Fmt.escapeHtml(r.versionName)}</b> ═══╗\n" +
                    "Размер (${Fmt.size(r.sizeBytes)}) больше лимита Telegram-бота. Скачайте напрямую по кнопке ниже:\n" +
                    "╚════════ 🦇 ◈ 🦇 ════════╝",
                fallbackMarkup,
            )
            return
        }
        val caption = releaseCaption(r)
        withContext(Dispatchers.IO) {
            val cached = r.tgFileId
            if (cached != null) {
                try {
                    api.sendDocumentById(chatId.toString(), cached, caption)
                    api.sendMessage(chatId.toString(), "◈ <b>DamonGram</b> · Резервная загрузка и Mini App:", fallbackMarkup)
                    return@withContext
                } catch (e: TelegramException) {
                    log.warn("file_id релиз ${r.id} не принят Telegram (${e.message}), загружаю заново")
                }
            }
            if (!releases.verify(r)) {
                log.error("ЦЕЛОСТНОСТЬ НАРУШЕНА: ${r.fileName} не совпадает с SHA-256 из базы")
                api.sendMessage(chatId.toString(), "⚠️ Файл не прошёл проверку целостности на сервере. Скачайте официальный релиз:", fallbackMarkup)
                return@withContext
            }
            val fileId = api.sendDocumentFile(chatId.toString(), releases.fileOf(r), r.fileName, caption)
            releases.setFileId(r.id, fileId)
            api.sendMessage(chatId.toString(), "◈ <b>DamonGram</b> · Резервная загрузка и Mini App:", fallbackMarkup)
        }
    }

    private suspend fun setSubscribed(chatId: Long, value: Boolean) = dbQuery {
        val exists = BotSubscribers.selectAll().where { BotSubscribers.chatId eq chatId }.any()
        if (exists) {
            BotSubscribers.update({ BotSubscribers.chatId eq chatId }) { it[BotSubscribers.subscribed] = value }
        } else {
            BotSubscribers.insert {
                it[BotSubscribers.chatId] = chatId
                it[BotSubscribers.subscribed] = value
            }
        }
        Unit
    }

    /** Публикация нового релиза: пост с файлом в канал + уведомление подписчикам бота. */
    suspend fun announce(r: ReleaseInfo) {
        try {
            val channel = cfg.botChannel
            if (channel != null) {
                withContext(Dispatchers.IO) {
                    if (!releases.verify(r)) error("Файл релиза не прошёл проверку целостности")
                    if (r.sizeBytes > cfg.botMaxSendBytes) error("Файл больше лимита отправки ботом")
                    val fileId = api.sendDocumentFile(channel, releases.fileOf(r), r.fileName, releaseCaption(r) + "\n\n#релиз")
                    if (r.tgFileId == null) releases.setFileId(r.id, fileId)
                }
                log.info("Релиз ${r.versionName} опубликован в канале")
            }
            val ids = dbQuery {
                BotSubscribers.selectAll().where { BotSubscribers.subscribed eq true }.map { it[BotSubscribers.chatId] }
            }
            if (channel == null && r.tgFileId == null && ids.isNotEmpty() && r.sizeBytes <= cfg.botMaxSendBytes) {
                runCatching { sendRelease(ids.first(), r) }
                    .onFailure { log.warn("Не удалось предварительно кэшировать tgFileId: ${it.message}") }
            }
            val markup = api.inlineKeyboard(listOf(listOf("⬇️ Скачать" to "dl:${r.id}")))
            val text = "🆕 Вышла версия <b>${Fmt.escapeHtml(r.versionName)}</b> (${Fmt.size(r.sizeBytes)})" +
                if (r.notes.isNotBlank()) "\n\n" + Fmt.escapeHtml(r.notes.take(400)) else ""
            var sent = 0
            for (chatId in ids) {
                if (notifyOne(chatId, text, markup)) sent++
                delay(50) // не превышаем лимит Telegram (~30 сообщений в секунду)
            }
            releases.markAnnounced(r.id)
            log.info("Уведомления о релизе ${r.versionName}: доставлено $sent из ${ids.size}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Не удалось опубликовать релиз ${r.versionName}: ${e.message}")
        }
    }

    private suspend fun notifyOne(chatId: Long, text: String, markup: JsonObject): Boolean {
        repeat(2) {
            try {
                withContext(Dispatchers.IO) { api.sendMessage(chatId.toString(), text, markup) }
                return true
            } catch (e: TelegramException) {
                when {
                    e.code == 403 -> { setSubscribed(chatId, false); return false } // пользователь заблокировал бота
                    e.code == 429 -> delay((e.retryAfter ?: 5) * 1000L)
                    else -> return false
                }
            } catch (e: java.io.IOException) {
                return false
            }
        }
        return false
    }
}
