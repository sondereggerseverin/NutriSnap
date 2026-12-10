package ch.nutrisnap.app.ui.screens.recipes

import ch.nutrisnap.app.ui.theme.NutriFont
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.nutrisnap.app.data.model.Recipe
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File
import ch.nutrisnap.app.ui.theme.NutriRadius

/**
 * Recipe image with a graceful fallback. If [Recipe.imageUrl] is set, shows it
 * via AsyncImage; otherwise shows a platform-tinted gradient with a fork/knife
 * icon, so cards never look "empty" the way a missing-image gap used to.
 */

/** Coil-Modell: lokale file://- oder Absolute-Pfade als File, sonst URL-String. */
internal fun coilModel(url: String): Any {
    val path = when {
        url.startsWith("file://") -> url.removePrefix("file://")
        url.startsWith("/") && !url.startsWith("http") -> url
        else -> return url
    }
    val f = java.io.File(path)
    return if (f.exists()) f else url
}

@Composable
internal fun RecipeThumbnail(
    recipe:   Recipe,
    modifier: Modifier = Modifier,
    size:     androidx.compose.ui.unit.Dp? = null,
    shape:    RoundedCornerShape = RoundedCornerShape(NutriRadius.sm),
    onRetryImage: (() -> Unit)? = null,
    imageRefreshStatus: String? = null
) {
    val context = LocalContext.current
    val box = if (size != null) modifier.then(Modifier.size(size)) else modifier
    val url = recipe.imageUrl
    // Track load failure so CDN-expired/auth-gated TikTok URLs fall back to gradient
    var imageLoadFailed by remember(url) { mutableStateOf(false) }
    // Decode-Größe begrenzen: Grid-Thumbs brauchen keine 2k-Fotos (RAM + Scroll-Jank)
    val decodePx = ((size?.value ?: 96f) * 3f).toInt().coerceIn(96, 480)

    if (!url.isNullOrBlank() && !imageLoadFailed) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(coilModel(url))
                .size(decodePx)
                .crossfade(false)
                .build(),
            contentDescription = recipe.displayTitle(),
            modifier = box.clip(shape),
            contentScale = ContentScale.Crop,
            onError = { imageLoadFailed = true }
        )
    } else {
        val (gradientColors, icon) = platformVisuals(recipe.platform)
        Box(
            modifier = box.clip(shape).background(Brush.linearGradient(gradientColors)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.size((size ?: 64.dp) * 0.35f))
                if (onRetryImage != null && !recipe.sourceUrl.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    when (imageRefreshStatus) {
                        "loading" -> CircularProgressIndicator(
                            Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp
                        )
                        "fail" -> TextButton(onClick = onRetryImage) {
                            Text("Kein Bild – erneut", color = Color.White, fontSize = NutriFont.Caption)
                        }
                        else -> TextButton(onClick = onRetryImage) {
                            Text("Bild nachladen", color = Color.White, fontSize = NutriFont.Caption)
                        }
                    }
                }
            }
        }
    }
}

internal fun platformVisuals(platform: String?): Pair<List<Color>, androidx.compose.ui.graphics.vector.ImageVector> =
    when (platform?.lowercase()) {
        "instagram" -> listOf(Color(0xFFFEDA77), Color(0xFFDC2743), Color(0xFF962FBF)) to Icons.Default.CameraAlt
        "tiktok"    -> listOf(Color(0xFF25F4EE), Color(0xFF000000), Color(0xFFFE2C55)) to Icons.Default.VideoLibrary
        "ki"        -> listOf(Color(0xFFFF9B45), Color(0xFFD9633B)) to Icons.Default.AutoAwesome
        "bild"      -> listOf(Color(0xFF5B8DEF), Color(0xFF3A6BC7)) to Icons.Default.Photo
        "manual"    -> listOf(Color(0xFF457B9D), Color(0xFF1D3557)) to Icons.Default.Edit
        else        -> listOf(Color(0xFF2D6A4F), Color(0xFF40916C)) to Icons.Default.RestaurantMenu
    }



// (MicronutrientTable + MICRO_META wurden nach ui/components/Components.kt verschoben,
// damit sie auch von DiaryScreen für einzelne Tagebuch-Einträge genutzt werden können.)


