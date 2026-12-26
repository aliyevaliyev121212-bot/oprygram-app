package app.oprygram.server

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.time.Instant
import java.time.temporal.ChronoUnit

private const val MAX_GRANT_STARS = 1_000_000_000L

fun Route.ownerRoutes(storage: FileStorage, urls: Urls) {
    authenticate("auth") {
        route("/api/owner") {

            get("/users") {
                call.requireOwner()
                val q = call.request.queryParameters["query"].orEmpty().trim().lowercase()
                val list = dbQuery {
                    val users = Users.selectAll().orderBy(Users.id, SortOrder.DESC).limit(200)
                        .map { userDto(it, urls) }
                        .filter { q.isEmpty() || it.username.contains(q) || it.displayName.lowercase().contains(q) }
                    val nums = numbersByUser(users.map { it.id })
                    users.map { it.copy(numbers = nums[it.id].orEmpty()) }
                }
                call.respond(list)
            }

            post("/users/ban") {
                val owner = call.requireOwner()
                val req = call.receive<BanUserRequest>()
                val msg = dbQuery {
                    val target = findUserByName(req.username)
                    if (target[Users.role] == "OWNER") forbidden("Нельзя заблокировать OWNER")
                    val tid = target[Users.id]
                    val now = Instant.now()
                    Users.update({ Users.id eq tid }) {
                        it[Users.isBanned] = req.banned
                        it[Users.banReason] = if (req.banned) req.reason?.trim()?.take(256) else null
                        it[Users.updatedAt] = now
                    }
                    if (req.banned) {
                        UserSessions.update({ (UserSessions.userId eq tid) and (UserSessions.revokedAt.isNull()) }) {
                            it[UserSessions.revokedAt] = now
                        }
                    }
                    audit(owner, if (req.banned) "user_ban" else "user_unban", "user=${req.username} reason=${req.reason}")
                    if (req.banned) "Пользователь ${req.username} заблокирован" else "Пользователь ${req.username} разблокирован"
                }
                call.respond(OkBody(message = msg))
            }

            post("/users/role") {
                val owner = call.requireOwner()
                val req = call.receive<SetRoleRequest>()
                val role = req.role.trim().uppercase()
                if (role !in setOf("USER", "ADMIN")) badRequest("role: USER или ADMIN")
                val msg = dbQuery {
                    val target = findUserByName(req.username)
                    if (target[Users.role] == "OWNER") forbidden("Роль OWNER нельзя менять")
                    val tid = target[Users.id]
                    Users.update({ Users.id eq tid }) {
                        it[Users.role] = role
                        it[Users.updatedAt] = Instant.now()
                    }
                    if (role == "ADMIN") {
                        val exists = AdminPermissions.selectAll()
                            .where { AdminPermissions.userId eq tid }.any()
                        if (exists) {
                            AdminPermissions.update({ AdminPermissions.userId eq tid }) {
                                it[AdminPermissions.canBan] = false
                                it[AdminPermissions.canUnban] = false
                                it[AdminPermissions.canGrantStars] = false
                                it[AdminPermissions.canGrantGift] = false
                                it[AdminPermissions.updatedBy] = owner
                                it[AdminPermissions.updatedAt] = Instant.now()
                            }
                        } else {
                            AdminPermissions.insert {
                                it[AdminPermissions.userId] = tid
                                it[AdminPermissions.updatedBy] = owner
                            }
                        }
                    } else {
                        AdminPermissions.deleteWhere { AdminPermissions.userId eq tid }
                    }
                    audit(owner, "role_set", "to=${req.username} role=$role")
                    "Роль ${req.username}: $role"
                }
                call.respond(OkBody(message = msg))
            }

            get("/admins") {
                call.requireOwner()
                val list = dbQuery {
                    Users.selectAll().where { Users.role eq "ADMIN" }
                        .orderBy(Users.id, SortOrder.DESC).limit(200)
                        .map { u ->
                            val perms = AdminPermissions.selectAll()
                                .where { AdminPermissions.userId eq u[Users.id] }.singleOrNull()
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
                }
                call.respond(list)
            }

            post("/admins/permissions") {
                val owner = call.requireOwner()
                val req = call.receive<AdminPermissionsRequest>()
                val msg = dbQuery {
                    val target = findUserByName(req.username)
                    if (target[Users.role] != "ADMIN") badRequest("Пользователь не ADMIN")
                    val tid = target[Users.id]
                    val exists = AdminPermissions.selectAll()
                        .where { AdminPermissions.userId eq tid }.any()
                    if (exists) {
                        AdminPermissions.update({ AdminPermissions.userId eq tid }) {
                            it[AdminPermissions.canBan] = req.canBan
                            it[AdminPermissions.canUnban] = req.canUnban
                            it[AdminPermissions.canGrantStars] = req.canGrantStars
                            it[AdminPermissions.canGrantGift] = req.canGrantGift
                            it[AdminPermissions.updatedBy] = owner
                            it[AdminPermissions.updatedAt] = Instant.now()
                        }
                    } else {
                        AdminPermissions.insert {
                            it[AdminPermissions.userId] = tid
                            it[AdminPermissions.canBan] = req.canBan
                            it[AdminPermissions.canUnban] = req.canUnban
                            it[AdminPermissions.canGrantStars] = req.canGrantStars
                            it[AdminPermissions.canGrantGift] = req.canGrantGift
                            it[AdminPermissions.updatedBy] = owner
                        }
                    }
                    audit(owner, "admin_permissions", "to=${req.username} ban=${req.canBan} unban=${req.canUnban} stars=${req.canGrantStars} gift=${req.canGrantGift}")
                    "Права ADMIN обновлены: ${req.username}"
                }
                call.respond(OkBody(message = msg))
            }

            post("/catalog/seed") {
                val owner = call.requireOwner()
                val count = CatalogSeeder.seed(storage)
                dbQuery { audit(owner, "catalog_seed", "models=$count") }
                call.respond(OkBody(message = if (count > 0) "Импортировано моделей подарков: $count" else "Каталог уже заполнен или исходники не найдены"))
            }

            get("/settings") {
                call.requireOwner()
                val dto = dbQuery {
                    PlatformSettingsDto(
                        welcomeBonusStars = getSettingLong("welcome_bonus_stars", 1000L),
                        premiumPriceStars = getSettingLong("premium_price_stars", 300L),
                        premiumDurationDays = getSettingLong("premium_duration_days", 30L).toInt(),
                        marketFeePercent = getSettingLong("market_fee_percent", 5L),
                    )
                }
                call.respond(dto)
            }

            post("/settings") {
                val owner = call.requireOwner()
                val req = call.receive<UpdateSettingsRequest>()
                req.welcomeBonusStars?.let { if (it !in 0..100_000L) badRequest("welcomeBonusStars: 0..100000") }
                req.premiumPriceStars?.let { if (it !in 1..1_000_000L) badRequest("premiumPriceStars: 1..1000000") }
                req.premiumDurationDays?.let { if (it !in 1..3650) badRequest("premiumDurationDays: 1..3650") }
                req.marketFeePercent?.let { if (it !in 0..50L) badRequest("marketFeePercent: 0..50") }
                val dto = dbQuery {
                    req.welcomeBonusStars?.let { setSetting("welcome_bonus_stars", it.toString()) }
                    req.premiumPriceStars?.let { setSetting("premium_price_stars", it.toString()) }
                    req.premiumDurationDays?.let { setSetting("premium_duration_days", it.toString()) }
                    req.marketFeePercent?.let { setSetting("market_fee_percent", it.toString()) }
                    audit(owner, "settings_update", "bonus=${req.welcomeBonusStars} premPrice=${req.premiumPriceStars} premDays=${req.premiumDurationDays} fee=${req.marketFeePercent}")
                    PlatformSettingsDto(
                        welcomeBonusStars = getSettingLong("welcome_bonus_stars", 1000L),
                        premiumPriceStars = getSettingLong("premium_price_stars", 300L),
                        premiumDurationDays = getSettingLong("premium_duration_days", 30L).toInt(),
                        marketFeePercent = getSettingLong("market_fee_percent", 5L),
                    )
                }
                call.respond(dto)
            }

            post("/files") {
                val owner = call.requireOwner()
                val (name, type, size) = call.receiveUpload(storage)
                dbQuery {
                    StoredFiles.insert {
                        it[StoredFiles.name] = name
                        it[StoredFiles.contentType] = type.mime
                        it[StoredFiles.sizeBytes] = size
                        it[StoredFiles.uploadedBy] = owner
                    }
                    audit(owner, "file_upload", "name=$name type=${type.mime} size=$size")
                }
                call.respond(HttpStatusCode.Created, FileUploadResponse(name, urls.file(name)!!, type.mime, size))
            }

            post("/collections") {
                val owner = call.requireOwner()
                val req = call.receive<CreateCollectionRequest>()
                val slug = req.slug.trim().lowercase()
                if (!Regex("^[a-z0-9-]{2,64}$").matches(slug)) badRequest("slug: 2–64 символа, a-z, 0-9 и -")
                if (req.title.isBlank() || req.title.length > 128) badRequest("Название: 1–128 символов")
                val dto = dbQuery {
                    req.coverFile?.let { requireFile(it) }
                    if (Collections.selectAll().where { Collections.slug eq slug }.any()) conflict("slug уже занят")
                    val id = Collections.insert {
                        it[Collections.slug] = slug
                        it[Collections.title] = req.title.trim()
                        it[Collections.description] = req.description.trim().take(500)
                        it[Collections.coverFile] = req.coverFile
                    }[Collections.id]
                    audit(owner, "collection_create", "id=$id slug=$slug")
                    CollectionDto(id, slug, req.title.trim(), req.description.trim().take(500), urls.file(req.coverFile), true, 0)
                }
                call.respond(HttpStatusCode.Created, dto)
            }

            post("/gift-models") {
                val owner = call.requireOwner()
                val req = call.receive<CreateGiftModelRequest>()
                val rarity = req.rarity.uppercase()
                val category = req.category.uppercase()
                if (rarity !in Validation.RARITIES) badRequest("rarity: ${Validation.RARITIES.joinToString()}")
                if (category !in Validation.GIFT_CATEGORIES) badRequest("category: ${Validation.GIFT_CATEGORIES.joinToString()}")
                if (req.name.isBlank() || req.name.length > 128) badRequest("Название: 1–128 символов")
                if (req.supplyLimit != null && req.supplyLimit <= 0) badRequest("Тираж должен быть > 0")
                if (req.priceStars != null && req.priceStars <= 0) badRequest("Цена должна быть > 0")
                val dto = dbQuery {
                    if (Collections.selectAll().where { Collections.id eq req.collectionId }.empty()) notFound("Коллекция не найдена")
                    requireFile(req.imageFile)
                    req.animationFile?.let { requireFile(it) }
                    val id = GiftModels.insert {
                        it[GiftModels.collectionId] = req.collectionId
                        it[GiftModels.name] = req.name.trim()
                        it[GiftModels.description] = req.description.trim().take(500)
                        it[GiftModels.category] = category
                        it[GiftModels.rarity] = rarity
                        it[GiftModels.imageFile] = req.imageFile
                        it[GiftModels.animationFile] = req.animationFile
                        it[GiftModels.supplyLimit] = req.supplyLimit
                        it[GiftModels.priceStars] = req.priceStars
                    }[GiftModels.id]
                    audit(owner, "gift_model_create", "id=$id name=${req.name}")
                    modelDto(GiftModels.selectAll().where { GiftModels.id eq id }.single(), urls)
                }
                call.respond(HttpStatusCode.Created, dto)
            }

            get("/gift-assets") {
                call.requireOwner()
                val json = Json { ignoreUnknownKeys = true }
                val catalogFile = File("catalog/gifts.json")
                val out = mutableListOf<GiftAssetDto>()
                val seen = mutableSetOf<String>()
                if (catalogFile.isFile) {
                    runCatching {
                        val root = json.parseToJsonElement(catalogFile.readText()).jsonObject
                        val arr = root["gifts"]?.jsonArray.orEmpty()
                        for (el in arr) {
                            val o = el.jsonObject
                            val fileName = o["image"]?.jsonPrimitive?.content?.substringAfterLast('/').orEmpty()
                            if (fileName.isBlank() || !File("assets/gifts", fileName).isFile) continue
                            seen += fileName
                            out += GiftAssetDto(
                                id = o["id"]?.jsonPrimitive?.content ?: fileName.substringBeforeLast('.'),
                                name = o["name"]?.jsonPrimitive?.content ?: fileName.substringBeforeLast('.'),
                                fileName = fileName,
                                previewUrl = "/assets/gifts/$fileName",
                                rarity = o["rarity"]?.jsonPrimitive?.content?.uppercase()?.takeIf { it in Validation.RARITIES } ?: "COMMON",
                                defaultStars = o["internalStars"]?.jsonPrimitive?.longOrNull ?: 100L,
                            )
                        }
                    }
                }
                File("assets/gifts").listFiles()?.sortedBy { it.name }?.forEach { f ->
                    if (f.isFile && f.name !in seen && f.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")) {
                        val title = f.nameWithoutExtension.replaceFirstChar { it.uppercase() }
                        out += GiftAssetDto(
                            id = f.nameWithoutExtension,
                            name = title,
                            fileName = f.name,
                            previewUrl = "/assets/gifts/${f.name}",
                            rarity = "RARE",
                            defaultStars = 250L,
                        )
                    }
                }
                call.respond(out)
            }

            post("/gift-models/from-asset") {
                val owner = call.requireOwner()
                val req = call.receive<ReleaseAssetGiftRequest>()
                val safeFile = File(req.assetFileName).name
                val asset = File("assets/gifts", safeFile)
                if (!asset.isFile) notFound("Файл подарка не найден: $safeFile")
                val rarity = req.rarity.uppercase().takeIf { it in Validation.RARITIES } ?: "LEGENDARY"
                if (req.name.isBlank() || req.name.length > 128) badRequest("Название: 1–128 символов")
                if (req.priceStars <= 0) badRequest("Цена должна быть > 0")
                val limit = req.supplyLimit?.takeIf { it > 0 }
                val (storedName, type, size) = asset.inputStream().use { storage.save(it) }
                val dto = dbQuery {
                    StoredFiles.insert {
                        it[StoredFiles.name] = storedName
                        it[StoredFiles.contentType] = type.mime
                        it[StoredFiles.sizeBytes] = size
                        it[StoredFiles.uploadedBy] = owner
                    }
                    var colId = Collections.selectAll().where { Collections.slug eq "oprygram-gifts" }.singleOrNull()?.get(Collections.id)
                    if (colId == null) {
                        colId = Collections.insert {
                            it[Collections.slug] = "oprygram-gifts"
                            it[Collections.title] = "DamonGram Gifts"
                            it[Collections.description] = "Каталог подарков DamonGram."
                            it[Collections.coverFile] = storedName
                            it[Collections.isActive] = true
                        }[Collections.id]
                    }
                    val id = GiftModels.insert {
                        it[GiftModels.collectionId] = colId
                        it[GiftModels.name] = req.name.trim()
                        it[GiftModels.description] = "Эксклюзивный выпуск DamonGram"
                        it[GiftModels.category] = "COLLECTIBLE"
                        it[GiftModels.rarity] = rarity
                        it[GiftModels.imageFile] = storedName
                        it[GiftModels.supplyLimit] = limit
                        it[GiftModels.priceStars] = req.priceStars
                        it[GiftModels.isActive] = req.isActive
                    }[GiftModels.id]
                    audit(owner, "gift_release", "id=$id name=${req.name} price=${req.priceStars} supply=${limit ?: "unlimited"}")
                    modelDto(GiftModels.selectAll().where { GiftModels.id eq id }.single(), urls)
                }
                call.respond(HttpStatusCode.Created, dto)
            }

            patch("/gift-models/{id}") {
                val owner = call.requireOwner()
                val id = call.parameters["id"]?.toLongOrNull() ?: badRequest("Некорректный id")
                val req = call.receive<UpdateGiftModelRequest>()
                req.rarity?.let { if (it.uppercase() !in Validation.RARITIES) badRequest("Некорректная редкость") }
                req.priceStars?.let { if (it <= 0) badRequest("Цена должна быть > 0") }
                if (req.supplyLimit != null && req.supplyLimit < 0) badRequest("Количество должно быть >= 0")
                val dto = dbQuery {
                    val row = GiftModels.selectAll().where { GiftModels.id eq id }.singleOrNull() ?: notFound("Модель не найдена")
                    val minted = row[GiftModels.minted]
                    if (req.supplyLimit != null && req.supplyLimit > 0 && req.supplyLimit < minted) {
                        badRequest("Тираж не может быть меньше уже выпущенных ($minted)")
                    }
                    GiftModels.update({ GiftModels.id eq id }) {
                        req.rarity?.let { r -> it[GiftModels.rarity] = r.uppercase() }
                        req.priceStars?.let { p -> it[GiftModels.priceStars] = p }
                        if (req.unlimitedSupply == true || req.supplyLimit == 0) {
                            it[GiftModels.supplyLimit] = null
                        } else if (req.supplyLimit != null && req.supplyLimit > 0) {
                            it[GiftModels.supplyLimit] = req.supplyLimit
                        }
                        req.isActive?.let { a -> it[GiftModels.isActive] = a }
                    }
                    audit(owner, "gift_model_update", "id=$id rarity=${req.rarity} price=${req.priceStars} supply=${req.supplyLimit} active=${req.isActive}")
                    modelDto(GiftModels.selectAll().where { GiftModels.id eq id }.single(), urls)
                }
                call.respond(dto)
            }

            route("/grant") {
                post("/stars") {
                    val owner = call.requireOwner()
                    val req = call.receive<GrantStarsRequest>()
                    if (req.amount == 0L || req.amount !in -MAX_GRANT_STARS..MAX_GRANT_STARS) {
                        badRequest("Количество: от -$MAX_GRANT_STARS до $MAX_GRANT_STARS (не 0)")
                    }
                    dbQuery {
                        val target = findUserByName(req.username)[Users.id]
                        val reason = if (req.amount > 0) "owner_grant" else "owner_deduct"
                        changeStars(target, req.amount, reason)
                        createNotification(
                            userId = target,
                            type = "STARS_OWNER",
                            title = if (req.amount > 0) "Начислено ${req.amount} STARS" else "Списано ${-req.amount} STARS",
                            body = "Операция выполнена администратором DamonGram",
                        )
                        audit(owner, reason, "to=${req.username} amount=${req.amount}")
                    }
                    val verb = if (req.amount > 0) "Выдано" else "Списано"
                    call.respond(OkBody(message = "$verb ${kotlin.math.abs(req.amount)} внутренних звёзд"))
                }

                post("/gift") {
                    val owner = call.requireOwner()
                    val req = call.receive<GrantGiftRequest>()
                    val itemId = dbQuery {
                        val target = findUserByName(req.username)[Users.id]
                        val id = mintItem(req.modelId, target, transferType = "OWNER_GRANT")
                        createNotification(
                            userId = target,
                            type = "GIFT_RECEIVED",
                            title = "Выдан коллекционный подарок",
                            body = "Администратор выдал вам подарок (предмет #$id)",
                        )
                        audit(owner, "grant_gift", "to=${req.username} model=${req.modelId} item=$id")
                        id
                    }
                    call.respond(OkBody(message = "Подарок выдан (предмет #$itemId)"))
                }

                post("/premium") {
                    val owner = call.requireOwner()
                    val req = call.receive<GrantPremiumRequest>()
                    if (req.days !in 1..3650) badRequest("Дней: от 1 до 3650")
                    val until = dbQuery {
                        val u = findUserByName(req.username)
                        val now = Instant.now()
                        val base = u[Users.premiumUntil]?.takeIf { it.isAfter(now) } ?: now
                        val next = base.plus(req.days.toLong(), ChronoUnit.DAYS)
                        Users.update({ Users.id eq u[Users.id] }) {
                            it[Users.premiumUntil] = next
                            it[Users.updatedAt] = now
                        }
                        PremiumSubscriptions.insert {
                            it[PremiumSubscriptions.userId] = u[Users.id]
                            it[PremiumSubscriptions.days] = req.days
                            it[PremiumSubscriptions.priceStars] = 0
                            it[PremiumSubscriptions.grantedBy] = owner
                            it[PremiumSubscriptions.subSource] = "OWNER"
                            it[PremiumSubscriptions.startsAt] = base
                            it[PremiumSubscriptions.expiresAt] = next
                        }
                        createNotification(
                            userId = u[Users.id],
                            type = "PREMIUM",
                            title = "Выдан DamonGram Premium",
                            body = "Срок действия: ${req.days} дн. (до ${next.toString().take(10)})",
                        )
                        audit(owner, "grant_premium", "to=${req.username} days=${req.days}")
                        next
                    }
                    call.respond(OkBody(message = "Внутренний премиум действует до $until"))
                }
            }

            route("/grant-all") {
                post("/stars") {
                    val owner = call.requireOwner()
                    val req = call.receive<GrantAllStarsRequest>()
                    if (req.amount <= 0L || req.amount > MAX_GRANT_STARS) {
                        badRequest("Количество: от 1 до $MAX_GRANT_STARS")
                    }
                    val count = dbQuery {
                        val targetIds = (if (req.includeBanned) Users.selectAll() else Users.selectAll().where { Users.isBanned eq false })
                            .map { it[Users.id] }
                        val noteText = req.reason?.trim()?.takeIf { it.isNotBlank() }
                            ?: "Массовое начисление от владельца DamonGram"
                        targetIds.forEach { uid ->
                            changeStars(uid, req.amount, "owner_grant_all")
                            createNotification(
                                userId = uid,
                                type = "STARS_OWNER",
                                title = "Начислено ${req.amount} STARS",
                                body = noteText,
                            )
                        }
                        audit(owner, "owner_grant_all_stars", "count=${targetIds.size} amount=${req.amount} includeBanned=${req.includeBanned}")
                        targetIds.size
                    }
                    call.respond(OkBody(message = "Начислено ${req.amount} STARS пользователям: $count"))
                }

                post("/gift") {
                    val owner = call.requireOwner()
                    val req = call.receive<GrantAllGiftRequest>()
                    val count = dbQuery {
                        val model = GiftModels.selectAll().where { GiftModels.id eq req.modelId }.forUpdate().singleOrNull()
                            ?: notFound("Модель подарка не найдена")
                        val targetIds = (if (req.includeBanned) Users.selectAll() else Users.selectAll().where { Users.isBanned eq false })
                            .map { it[Users.id] }
                        if (targetIds.isEmpty()) return@dbQuery 0
                        val limit = model[GiftModels.supplyLimit]
                        if (limit != null && model[GiftModels.minted] + targetIds.size > limit) {
                            conflict("Недостаточно тиража: нужно ${targetIds.size}, доступно ${limit - model[GiftModels.minted]}")
                        }
                        val giftMsg = req.message?.trim()?.take(256)
                        targetIds.forEach { uid ->
                            val itemId = mintItem(req.modelId, uid, transferType = "OWNER_GRANT", message = giftMsg)
                            createNotification(
                                userId = uid,
                                type = "GIFT_RECEIVED",
                                title = "Подарок от владельца DamonGram",
                                body = "Вы получили ${model[GiftModels.name]} (#$itemId)",
                            )
                        }
                        audit(owner, "owner_grant_all_gift", "count=${targetIds.size} model=${req.modelId} includeBanned=${req.includeBanned}")
                        targetIds.size
                    }
                    call.respond(OkBody(message = "Подарок выдан всем пользователям: $count"))
                }
            }

            // Модерация маркетплейса
            get("/market/reports") {
                call.requireOwner()
                val list = dbQuery {
                    val rows = MarketReports.selectAll().orderBy(MarketReports.id, SortOrder.DESC).limit(100).toList()
                    val userIds = rows.map { it[MarketReports.reporterId] }.toSet()
                    val names = if (userIds.isEmpty()) emptyMap() else {
                        Users.selectAll().where { Users.id inList userIds }.associate { it[Users.id] to it[Users.username] }
                    }
                    rows.map {
                        MarketReportDto(
                            id = it[MarketReports.id],
                            listingId = it[MarketReports.listingId],
                            reporterName = names[it[MarketReports.reporterId]] ?: "user",
                            reason = it[MarketReports.reason],
                            status = it[MarketReports.status],
                            resolutionNote = it[MarketReports.resolutionNote],
                            createdAt = it[MarketReports.createdAt].toString(),
                        )
                    }
                }
                call.respond(list)
            }

            post("/market/reports/{id}/resolve") {
                val owner = call.requireOwner()
                val id = call.parameters["id"]?.toLongOrNull() ?: badRequest("Некорректный id")
                val req = call.receive<ResolveReportRequest>()
                val status = req.status.uppercase()
                if (status !in setOf("RESOLVED", "DISMISSED")) badRequest("status: RESOLVED или DISMISSED")
                dbQuery {
                    val rep = MarketReports.selectAll().where { MarketReports.id eq id }.singleOrNull()
                        ?: notFound("Жалоба не найдена")
                    val now = Instant.now()
                    MarketReports.update({ MarketReports.id eq id }) {
                        it[MarketReports.status] = status
                        it[MarketReports.reviewedBy] = owner
                        it[MarketReports.resolutionNote] = req.note?.trim()?.take(300)
                        it[MarketReports.resolvedAt] = now
                    }
                    if (req.removeListing) {
                        Listings.update({ (Listings.id eq rep[MarketReports.listingId]) and (Listings.status eq "ACTIVE") }) {
                            it[Listings.status] = "CANCELLED"
                            it[Listings.closedAt] = now
                        }
                    }
                    audit(owner, "market_report_resolve", "report=$id status=$status removed=${req.removeListing}")
                }
                call.respond(OkBody(message = "Жалоба обработана"))
            }

            post("/market/listings/{id}/remove") {
                val owner = call.requireOwner()
                val id = call.parameters["id"]?.toLongOrNull() ?: badRequest("Некорректный id")
                dbQuery {
                    val l = Listings.selectAll().where { Listings.id eq id }.forUpdate().singleOrNull()
                        ?: notFound("Лот не найден")
                    if (l[Listings.status] != "ACTIVE") conflict("Лот уже закрыт")
                    Listings.update({ Listings.id eq id }) {
                        it[Listings.status] = "CANCELLED"
                        it[Listings.closedAt] = Instant.now()
                    }
                    audit(owner, "market_listing_remove", "listing=$id")
                }
                call.respond(OkBody(message = "Лот снят модератором"))
            }

            // Управление ботами
            get("/bots") {
                call.requireOwner()
                val list = dbQuery {
                    Bots.selectAll().orderBy(Bots.id, SortOrder.ASC).map {
                        botDto(it, urls, emptySet(), emptyMap())
                    }
                }
                call.respond(list)
            }

            post("/bots") {
                val owner = call.requireOwner()
                val req = call.receive<CreateBotRequest>()
                val slug = req.slug.trim().lowercase()
                val cat = req.category.trim().uppercase()
                if (!Regex("^[a-z0-9-]{2,64}$").matches(slug)) badRequest("slug: 2–64 символа a-z, 0-9, -")
                if (cat !in Validation.BOT_CATEGORIES) badRequest("Некорректная категория бота")
                if (req.name.isBlank() || req.username.isBlank()) badRequest("Укажите имя и username бота")
                val dto = dbQuery {
                    if (Bots.selectAll().where { Bots.slug eq slug }.any()) conflict("slug уже занят")
                    val id = Bots.insert {
                        it[Bots.slug] = slug
                        it[Bots.name] = req.name.trim().take(64)
                        it[Bots.username] = req.username.trim().take(64)
                        it[Bots.description] = req.description.trim()
                        it[Bots.category] = cat
                        it[Bots.permissionsJson] = Json.encodeToString(req.permissions)
                        it[Bots.ageRestricted] = req.ageRestricted
                        it[Bots.isApproved] = true
                        it[Bots.isActive] = true
                        it[Bots.createdBy] = owner
                    }[Bots.id]
                    audit(owner, "bot_create", "id=$id slug=$slug category=$cat")
                    botDto(Bots.selectAll().where { Bots.id eq id }.single(), urls, emptySet(), emptyMap())
                }
                call.respond(HttpStatusCode.Created, dto)
            }

            patch("/bots/{id}") {
                val owner = call.requireOwner()
                val id = call.parameters["id"]?.toLongOrNull() ?: badRequest("Некорректный id")
                val req = call.receive<UpdateBotRequest>()
                req.category?.let { if (it.uppercase() !in Validation.BOT_CATEGORIES) badRequest("Некорректная категория") }
                val dto = dbQuery {
                    if (Bots.selectAll().where { Bots.id eq id }.empty()) notFound("Бот не найден")
                    Bots.update({ Bots.id eq id }) {
                        req.category?.let { c -> it[Bots.category] = c.uppercase() }
                        req.isApproved?.let { a -> it[Bots.isApproved] = a }
                        req.isActive?.let { a -> it[Bots.isActive] = a }
                    }
                    audit(owner, "bot_update", "id=$id approved=${req.isApproved} active=${req.isActive}")
                    botDto(Bots.selectAll().where { Bots.id eq id }.single(), urls, emptySet(), emptyMap())
                }
                call.respond(dto)
            }
        }
    }
}

private fun org.jetbrains.exposed.sql.Transaction.requireFile(name: String) {
    if (!Validation.fileName(name) || StoredFiles.selectAll().where { StoredFiles.name eq name }.empty()) {
        badRequest("Файл «$name» не загружен на сервер")
    }
}
