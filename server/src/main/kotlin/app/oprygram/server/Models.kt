package app.oprygram.server

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable

class ApiException(val status: HttpStatusCode, override val message: String) : RuntimeException(message)

fun badRequest(msg: String): Nothing = throw ApiException(HttpStatusCode.BadRequest, msg)
fun notFound(msg: String): Nothing = throw ApiException(HttpStatusCode.NotFound, msg)
fun conflict(msg: String): Nothing = throw ApiException(HttpStatusCode.Conflict, msg)
fun forbidden(msg: String): Nothing = throw ApiException(HttpStatusCode.Forbidden, msg)

object Validation {
    private val USERNAME = Regex("^[a-zA-Z0-9_]{3,32}$")
    private val FILE_NAME = Regex("^[0-9a-f]{32}\\.[a-z0-9]{2,5}$")
    val RARITIES = setOf("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY")
    val BOT_CATEGORIES = setOf("GAMES", "ENTERTAINMENT", "SHOPPING", "TOOLS", "FINANCE", "MARKETPLACES", "OTHER")
    val GIFT_CATEGORIES = setOf("COLLECTIBLE", "BADGE", "CELEBRATION", "ART", "VIP", "OTHER")

    fun username(v: String): String? =
        if (USERNAME.matches(v)) null else "Логин: 3–32 символа, только латиница, цифры и _"

    fun password(v: String): String? =
        if (v.length in 8..72) null else "Пароль: от 8 до 72 символов"

    fun displayName(v: String): String? =
        if (v.length <= 64) null else "Имя: максимум 64 символа"

    fun bio(v: String): String? =
        if (v.length <= 300) null else "Описание: максимум 300 символов"

    fun fileName(v: String): Boolean = FILE_NAME.matches(v)
}

class Urls(private val base: String) {
    private fun path(path: String): String = if (base.isBlank()) path else "$base$path"
    fun file(name: String?): String? = name?.let { path("/files/$it") }
    fun media(name: String?): String? = name?.let { path("/api/media/$it") }
}

@Serializable data class ErrorBody(val error: String)
@Serializable data class HealthDto(val status: String, val version: String, val time: String)
@Serializable data class OkBody(val ok: Boolean = true, val message: String? = null)

// ---------- Auth & Sessions ----------
@Serializable data class CredentialsRequest(val username: String, val password: String, val deviceInfo: String? = null)
@Serializable data class RegisterRequest(val username: String, val password: String, val region: String? = null, val deviceInfo: String? = null)
@Serializable data class RequestCodeRequest(val virtualNumber: String, val purpose: String = "REGISTER")
@Serializable data class VerifyCodeRequest(
    val virtualNumber: String, val code: String, val username: String? = null,
    val password: String? = null, val displayName: String? = null, val deviceInfo: String? = null,
)
@Serializable data class UserDto(
    val id: Long,
    val username: String,
    val displayName: String = "",
    val bio: String = "",
    val avatarUrl: String? = null,
    val role: String,
    val stars: Long,
    val premiumUntil: String? = null,
    val isBanned: Boolean = false,
    val banReason: String? = null,
    val telegramLinked: Boolean = false,
    val welcomeBonusClaimed: Boolean = false,
    val hasRecoveryKey: Boolean = false,
    val createdAt: String = "",
    val numbers: List<String> = emptyList(),
)
@Serializable data class PublicUserDto(
    val id: Long,
    val username: String,
    val displayName: String = "",
    val bio: String = "",
    val avatarUrl: String? = null,
    val premiumUntil: String? = null,
    val createdAt: String = "",
    val numbers: List<String> = emptyList(),
    val giftsCount: Int = 0,
    val collectionsCount: Int = 0,
)
@Serializable data class AuthResponse(
    val token: String,
    val user: UserDto,
    val welcomeBonusAwarded: Boolean = false,
    val welcomeMessage: String? = null,
    val recoveryKey: String? = null,
)
@Serializable data class RecoverByKeyRequest(
    val login: String,
    val recoveryKey: String,
    val newPassword: String,
    val deviceInfo: String? = null,
)
@Serializable data class RecoverTelegramRequest(val login: String)
@Serializable data class RecoverTelegramConfirmRequest(
    val login: String,
    val code: String,
    val newPassword: String,
    val deviceInfo: String? = null,
)
@Serializable data class RecoveryKeyResponse(val recoveryKey: String)
@Serializable data class UpdateProfileRequest(val displayName: String? = null, val bio: String? = null, val username: String? = null)
@Serializable data class SessionDto(val jti: String, val deviceInfo: String, val createdAt: String, val expiresAt: String, val current: Boolean)

// ---------- Numbers & Regions ----------
@Serializable data class RegionDto(
    val code: String, val title: String, val priceStars: Long, val enabled: Boolean,
    val minDigits: Int = 8, val maxDigits: Int = 10, val allowCustom: Boolean = false,
)
@Serializable data class ClaimNumberRequest(val region: String, val customNumber: String? = null)
@Serializable data class CheckNumberResponse(val number: String, val available: Boolean, val priceStars: Long, val reason: String? = null)
@Serializable data class UpdateRegionRequest(
    val code: String, val priceStars: Long? = null, val enabled: Boolean? = null,
    val minDigits: Int? = null, val maxDigits: Int? = null, val allowCustom: Boolean? = null,
)

