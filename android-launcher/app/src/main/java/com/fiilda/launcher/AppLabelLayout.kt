package com.fiilda.launcher

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/** Measure unconstrained height with the same font resolver, density and style as the label. */
@Composable
internal fun measuredAppLabelHeight(
    text: String,
    fontSize: TextUnit,
    maxWidth: Dp,
    maxLines: Int,
    style: TextStyle,
    horizontalPadding: Dp = 0.dp,
): Dp {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val widthPx = with(density) {
        (maxWidth.roundToPx() - horizontalPadding.roundToPx() * 2).coerceAtLeast(0)
    }
    // Arithmetic sp conversion alone misses fallback font metrics and nonlinear line-height scaling.
    val result = textMeasurer.measure(
        text = text,
        style = style.copy(
            fontSize = fontSize,
            lineHeight = fontSize * AppLabelLineHeightRatio,
            textAlign = TextAlign.Center,
        ),
        overflow = TextOverflow.Ellipsis,
        maxLines = maxLines,
        constraints = Constraints(maxWidth = widthPx),
    )
    return with(density) { result.size.height.toDp() }
}
