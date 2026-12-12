package dev.glasslab.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * Draw the scrolling content under a fixed header using the surrounding surface's optics.
 * The header itself is a sibling. Only the top strip is filtered, never the wallpaper or title.
 */
@Composable
fun Modifier.glassScrollEdge(
    style: GlassStyle,
    headerHeight: Dp,
    scrolled: () -> Boolean,
): Modifier {
    val content = rememberGraphicsLayer()
    val patch = rememberGraphicsLayer()
    val shader = remember { runCatching { GlassPlatformEffects.createShader(GLASS_REFRACTION) }.getOrNull() }
    return drawWithCache {
        val height = headerHeight.roundToPx().coerceIn(0, size.height.roundToInt())
        val bottom = height.toFloat()
        val parameters = style.parametersFor(size.width, bottom, density, headerHeight.value / 2f)
        val padding = parameters.paddingPx.toFloat()
        val patchSize = IntSize(
            size.width.roundToInt() + 2 * parameters.paddingPx,
            height + 2 * parameters.paddingPx,
        )
        patch.renderEffect = GlassPlatformEffects.createEffect(
            shader = shader,
            surfaceWidth = size.width,
            surfaceHeight = bottom,
            paddingPx = padding,
            radiusPx = parameters.cornerPx,
            refractionPx = parameters.refractionPx,
            blurPx = parameters.blurPx,
            saturation = if (style.variant == GlassVariant.Clear) 1.04f else 1.13f,
        )
        val strip = Rect(0f, 0f, size.width, bottom)
        // Keep bright icons faint behind the text, then bring them into focus in the gap below it.
        val focusStart = 0.76f
        val transition = strip.copy(top = bottom * focusStart)
        val haze = Brush.verticalGradient(
            0f to Color.Transparent,
            0.44f to Color.White.copy(alpha = 0.16f),
            0.60f to Color.White.copy(alpha = 0.36f),
            focusStart to Color.White.copy(alpha = 0.82f),
            1f to Color.Transparent,
            endY = bottom,
        )
        val focus = Brush.verticalGradient(
            colors = listOf(Color.Transparent, Color.White),
            startY = transition.top,
            endY = bottom,
        )
        val isolate = Paint()
        val combine = Paint().apply { blendMode = BlendMode.Plus }
        onDrawWithContent {
            if (height == 0 || !scrolled()) {
                drawContent()
            } else if (!drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                clipRect(top = bottom) { this@onDrawWithContent.drawContent() }
            } else {
                content.record { this@onDrawWithContent.drawContent() }
                clipRect(top = bottom) { drawLayer(content) }
                patch.record(size = patchSize) {
                    translate(padding, padding) { drawLayer(content) }
                }
                // Isolate both masks from the sheet. Tint only pixels contributed by the list.
                clipRect(bottom = bottom) {
                    drawContext.canvas.withSaveLayer(strip, isolate) {
                        translate(-padding, -padding) { drawLayer(patch) }
                        drawRect(style.baseTint, blendMode = BlendMode.SrcAtop)
                        drawRect(style.tint.copy(alpha = parameters.tintAlpha), blendMode = BlendMode.SrcAtop)
                        drawRect(haze, blendMode = BlendMode.DstIn)
                        clipRect(top = transition.top, bottom = bottom) {
                            drawContext.canvas.withSaveLayer(transition, combine) {
                                drawLayer(content)
                                drawRect(focus, blendMode = BlendMode.DstIn)
                            }
                        }
                    }
                }
            }
        }
    }
}
