package ru.keegoo.companion.ui.stories

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import ru.keegoo.companion.R
import kotlin.math.roundToInt

private data class RecapTheme(val column: Int, val row: Int, val shade: Color, val ink: Color)

private val themes = mapOf(
    "cover" to RecapTheme(0, 0, Color(0xFF181022), Color(0xFFE5C7FF)),
    "sleep" to RecapTheme(1, 0, Color(0xFF101123), Color(0xFFD8D1FF)),
    "morning" to RecapTheme(2, 0, Color(0xFF190F1E), Color(0xFFFFD0AF)),
    "walk" to RecapTheme(0, 1, Color(0xFF0E1B1B), Color(0xFFD5EFAE)),
    "screen" to RecapTheme(1, 1, Color(0xFF0D1A26), Color(0xFFBCEDFB)),
    "checkin" to RecapTheme(2, 1, Color(0xFF1B1212), Color(0xFFFFD3AD)),
)

internal fun recapAccent(theme: String) = (themes[theme] ?: themes.getValue("cover")).ink

internal val recapBaseColor = Color(0xFF15111D)

internal fun recapShade(theme: String) = (themes[theme] ?: themes.getValue("cover")).shade

internal fun recapBackground(theme: String): Brush =
    Brush.verticalGradient(0.13f to recapShade(theme), 0.65f to recapBaseColor)

@Composable
internal fun RecapArtwork(
    theme: String,
    modifier: Modifier = Modifier,
    alignToBottom: Boolean = false,
) {
    val atlas = ImageBitmap.imageResource(R.drawable.year_recap_artwork)
    val tile = themes[theme] ?: themes.getValue("cover")
    Canvas(modifier) {
        val width = size.width.roundToInt()
        val height = size.height.roundToInt()
        if (width <= 0 || height <= 0) return@Canvas
        val tileWidth = atlas.width / 3
        val tileHeight = atlas.height / 2
        val usableWidth = tileWidth - 6
        val usableHeight = tileHeight - 6
        val aspect = size.width / size.height
        val sourceWidth = (usableHeight * aspect).roundToInt().coerceIn(1, usableWidth)
        val sourceHeight = (usableWidth / aspect).roundToInt().coerceIn(1, usableHeight)
        val offsetY = if (alignToBottom) tileHeight - sourceHeight - 3 else (tileHeight - sourceHeight) / 2
        drawImage(
            image = atlas,
            srcOffset = IntOffset(
                tile.column * tileWidth + (tileWidth - sourceWidth) / 2,
                tile.row * tileHeight + offsetY,
            ),
            srcSize = IntSize(sourceWidth, sourceHeight),
            dstSize = IntSize(width, height),
            filterQuality = FilterQuality.Medium,
        )
    }
}
