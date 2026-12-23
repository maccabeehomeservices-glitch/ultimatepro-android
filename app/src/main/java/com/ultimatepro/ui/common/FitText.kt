package com.ultimatepro.ui.common

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

/** Labels that should end up the same size (the bottom menu, the stat cards) share one of these. */
class FitGroup { var scale by mutableStateOf(1f) }

@Composable
fun rememberFitGroup(): FitGroup =
    remember(LocalConfiguration.current.screenWidthDp, LocalDensity.current.fontScale) { FitGroup() }

/**
 * David 2026-12-23 (Fold7, phone text size raised to normal): a word must never break or be cut.
 * One line, never wrapped; if it does not fit the space, the text is made just small enough to fit
 * (down to [minScale]), then ends with … as a last resort. Same font, weight and color otherwise.
 */
@Composable
fun FitText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    minScale: Float = 0.5f,
    group: FitGroup? = null,
) {
    val base = style.merge(TextStyle(
        fontSize = if (fontSize.isSpecified) fontSize else if (style.fontSize.isSpecified) style.fontSize else 14.sp,
        fontWeight = fontWeight,
    ))
    // Start again when the text, the screen width (fold / unfold) or the phone's text size changes.
    val key = Triple(text, LocalConfiguration.current.screenWidthDp, LocalDensity.current.fontScale)
    var own by remember(key) { mutableStateOf(1f) }
    var ready by remember(key) { mutableStateOf(false) }
    val scale = group?.scale ?: own
    Text(
        text,
        modifier.drawWithContent { if (ready) drawContent() },
        color = color,
        style = base.copy(fontSize = base.fontSize * scale),
        textAlign = textAlign,
        maxLines = 1,
        softWrap = false,
        overflow = if (scale <= minScale) TextOverflow.Ellipsis else TextOverflow.Clip,
        onTextLayout = { r ->
            if (r.didOverflowWidth && scale > minScale) {
                val next = (scale * 0.92f).coerceAtLeast(minScale)
                if (group != null) { if (next < group.scale) group.scale = next } else own = next
            } else ready = true
        },
    )
}

/** Count on a notification badge. The badge is a fixed small shape, so its number does not grow with the phone's text size. */
@Composable
fun BadgeCount(count: Int) {
    val fs = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Text(if (count > 99) "99+" else count.toString(), fontSize = (11f / fs).sp, lineHeight = (12f / fs).sp, maxLines = 1, softWrap = false)
}