// ---------- Economy & Premium ----------
@Serializable data class StarLedgerDto(val id: Long, val delta: Long, val reason: String, val createdAt: String)
@Serializable data class TransferStarsRequest(val to: String, val amount: Long, val note: String? = null, val idempotencyKey: String? = null)
@Serializable data class PremiumPlanDto(val priceStars: Long, val durationDays: Int, val benefits: List<String>)
@Serializable data class PremiumHistoryDto(
    val id: Long, val days: Int, val priceStars: Long, val source: String,
    val startsAt: String, val expiresAt: String, val createdAt: String,
)
@Serializable data class PlatformSettingsDto(
    val welcomeBonusStars: Long, val premiumPriceStars: Long, val premiumDurationDays: Int, val marketFeePercent: Long,
)
@Serializable data class UpdateSettingsRequest(
    val welcomeBonusStars: Long? = null, val premiumPriceStars: Long? = null,
    val premiumDurationDays: Int? = null, val marketFeePercent: Long? = null,
)

// ---------- Collections, Gifts, Inventory ----------
@Serializable data class CollectionDto(
    val id: Long, val slug: String, val title: String, val description: String = "",
    val coverUrl: String? = null, val isActive: Boolean = true, val itemsCount: Int = 0,
)
@Serializable data class GiftModelDto(
    val id: Long, val collectionId: Long, val name: String, val description: String = "",
    val category: String = "COLLECTIBLE", val rarity: String,
    val imageUrl: String, val animationUrl: String? = null,
    val supplyLimit: Int? = null, val minted: Int = 0, val priceStars: Long? = null,
)
@Serializable data class GiftItemDto(val id: Long, val serial: Int, val model: GiftModelDto)
@Serializable data class GiftTransferDto(
    val id: Long, val itemId: Long, val fromUsername: String?, val toUsername: String,
    val transferType: String, val priceStars: Long?, val message: String?, val createdAt: String,
)
@Serializable data class BuyGiftRequest(val modelId: Long, val recipient: String? = null, val message: String? = null, val idempotencyKey: String? = null)
@Serializable data class TransferGiftRequest(val recipient: String, val message: String? = null)
@Serializable data class CreateCollectionRequest(val slug: String, val title: String, val description: String = "", val coverFile: String? = null)
@Serializable data class CreateGiftModelRequest(
    val collectionId: Long, val name: String, val description: String = "", val category: String = "COLLECTIBLE",
    val rarity: String = "COMMON", val imageFile: String, val animationFile: String? = null,
    val supplyLimit: Int? = null, val priceStars: Long? = null,
)
@Serializable data class UpdateGiftModelRequest(
    val rarity: String? = null,
    val priceStars: Long? = null,
    val supplyLimit: Int? = null,
    val unlimitedSupply: Boolean? = null,
    val isActive: Boolean? = null,
)
@Serializable data class GiftAssetDto(
    val id: String,
    val name: String,
    val fileName: String,
    val previewUrl: String,
    val rarity: String,
    val defaultStars: Long,
)
@Serializable data class ReleaseAssetGiftRequest(
    val name: String,
    val assetFileName: String,
    val rarity: String = "LEGENDARY",
    val priceStars: Long,
    val supplyLimit: Int? = null,
    val isActive: Boolean = true,
)

// ---------- Marketplace ----------
@Serializable data class ListingDto(
    val id: Long, val price: Long, val sellerName: String, val sellerId: Long = 0,
    val status: String = "ACTIVE", val createdAt: String, val item: GiftItemDto,
)
@Serializable data class MarketDealDto(
    val listingId: Long, val itemName: String, val serial: Int, val price: Long,
    val fee: Long, val role: String, val counterparty: String, val closedAt: String,
)
@Serializable data class CreateListingRequest(val itemId: Long, val price: Long)
@Serializable data class ReportListingRequest(val reason: String)
@Serializable data class MarketReportDto(
    val id: Long, val listingId: Long, val reporterName: String, val reason: String,
    val status: String, val resolutionNote: String?, val createdAt: String,
)
@Serializable data class ResolveReportRequest(val status: String, val removeListing: Boolean = false, val note: String? = null)

