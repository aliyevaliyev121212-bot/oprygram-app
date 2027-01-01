package app.oprygram.server

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.buildJsonObject
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.javatime.timestamp
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object FragmentOrders : Table("fragment_orders") {
    val id = long("id").autoIncrement()
    val userId = long("user_id")
    val itemType = varchar("item_type", 32)
    val itemKey = varchar("item_key", 64)
    val title = varchar("title", 128)
    val currency = varchar("currency", 16)
    val amount = long("amount")
    val status = varchar("status", 24).default("PENDING")
    val idempotencyKey = varchar("idempotency_key", 128).nullable()
    val tgPaymentChargeId = varchar("tg_payment_charge_id", 128).nullable()
    val createdAt = timestamp("created_at").clientDefault { Instant.now() }
    val paidAt = timestamp("paid_at").nullable()
    override val primaryKey = PrimaryKey(id)
}

@Serializable
data class MiniAppAuthRequest(val initData: String)

@Serializable
data class FragmentCatalogItemDto(
    val id: String,
    val type: String,
    val title: String,
    val description: String,
    val priceStars: Long,
    val priceXtr: Long,
    val priceRub: Long?,
    val requiresInput: Boolean = false,
    val inputHint: String? = null,
)

@Serializable
data class FragmentBuyRequest(
    val itemId: String,
    val currency: String, // STARS | XTR | RUB
    val customValue: String? = null,
    val idempotencyKey: String? = null,
)

@Serializable
data class FragmentBuyResponse(
    val orderId: Long,
    val status: String,
    val message: String,
    val invoiceUrl: String? = null,
)

@Serializable
data class FragmentOrderDto(
    val id: Long,
    val itemType: String,
    val itemKey: String,
    val title: String,
    val currency: String,
    val amount: Long,
    val status: String,
    val createdAt: String,
    val paidAt: String? = null,
)

data class VerifiedTgWebAppUser(
    val telegramUserId: Long,
    val username: String?,
    val firstName: String?,
)

private val miniJson = Json { ignoreUnknownKeys = true }

private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key, "HmacSHA256"))
    return mac.doFinal(data)
}

/**
 * Официальная проверка Telegram WebApp initData (HMAC-SHA256 с ключом "WebAppData").
 */
