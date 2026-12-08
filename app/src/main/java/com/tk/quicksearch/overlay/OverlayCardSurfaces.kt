package com.tk.quicksearch.overlay

import com.tk.quicksearch.shared.ui.theme.AppColors
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import com.tk.quicksearch.shared.ui.theme.LocalIsSystemWallpaperActive
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import com.tk.quicksearch.searchEngines.inline.drawCardGlow
import com.tk.quicksearch.shared.ui.theme.DesignTokens
import com.tk.quicksearch.shared.ui.theme.LocalAppIsDarkTheme
import com.tk.quicksearch.shared.ui.theme.LocalOverlaySurfaceTones

/** True inside the overlay's split layout, where the search bar and results float as cards. */
val LocalOverlayCards = staticCompositionLocalOf { false }

/**
 * The cards' material. Separation from the app behind comes from the overlay's dim (and blur), so
 * the cards themselves stay quiet: their fill is the overlay's card tone (OverlaySurfaceTones), with
 * a light-catching top edge in dark mode and a soft, wide shadow in light mode, where a white edge
 * doesn't show.
 */
private const val DARK_CARD_HIGHLIGHT_ALPHA = 0.16f
private val CardHighlightWidth = DesignTokens.BorderWidth
/** How far down the top-edge highlight fades out. */
private val CardHighlightFade = DesignTokens.Spacing40
private val LightCardShadowExtent = DesignTokens.SpacingXLarge
private val LightCardShadowOffsetY = DesignTokens.SpacingXSmall
private const val LIGHT_CARD_SHADOW_STRENGTH = 2f

/**
 * Makes this node one of the overlay's floating cards: it paints the card tone in [shape] at its own
 * bounds (so the fill follows size animations in the same frame), with the cards' finish. Taps on
 * the card's empty space are swallowed so they don't reach the dismiss-on-scrim handler. Does
 * nothing outside the overlay, or while [enabled] is false.
 */
@Composable
fun Modifier.overlayCard(
    shape: Shape,
    enabled: Boolean = true,
): Modifier {
    if (!enabled || !LocalOverlayCards.current) return this
    val tones = LocalOverlaySurfaceTones.current ?: return this
    // mod: translucent overlay cards over wallpaper
    val fill =
        if (LocalIsSystemWallpaperActive.current) {
            tones.card.copy(alpha = if (LocalAppIsDarkTheme.current) 0.70f else 0.90f)
        } else {
            tones.card
        }
    val isDark = LocalAppIsDarkTheme.current
    val showHighlight = isDark && tones.showTopEdgeHighlight
    // mod: wallpaper inside overlay cards (Patch 4d)
    val modBitmap = ModOverlayWallpaper.bitmap
    val modTintAlpha = ModOverlayWallpaper.tintAlpha
    val modTintColor = AppColors.WallpaperOverlayTint
    val modView = LocalView.current
    val modPos = remember { mutableStateOf(Offset.Zero) }
    return this
        .onGloballyPositioned { modPos.value = it.positionInWindow() }
        .drawWithCache {
            val outline = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
            onDrawBehind {
                if (!isDark) drawCardShadow(outline)
                if (modBitmap != null) {
                    clipPath(outline) {
                        modDrawWallpaper(modBitmap, modPos.value, modView.rootView.width, modView.rootView.height)
                    }
                    // mod: Home's scrim and tint (Patch 4i)
                    drawPath(outline, Color.Black.copy(alpha = 0.3f))
                    drawPath(outline, modTintColor.copy(alpha = modTintAlpha))
                } else {
                    drawPath(outline, fill)
                }
                if (showHighlight) clipPath(outline) { drawCardHighlight(outline) }
            }
        }
        // No semantics or ripple: the card's blank space has no action of its own.
        .pointerInput(Unit) { detectTapGestures { } }
}

private fun DrawScope.drawCardShadow(outline: Path) {
    translate(top = LightCardShadowOffsetY.toPx()) {
        drawCardGlow(outline, Color.Black, LightCardShadowExtent, LIGHT_CARD_SHADOW_STRENGTH)
    }
}

/** Dark mode only, and not on AMOLED's pure black cards. */
@Composable
private fun showOverlayCardHighlight(): Boolean =
    LocalAppIsDarkTheme.current && LocalOverlaySurfaceTones.current?.showTopEdgeHighlight != false

/** The light-catching top edge, drawn inside [outline] (the caller clips to it). */
private fun DrawScope.drawCardHighlight(outline: Path) {
    drawPath(
        path = outline,
        brush =
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = DARK_CARD_HIGHLIGHT_ALPHA),
                1f to Color.Transparent,
                startY = 0f,
                endY = CardHighlightFade.toPx(),
            ),
        // Centred on the edge and clipped to the card, so only its inner half shows.
        style = Stroke(width = CardHighlightWidth.toPx() * 2f),
    )
}

