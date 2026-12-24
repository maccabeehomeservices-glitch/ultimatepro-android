package com.ultimatepro.ui.company

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.withTimeoutOrNull

// The company's logo, or its initials in a colored circle (David 2026-12-24). Same colors and
// initials as the web (components/CompanyLogo.jsx and the web alerts).
private val COLORS = longArrayOf(0xFF1565C0, 0xFF2E7D32, 0xFFC62828, 0xFF6A1B9A, 0xFFB45309, 0xFF00838F, 0xFFAD1457, 0xFF5D4037)

fun companyInitials(name: String?): String {
    val w = name.orEmpty().trim().split(Regex("\\s+")).filter { it.firstOrNull()?.isLetterOrDigit() == true }
    if (w.isEmpty()) return "?"
    return (w[0].take(1) + (w.getOrNull(1)?.take(1) ?: "")).uppercase()
}

fun companyColor(name: String?): Long {
    var h = 0L
    name.orEmpty().forEach { h = (h * 31 + it.code) and 0xFFFFFFFFL }
    return COLORS[(h % COLORS.size).toInt()]
}

@Composable
fun CompanyLogo(name: String?, logoUrl: String?, size: Dp = 28.dp) {
    var broken by remember(logoUrl) { mutableStateOf(false) }
    if (!logoUrl.isNullOrBlank() && !broken) {
        AsyncImage(
            model = logoUrl, contentDescription = null, contentScale = ContentScale.Fit, onError = { broken = true },
            modifier = Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(Color.White))
    } else {
        Box(Modifier.size(size).clip(CircleShape).background(Color(companyColor(name))), contentAlignment = Alignment.Center) {
            // Sized by the circle, not by the phone's text size setting.
            Text(companyInitials(name), color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1,
                fontSize = with(LocalDensity.current) { (size * 0.4f).toSp() })
        }
    }
}

/** For the alert: the logo when it loads within a few seconds, else the initials. */
suspend fun companyBitmap(ctx: Context, name: String?, logoUrl: String?): Bitmap {
    val px = 192
    if (!logoUrl.isNullOrBlank()) {
        val r = withTimeoutOrNull(4_000) {
            ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(logoUrl).size(px).allowHardware(false).build())
        }
        (r as? SuccessResult)?.drawable?.let { d ->
            val src = d.toBitmap()
            val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val c = Canvas(out).apply { drawColor(android.graphics.Color.WHITE) }
            val s = minOf(px.toFloat() / src.width, px.toFloat() / src.height)
            val w = src.width * s; val h = src.height * s
            c.drawBitmap(src, null, android.graphics.RectF((px - w) / 2, (px - h) / 2, (px + w) / 2, (px + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
            return out
        }
    }
    val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = companyColor(name).toInt() }
    Canvas(out).apply {
        drawCircle(px / 2f, px / 2f, px / 2f, p)
        p.color = android.graphics.Color.WHITE; p.textSize = px * 0.4f; p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        drawText(companyInitials(name), px / 2f, px / 2f - (p.ascent() + p.descent()) / 2, p)
    }
    return out
}
