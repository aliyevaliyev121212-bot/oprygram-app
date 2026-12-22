package app.oprygram.server

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import java.io.File
import java.time.Instant

@Serializable
private data class SeedGift(
    val id: String = "",
    val name: String = "",
    val image: String = "",
    val rarity: String = "common",
    val internalStars: Long = 0,
    val source: String = "",
)

@Serializable
private data class SeedCatalog(val gifts: List<SeedGift> = emptyList())

/**
 * Импорт локального каталога подарков в БД при первом запуске.
 * Цены internalStars — внутренняя оценка FocusGram, а не официальные цены Telegram.
 * Изображения копируются в FileStorage и раздаются через /files/{name}.
 */
object CatalogSeeder {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

    suspend fun seed(storage: FileStorage): Int = mutex.withLock {
        var collectionId = dbQuery {
            val existing = Collections.selectAll().where { Collections.slug eq "oprygram-gifts" }.singleOrNull()
            if (existing != null) {
                val cid = existing[Collections.id]
                if (GiftModels.selectAll().where { GiftModels.collectionId eq cid }.any()) return@dbQuery -1L
                cid
            } else {
                0L
            }
        }
        if (collectionId < 0L) return@withLock 0

        val source = File("catalog/gifts.json")
        if (!source.isFile) return@withLock 0
        val catalog = runCatching { json.decodeFromString<SeedCatalog>(source.readText()) }.getOrNull() ?: return@withLock 0
        if (catalog.gifts.isEmpty()) return@withLock 0

        var created = 0
        for (gift in catalog.gifts) {
            val imageName = gift.image.substringAfterLast('/')
            val image = File("assets/gifts", imageName)
            if (!image.isFile || gift.name.isBlank()) continue

            val rarity = gift.rarity.uppercase().takeIf { it in Validation.RARITIES } ?: "COMMON"
            val price = gift.internalStars.takeIf { it > 0 }
            val (storedName, type, size) = image.inputStream().use { storage.save(it) }

            dbQuery {
                StoredFiles.insert {
                    it[StoredFiles.name] = storedName
                    it[StoredFiles.contentType] = type.mime
                    it[StoredFiles.sizeBytes] = size
                    it[StoredFiles.uploadedBy] = null
                }
                if (collectionId == 0L) {
                    collectionId = Collections.insert {
                        it[Collections.slug] = "oprygram-gifts"
                        it[Collections.title] = "FocusGram Gifts"
                        it[Collections.description] = "Каталог подарков FocusGram. Цены внутренние, не являются официальными ценами Telegram."
                        it[Collections.coverFile] = storedName
                        it[Collections.isActive] = true
                        it[Collections.createdAt] = Instant.now()
                    }[Collections.id]
                }
                GiftModels.insert {
                    it[GiftModels.collectionId] = collectionId
                    it[GiftModels.name] = gift.name.trim().take(128)
                    it[GiftModels.description] = "Источник изображения: ${gift.source.take(200)}. Внутренняя оценка FocusGram."
                    it[GiftModels.category] = "COLLECTIBLE"
                    it[GiftModels.rarity] = rarity
                    it[GiftModels.imageFile] = storedName
                    it[GiftModels.priceStars] = price
                    it[GiftModels.isActive] = true
                    it[GiftModels.createdAt] = Instant.now()
                }
            }
            created++
        }
        return created
    }
}