/**
 * The cards' top-edge highlight drawn over a node's own content, for a card that paints an opaque
 * fill of its own (the search bar), which would otherwise hide it.
 */
@Composable
internal fun Modifier.overlayCardHighlight(shape: Shape): Modifier {
    if (!showOverlayCardHighlight()) return this
    return drawWithCache {
        val outline = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
        onDrawWithContent {
            drawContent()
            clipPath(outline) { drawCardHighlight(outline) }
        }
    }
}

/** The overlay cards' finish on a single node drawn with [shape] (the pinned glance bubble). */
@Composable
internal fun Modifier.overlayCardFinish(shape: Shape): Modifier {
    val isDark = LocalAppIsDarkTheme.current
    val showHighlight = showOverlayCardHighlight()
    return drawWithCache {
        val outline = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
        onDrawWithContent {
            if (!isDark) drawCardShadow(outline)
            drawContent()
            if (showHighlight) clipPath(outline) { drawCardHighlight(outline) }
        }
    }
}

// mod: shared wallpaper for overlay cards (Patch 4d)
object ModOverlayWallpaper {
    var bitmap by mutableStateOf<ImageBitmap?>(null)
    var tintAlpha by mutableStateOf(0f)
}

private fun DrawScope.modDrawWallpaper(bmp: ImageBitmap, pos: Offset, winW: Int, winH: Int) {
    if (winW <= 0 || winH <= 0 || bmp.width <= 0 || bmp.height <= 0) return
    val scale = maxOf(winW.toFloat() / bmp.width, winH.toFloat() / bmp.height)
    val w = (bmp.width * scale).roundToInt()
    val h = (bmp.height * scale).roundToInt()
    val left = ((winW - w) / 2f - pos.x).roundToInt()
    val top = (-pos.y).roundToInt()
    drawImage(bmp, dstOffset = IntOffset(left, top), dstSize = IntSize(w, h), filterQuality = FilterQuality.High)
}

// mod: fast blur (Patch 4g) - always works on a small copy
fun modBlurBitmap(src: ImageBitmap, radiusPx: Float): ImageBitmap {
    if (radiusPx < 1f) return src
    return runCatching {
        val raw = src.asAndroidBitmap()
        val base =
            if (raw.config?.name == "HARDWARE") raw.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else raw
        val scale = (720f / maxOf(base.width, base.height)).coerceAtMost(1f)
        var bmp =
            if (scale < 1f) {
                android.graphics.Bitmap.createScaledBitmap(
                    base,
                    (base.width * scale).roundToInt().coerceAtLeast(1),
                    (base.height * scale).roundToInt().coerceAtLeast(1),
                    true,
                )
            } else {
                base
            }
        var r = radiusPx * scale
        while (r > 12f && bmp.width > 64 && bmp.height > 64) {
            bmp = android.graphics.Bitmap.createScaledBitmap(bmp, bmp.width / 2, bmp.height / 2, true)
            r /= 2f
        }
        val ri = r.roundToInt()
        if (ri < 1) return@runCatching bmp.asImageBitmap()
        modBoxBlur(bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, true), ri.coerceAtMost(25)).asImageBitmap()
    }.getOrDefault(src)
}

private fun modBoxBlur(bmp: android.graphics.Bitmap, r: Int): android.graphics.Bitmap {
    val w = bmp.width
    val h = bmp.height
    val px = IntArray(w * h)
    val tmp = IntArray(w * h)
    bmp.getPixels(px, 0, w, 0, 0, w, h)
    repeat(3) {
        modBoxPass(px, tmp, w, h, r, horizontal = true)
        modBoxPass(tmp, px, w, h, r, horizontal = false)
    }
    bmp.setPixels(px, 0, w, 0, 0, w, h)
    return bmp
}

private fun modBoxPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
    val lines = if (horizontal) h else w
    val len = if (horizontal) w else h
    val div = 2 * r + 1
    for (line in 0 until lines) {
        fun idx(i: Int): Int {
  val c = i.coerceIn(0, len - 1)
  return if (horizontal) line * w + c else c * w + line
        }
        var a = 0
        var rr = 0
        var g = 0
        var b = 0
        for (i in -r..r) {
  val c = src[idx(i)]
  a += c ushr 24
  rr += (c shr 16) and 0xFF
  g += (c shr 8) and 0xFF
  b += c and 0xFF
        }
        for (i in 0 until len) {
  dst[idx(i)] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
  val cOut = src[idx(i - r)]
  val cIn = src[idx(i + r + 1)]
  a += (cIn ushr 24) - (cOut ushr 24)
  rr += ((cIn shr 16) and 0xFF) - ((cOut shr 16) and 0xFF)
  g += ((cIn shr 8) and 0xFF) - ((cOut shr 8) and 0xFF)
  b += (cIn and 0xFF) - (cOut and 0xFF)
        }
    }
}
