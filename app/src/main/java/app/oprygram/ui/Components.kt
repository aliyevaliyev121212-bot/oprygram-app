package app.oprygram.ui

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.oprygram.net.ApiClient
import app.oprygram.ui.theme.CrimsonErr
import app.oprygram.ui.theme.EmeraldOk
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PickedUploadFile(val name: String, val mime: String, val bytes: ByteArray)

suspend fun readPickedFile(context: Context, uri: Uri): PickedUploadFile = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    var name = "file"
    resolver.query(uri, null, null, null, null)?.use { c ->
        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: name
    }
    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Не удалось прочитать файл")
    PickedUploadFile(name, resolver.getType(uri) ?: "application/octet-stream", bytes)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpryGramTopBar(title: String, onBack: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold) },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                }
            }
        },
        actions = { trailing() },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.42f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content()
        }
    }
}

@Composable
fun UserAvatar(
    name: String,
    avatarUrl: String?,
    isPremium: Boolean,
    size: Dp = 44.dp,
    nftCount: Int = 0,
) {
    if (nftCount > 0) {
        NftOrbit(
            avatar = { UserAvatarCore(name, avatarUrl, isPremium, size) },
            nftCount = nftCount,
            size = size,
        )
    } else {
        UserAvatarCore(name, avatarUrl, isPremium, size)
    }
}

@Composable
private fun UserAvatarCore(name: String, avatarUrl: String?, isPremium: Boolean, size: Dp) {
    val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "O"
    val primary = MaterialTheme.colorScheme.primary
    Box(contentAlignment = Alignment.BottomEnd) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(if (isPremium) 2.dp else 1.dp, if (isPremium) primary else MaterialTheme.colorScheme.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (!avatarUrl.isNullOrBlank()) {
                AsyncImage(
                    model = avatarUrl,
                    contentDescription = name,
                    modifier = Modifier.size(size).clip(CircleShape),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Text(initial, style = MaterialTheme.typography.titleMedium, color = primary, fontWeight = FontWeight.Bold)
            }
        }
        if (isPremium) {
            Icon(
                Icons.Filled.Verified,
                contentDescription = "Premium",
                tint = primary,
                modifier = Modifier.size(16.dp).background(MaterialTheme.colorScheme.background, CircleShape),
            )
        }
    }
}

@Composable
fun StatusBanner(text: String?, isError: Boolean = false) {
    if (text.isNullOrBlank()) return
    Text(
        text = text,
        color = if (isError) CrimsonErr else EmeraldOk,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isError) CrimsonErr.copy(alpha = 0.12f) else EmeraldOk.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
fun rarityColor(rarity: String): Color = when (rarity.uppercase()) {
    "LEGENDARY" -> Color(0xFFFFB800)
    "EPIC" -> Color(0xFFB36BFF)
    "RARE" -> Color(0xFF4CA6FF)
    "UNCOMMON" -> EmeraldOk
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format("%.1f МБ", bytes / 1048576.0)
    bytes >= 1024 -> String.format("%.0f КБ", bytes / 1024.0)
    else -> "$bytes Б"
}

fun downloadMediaAttachment(context: Context, url: String, fileName: String?) {
    runCatching {
        val fullUrl = if (url.contains('?')) "$url&download=1" else "$url?download=1"
        val safeName = (fileName?.takeIf { it.isNotBlank() } ?: "oprygram_file")
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val req = DownloadManager.Request(Uri.parse(fullUrl))
            .setTitle(safeName)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        val token = ApiClient.token
        if (!token.isNullOrBlank() && url.startsWith("${ApiClient.baseUrl}/api/media/")) {
            req.addRequestHeader("Authorization", "Bearer $token")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeName)
        } else {
            req.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, safeName)
        }
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        dm.enqueue(req)
        Toast.makeText(context, "Загрузка: $safeName", Toast.LENGTH_SHORT).show()
    }.onFailure {
        Toast.makeText(context, "Не удалось скачать файл", Toast.LENGTH_SHORT).show()
    }
}