fun verifyTelegramInitData(initData: String, botToken: String, nowEpochSec: Long = Instant.now().epochSecond): VerifiedTgWebAppUser? {
    if (initData.isBlank() || botToken.isBlank()) return null
    val pairs = initData.split('&').mapNotNull { part ->
        val idx = part.indexOf('=')
        if (idx <= 0) return@mapNotNull null
        val k = URLDecoder.decode(part.substring(0, idx), StandardCharsets.UTF_8)
        val v = URLDecoder.decode(part.substring(idx + 1), StandardCharsets.UTF_8)
        k to v
    }
    val hashHex = pairs.firstOrNull { it.first == "hash" }?.second?.lowercase() ?: return null
    if (hashHex.length != 64) return null

    val authDate = pairs.firstOrNull { it.first == "auth_date" }?.second?.toLongOrNull() ?: return null
    if (nowEpochSec - authDate > 86_400L || authDate - nowEpochSec > 300L) return null

    val dataCheckString = pairs
        .filter { it.first != "hash" }
        .sortedBy { it.first }
        .joinToString("\n") { "${it.first}=${it.second}" }

    val secretKey = hmacSha256("WebAppData".toByteArray(StandardCharsets.UTF_8), botToken.toByteArray(StandardCharsets.UTF_8))
    val computedHex = hmacSha256(secretKey, dataCheckString.toByteArray(StandardCharsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    if (!MessageDigest.isEqual(computedHex.toByteArray(), hashHex.toByteArray())) return null

    val userJsonStr = pairs.firstOrNull { it.first == "user" }?.second ?: return null
    val userObj = runCatching { miniJson.parseToJsonElement(userJsonStr).jsonObject }.getOrNull() ?: return null
    val tgId = userObj["id"]?.jsonPrimitive?.longOrNull ?: return null
    val username = userObj["username"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    val firstName = userObj["first_name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    return VerifiedTgWebAppUser(tgId, username, firstName)
}

private val FRAGMENT_CATALOG = listOf(
    FragmentCatalogItemDto(
        id = "vip_888",
        type = "VIP_NUMBER",
        title = "VIP-номер +888",
        description = "Коллекционный анонимный номер формата +888 (укажите 4–10 цифр).",
        priceStars = 5000,
        priceXtr = 250,
        priceRub = null,
        requiresInput = true,
        inputHint = "Например: 777777",
    ),
    FragmentCatalogItemDto(
        id = "nft_username",
        type = "NFT_USERNAME",
        title = "NFT-имя пользователя",
        description = "Закрепление уникального @username в сети DamonGram.",
        priceStars = 3000,
        priceXtr = 150,
        priceRub = null,
        requiresInput = true,
        inputHint = "Новый @username (без @)",
    ),
    FragmentCatalogItemDto(
        id = "verified_badge",
        type = "VERIFIED_BADGE",
        title = "Верифицированный значок",
        description = "Официальная отметка верификации профиля DamonGram.",
        priceStars = 2000,
        priceXtr = 100,
        priceRub = null,
        requiresInput = false,
    ),
    FragmentCatalogItemDto(
        id = "admin_rights",
        type = "ADMIN_RIGHTS",
        title = "Права ADMIN (базовая модерация)",
        description = "Назначение роли ADMIN в DamonGram с базовым доступом к панели.",
        priceStars = 10000,
        priceXtr = 500,
        priceRub = null,
        requiresInput = false,
    ),
)

fun Transaction.fulfillFragmentOrder(orderId: Long, tgChargeId: String? = null): String {
    val row = FragmentOrders.selectAll().where { FragmentOrders.id eq orderId }.singleOrNull()
        ?: notFound("Заказ не найден")
    if (row[FragmentOrders.status] == "PAID") return "Заказ уже выполнен"
    if (tgChargeId != null) {
        val dup = FragmentOrders.selectAll().where { FragmentOrders.tgPaymentChargeId eq tgChargeId }.any()
        if (dup) conflict("Платёж уже был зачислен")
    }

    val uid = row[FragmentOrders.userId]
    val itemType = row[FragmentOrders.itemType]
    val itemKey = row[FragmentOrders.itemKey]
    val now = Instant.now()

    when (itemType) {
        "VIP_NUMBER" -> {
            if (VirtualNumbers.selectAll().where { VirtualNumbers.number eq itemKey }.any()) {
                conflict("Номер $itemKey уже занят")
            }
            VirtualNumbers.insert {
                it[VirtualNumbers.number] = itemKey
                it[VirtualNumbers.regionCode] = "+888"
                it[VirtualNumbers.userId] = uid
            }
        }
        "NFT_USERNAME" -> {
            val taken = Users.selectAll().where { Users.username eq itemKey }.any()
            if (taken) conflict("Имя @$itemKey уже занято")
            Users.update({ Users.id eq uid }) {
                it[Users.username] = itemKey
                it[Users.updatedAt] = now
            }
        }
        "VERIFIED_BADGE" -> {
            Users.update({ Users.id eq uid }) {
                it[Users.verifiedBadge] = true
                it[Users.updatedAt] = now
            }
        }
        "ADMIN_RIGHTS" -> {
            val currentRole = Users.selectAll().where { Users.id eq uid }.singleOrNull()?.get(Users.role)
            if (currentRole != "OWNER") {
                Users.update({ Users.id eq uid }) {
                    it[Users.role] = "ADMIN"
                    it[Users.updatedAt] = now
                }
                if (!AdminPermissions.selectAll().where { AdminPermissions.userId eq uid }.any()) {
                    AdminPermissions.insert {
                        it[AdminPermissions.userId] = uid
                        it[AdminPermissions.canBan] = true
                        it[AdminPermissions.canUnban] = true
                        it[AdminPermissions.updatedBy] = uid
                    }
                }
            }
        }
    }

    FragmentOrders.update({ FragmentOrders.id eq orderId }) {
        it[FragmentOrders.status] = "PAID"
        it[FragmentOrders.paidAt] = now
        if (tgChargeId != null) it[FragmentOrders.tgPaymentChargeId] = tgChargeId
    }
    createNotification(uid, "FRAGMENT_ORDER", "Покупка в Fragment Store", "Товар «${row[FragmentOrders.title]}» активирован.")
    return "Товар «${row[FragmentOrders.title]}» успешно активирован"
}

fun Route.fragmentStoreRoutes(cfg: AppConfig, urls: Urls, botApi: TelegramApi?) {
    post("/api/miniapp/auth") {
        val req = call.receive<MiniAppAuthRequest>()
        val token = cfg.botToken ?: cfg.authBotToken
            ?: throw ApiException(HttpStatusCode.ServiceUnavailable, "Telegram Bot не настроен на сервере")
        val verified = verifyTelegramInitData(req.initData, token)
            ?: throw ApiException(HttpStatusCode.Unauthorized, "Неверная подпись Telegram initData")

        val resp = dbQuery {
            var userRow = Users.selectAll().where { Users.telegramUserId eq verified.telegramUserId }.singleOrNull()
            if (userRow == null) {
                val baseName = (verified.username ?: "tg_${verified.telegramUserId}")
                    .lowercase()
                    .replace(Regex("[^a-z0-9_]"), "")
                    .take(20)
                    .ifBlank { "tg_${verified.telegramUserId}" }
                var candidate = if (baseName.length < 3) "tg_${verified.telegramUserId}" else baseName
                if (Users.selectAll().where { Users.username eq candidate }.any()) {
                    candidate = "${candidate.take(18)}_${verified.telegramUserId.toString().takeLast(4)}"
                }
                val newId = Users.insert {
                    it[Users.username] = candidate
                    it[Users.displayName] = verified.firstName?.take(64) ?: candidate
                    it[Users.passwordHash] = at.favre.lib.crypto.bcrypt.BCrypt.withDefaults()
                        .hashToString(12, UUID.randomUUID().toString().toCharArray())
                    it[Users.telegramUserId] = verified.telegramUserId
                    it[Users.role] = "USER"
                }[Users.id]
                grantWelcomeBonusIfEligible(newId)
                userRow = Users.selectAll().where { Users.id eq newId }.single()
            }
            if (userRow[Users.isBanned]) forbidden("Аккаунт заблокирован")
            val uid = userRow[Users.id]
            val jwt = createSessionToken(cfg, uid, "Telegram Mini App")
            val nums = numbersOf(uid)
            AuthResponse(jwt, userDto(userRow, urls).copy(numbers = nums))
        }
        call.respond(resp)
    }

    get("/api/fragment/catalog") {
        call.respond(FRAGMENT_CATALOG)
    }

    authenticate("auth") {
        get("/api/fragment/orders") {
            val uid = call.requireActiveUser()
            val list = dbQuery {
                FragmentOrders.selectAll()
                    .where { FragmentOrders.userId eq uid }
                    .orderBy(FragmentOrders.id, SortOrder.DESC)
                    .limit(50)
                    .map {
                        FragmentOrderDto(
                            id = it[FragmentOrders.id],
                            itemType = it[FragmentOrders.itemType],
                            itemKey = it[FragmentOrders.itemKey],
                            title = it[FragmentOrders.title],
                            currency = it[FragmentOrders.currency],
                            amount = it[FragmentOrders.amount],
                            status = it[FragmentOrders.status],
                            createdAt = it[FragmentOrders.createdAt].toString(),
                            paidAt = it[FragmentOrders.paidAt]?.toString(),
                        )
                    }
            }
            call.respond(list)
        }

        post("/api/fragment/buy") {
            val uid = call.requireActiveUser()
            val req = call.receive<FragmentBuyRequest>()
            val item = FRAGMENT_CATALOG.firstOrNull { it.id == req.itemId }
                ?: notFound("Товар не найден")
            val currency = req.currency.trim().uppercase()
            if (currency == "RUB") {
                throw ApiException(
                    HttpStatusCode.NotImplemented,
                    "Оплата в рублях требует подключения внешнего платёжного провайдера (эквайринга) в настройках сервера.",
                )
            }
            if (currency !in setOf("STARS", "XTR")) {
                badRequest("Поддерживаются валюты: STARS (DamonGram) или XTR (Telegram Stars)")
            }

            val itemKey = when (item.type) {
                "VIP_NUMBER" -> {
                    val (full, err) = PhoneNumbers.normalizeCustom("+888", req.customValue.orEmpty(), 4, 10)
                    full ?: badRequest(err ?: "Некорректный номер +888")
                }
                "NFT_USERNAME" -> {
                    val clean = req.customValue.orEmpty().trim().removePrefix("@").lowercase()
                    Validation.username(clean)?.let { badRequest(it) }
                    clean
                }
                else -> item.id
            }

            val idem = req.idempotencyKey?.trim()?.takeIf { it.isNotEmpty() }?.take(120)

            if (currency == "STARS") {
                val res = dbQuery {
                    if (idem != null) {
                        val existing = FragmentOrders.selectAll().where { FragmentOrders.idempotencyKey eq idem }.singleOrNull()
                        if (existing != null) {
                            return@dbQuery FragmentBuyResponse(
                                orderId = existing[FragmentOrders.id],
                                status = existing[FragmentOrders.status],
                                message = "Заказ уже обработан",
                            )
                        }
                    }
                    changeStars(uid, -item.priceStars, "fragment_${item.id}")
                    val orderId = FragmentOrders.insert {
                        it[FragmentOrders.userId] = uid
                        it[FragmentOrders.itemType] = item.type
                        it[FragmentOrders.itemKey] = itemKey
                        it[FragmentOrders.title] = if (item.requiresInput) "${item.title} ($itemKey)" else item.title
                        it[FragmentOrders.currency] = "STARS"
                        it[FragmentOrders.amount] = item.priceStars
                        it[FragmentOrders.status] = "PENDING"
                        it[FragmentOrders.idempotencyKey] = idem
                    }[FragmentOrders.id]
                    val msg = fulfillFragmentOrder(orderId)
                    FragmentBuyResponse(orderId = orderId, status = "PAID", message = msg)
                }
                call.respond(res)
                return@post
            }

            // Currency == "XTR" (Official Telegram Stars invoice link)
            val api = botApi ?: throw ApiException(
                HttpStatusCode.ServiceUnavailable,
                "Telegram Bot не настроен: оплата Telegram Stars (XTR) недоступна",
            )
            val orderId = dbQuery {
                FragmentOrders.insert {
                    it[FragmentOrders.userId] = uid
                    it[FragmentOrders.itemType] = item.type
                    it[FragmentOrders.itemKey] = itemKey
                    it[FragmentOrders.title] = if (item.requiresInput) "${item.title} ($itemKey)" else item.title
                    it[FragmentOrders.currency] = "XTR"
                    it[FragmentOrders.amount] = item.priceXtr
                    it[FragmentOrders.status] = "PENDING"
                    it[FragmentOrders.idempotencyKey] = idem
                }[FragmentOrders.id]
            }
            val invoiceUrl = withContext(Dispatchers.IO) {
                api.call(
                    "createInvoiceLink",
                    buildJsonObject {
                        put("title", item.title)
                        put("description", item.description)
                        put("payload", "fragment:$orderId")
                        put("currency", "XTR")
                        putJsonArray("prices") {
                            addJsonObject {
                                put("label", item.title)
                                put("amount", item.priceXtr)
                            }
                        }
                    },
                ).jsonPrimitive.content
            }
            call.respond(
                FragmentBuyResponse(
                    orderId = orderId,
                    status = "PENDING",
                    message = "Счёт Telegram Stars создан",
                    invoiceUrl = invoiceUrl,
                ),
            )
        }
    }
}