// ---------- Chats & Media & Notifications ----------
@Serializable data class ChatPartnerDto(
    val id: Long, val username: String, val displayName: String, val avatarUrl: String?,
    val premiumUntil: String?, val numbers: List<String>,
)
@Serializable data class MessageDto(
    val id: Long, val chatId: Long, val senderId: Long, val senderUsername: String,
    val clientMsgId: String? = null, val body: String,
    val attachmentUrl: String? = null, val attachmentType: String = "NONE",
    val attachmentName: String? = null, val attachmentSize: Long? = null,
    val giftItemId: Long? = null, val status: String = "SENT",
    val deliveredAt: String? = null, val readAt: String? = null, val createdAt: String,
)
@Serializable data class ChatDto(
    val id: Long, val partner: ChatPartnerDto, val lastMessage: MessageDto?, val unreadCount: Int, val lastMessageAt: String,
)
@Serializable data class CreateChatRequest(val target: String)
@Serializable data class SendMessageRequest(
    val body: String = "", val clientMsgId: String? = null, val attachmentFile: String? = null,
    val attachmentType: String = "NONE", val attachmentName: String? = null,
    val attachmentSize: Long? = null, val giftItemId: Long? = null,
)
@Serializable data class MediaUploadResponse(val name: String, val url: String, val contentType: String, val size: Long, val attachmentType: String)
@Serializable data class NotificationDto(val id: Long, val type: String, val title: String, val body: String, val isRead: Boolean, val createdAt: String)

// ---------- Bot Catalog ----------
@Serializable data class BotDto(
    val id: Long, val slug: String, val name: String, val username: String, val description: String,
    val category: String, val iconUrl: String?, val permissions: List<String>,
    val userPermissions: List<String>, val ageRestricted: Boolean,
    val isApproved: Boolean, val isActive: Boolean, val isFavorite: Boolean,
)
@Serializable data class CreateBotRequest(
    val slug: String, val name: String, val username: String, val description: String,
    val category: String, val permissions: List<String> = listOf("profile_read"), val ageRestricted: Boolean = false,
)
@Serializable data class UpdateBotRequest(val category: String? = null, val isApproved: Boolean? = null, val isActive: Boolean? = null)
@Serializable data class UpdateBotPermissionsRequest(val permissions: List<String>)

// ---------- Owner ----------
@Serializable data class GrantStarsRequest(val username: String, val amount: Long)
@Serializable data class GrantGiftRequest(val username: String, val modelId: Long)
@Serializable data class GrantAllStarsRequest(val amount: Long, val includeBanned: Boolean = false, val reason: String? = null)
@Serializable data class GrantAllGiftRequest(val modelId: Long, val includeBanned: Boolean = false, val message: String? = null)
@Serializable data class GrantPremiumRequest(val username: String, val days: Int)
@Serializable data class BanUserRequest(val username: String, val banned: Boolean, val reason: String? = null)

// ---------- Groups & Channels ----------
@Serializable data class RoomDto(
    val id: Long,
    val kind: String,
    val title: String,
    val username: String? = null,
    val description: String = "",
    val avatarUrl: String? = null,
    val ownerId: Long,
    val isPublic: Boolean = true,
    val memberCount: Int = 0,
    val myRole: String? = null,
    val unreadCount: Int = 0,
    val lastMessage: RoomMessageDto? = null,
    val lastMessageAt: String = "",
)
@Serializable data class RoomMemberDto(
    val userId: Long,
    val username: String,
    val displayName: String = "",
    val avatarUrl: String? = null,
    val role: String,
    val joinedAt: String = "",
)
@Serializable data class RoomDetailDto(
    val room: RoomDto,
    val members: List<RoomMemberDto>,
)
@Serializable data class RoomMessageDto(
    val id: Long,
    val roomId: Long,
    val senderId: Long,
    val senderUsername: String,
    val senderDisplayName: String = "",
    val clientMsgId: String? = null,
    val body: String = "",
    val attachmentUrl: String? = null,
    val attachmentType: String = "NONE",
    val attachmentName: String? = null,
    val attachmentSize: Long? = null,
    val giftItemId: Long? = null,
    val createdAt: String = "",
)
@Serializable data class CreateRoomRequest(
    val kind: String,
    val title: String,
    val username: String? = null,
    val description: String = "",
    val isPublic: Boolean = true,
    val memberUsernames: List<String> = emptyList(),
)
@Serializable data class AddRoomMemberRequest(val username: String, val role: String = "MEMBER")
@Serializable data class SendRoomMessageRequest(
    val body: String = "",
    val clientMsgId: String? = null,
    val attachmentFile: String? = null,
    val attachmentType: String = "NONE",
    val attachmentName: String? = null,
    val attachmentSize: Long? = null,
    val giftItemId: Long? = null,
)

// ---------- Admin roles ----------
@Serializable data class SetRoleRequest(val username: String, val role: String)
@Serializable data class AdminPermissionsRequest(
    val username: String,
    val canBan: Boolean = false,
    val canUnban: Boolean = false,
    val canGrantStars: Boolean = false,
    val canGrantGift: Boolean = false,
)
@Serializable data class AdminPermissionDto(
    val canBan: Boolean,
    val canUnban: Boolean,
    val canGrantStars: Boolean,
    val canGrantGift: Boolean,
)
@Serializable data class AdminUserDto(
    val id: Long,
    val username: String,
    val displayName: String,
    val role: String,
    val permissions: AdminPermissionDto,
)
@Serializable data class FileUploadResponse(val name: String, val url: String, val contentType: String, val size: Long)
@Serializable data class AuditDto(val id: Long, val actor: String?, val action: String, val details: String, val createdAt: String)
