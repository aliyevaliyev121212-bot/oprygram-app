package app.oprygram.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.rememberAsyncImagePainter
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import kotlin.math.cos
import kotlin.math.sin

private val NFT_FILES = listOf(
    "01_golden_star.svg",
    "02_crystal_heart.svg",
    "03_mystic_crown.svg",
    "04_cosmic_orb.svg",
    "05_royal_ring.svg",
    "06_phoenix_feather.svg",
    "07_neon_trophy.svg",
    "08_lucky_chest.svg",
    "09_original_star.svg",
)

/**
 * Анимация «солнечной системы» вокруг аватара.
 * Используются оригинальные SVG-значки FocusGram из app/src/main/assets/nft/.
 * Количество спутников равно числу предметов в коллекции пользователя (не больше 9).
 */
@Composable
fun NftOrbit(avatar: @Composable () -> Unit, nftCount: Int, size: Dp = 64.dp) {
    val count = nftCount.coerceIn(0, NFT_FILES.size)
    if (count == 0) {
        avatar()
        return
    }

    val context = LocalContext.current
    val loader = remember {
        ImageLoader.Builder(context)
            .components { add(SvgDecoder.Factory()) }
            .build()
    }
    val transition = rememberInfiniteTransition(label = "nft-orbit")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 24_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "nft-orbit-angle",
    )

    Box(
        modifier = Modifier.size(size + 30.dp),
        contentAlignment = Alignment.Center,
    ) {
        avatar()
        for (i in 0 until count) {
            key(i) {
                val radians = Math.toRadians((angle + i * (360f / count)).toDouble())
                val radius = size / 2 + 11.dp
                val painter = rememberAsyncImagePainter(
                    model = ImageRequest.Builder(context)
                        .data("file:///android_asset/nft/${NFT_FILES[i]}")
                        .size(72)
                        .build(),
                    imageLoader = loader,
                )
                Image(
                    painter = painter,
                    contentDescription = null,
                    modifier = Modifier
                        .offset(x = radius * cos(radians).toFloat(), y = radius * sin(radians).toFloat())
                        .size(20.dp)
                        .clip(CircleShape),
                )
            }
        }
    }
}
