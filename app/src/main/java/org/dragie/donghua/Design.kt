package org.dragie.donghua

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val Ink = Color(0xFF10120F)
internal val Panel = Color(0xFF1A1D17)
internal val Edge = Color(0xFF34382C)
internal val Paper = Color(0xFFF4F5EB)
internal val Dim = Color(0xFFB0B3A4)
internal val Lime = Color(0xFFE4F88D)
internal val Headline = FontFamily(Font(R.font.barlow_bold, FontWeight.Bold))
internal val Body = FontFamily(Font(R.font.dm_sans))

@Composable
fun DragieTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Lime, onPrimary = Ink, background = Ink, onBackground = Paper,
            surface = Panel, onSurface = Paper, surfaceVariant = Edge, onSurfaceVariant = Dim,
            outline = Edge
        ),
        typography = Typography(
            bodyLarge = TextStyle(fontFamily = Body, fontSize = 16.sp, lineHeight = 24.sp),
            bodyMedium = TextStyle(fontFamily = Body, fontSize = 14.sp, lineHeight = 20.sp),
            bodySmall = TextStyle(fontFamily = Body, fontSize = 12.sp, lineHeight = 17.sp),
            labelLarge = TextStyle(fontFamily = Body, fontSize = 14.sp),
            titleLarge = TextStyle(fontFamily = Headline, fontWeight = FontWeight.Bold, fontSize = 28.sp)
        ),
        content = content
    )
}

@Composable
internal fun Display(text: String, size: Int, modifier: Modifier = Modifier) {
    Text(text, modifier, color = Paper, fontFamily = Headline, fontWeight = FontWeight.Bold,
        fontSize = size.sp, lineHeight = (size * 0.92).sp)
}

@Composable
internal fun Label(text: String, color: Color = Dim, modifier: Modifier = Modifier) {
    Text(text, modifier, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.55.sp)
}

internal enum class Mark {
    Play, Pause, Replay, Rewind, Forward, Back, Arrow, Refresh, History, Collection, Search, Close,
    Sort, Check, Screen, Exit, Servers, Next, Open, Captions, Settings, Brightness, Volume, Muted,
    Calendar, Expand, Collapse, Plus
}

@Composable
internal fun Glyph(mark: Mark, color: Color = Paper, size: Dp = 22.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val step = this.size.minDimension / 24f
        fun point(x: Float, y: Float) = Offset(step * x, step * y)
        fun line(x: Float, y: Float, ex: Float, ey: Float) {
            drawLine(color, point(x, y), point(ex, ey), 1.7f * step, StrokeCap.Round)
        }
        /**
         * A circular arrow around (12, 12): the arc ends at the top and the arrowhead sits on that end,
         * pointing along the circle (right for clockwise, left for counterclockwise).
         */
        fun circularArrow(radius: Float, clockwise: Boolean) {
            val gap = 50f
            drawArc(color, if (clockwise) -90f + gap else -90f - gap, if (clockwise) 360f - gap else gap - 360f,
                false, point(12f - radius, 12f - radius), Size(2 * radius * step, 2 * radius * step),
                style = Stroke(1.7f * step, cap = StrokeCap.Round))
            val tipY = 12f - radius
            val direction = if (clockwise) 1f else -1f
            val tipX = 12f + direction * 1.2f
            line(tipX, tipY, tipX - direction * 3.6f, tipY - 3.1f)
            line(tipX, tipY, tipX - direction * 3.6f, tipY + 3.1f)
        }
        when (mark) {
            Mark.Play -> drawPath(Path().apply {
                moveTo(8 * step, 4.5f * step)
                lineTo(20 * step, 12 * step)
                lineTo(8 * step, 19.5f * step)
                close()
            }, color)
            Mark.Pause -> {
                drawRoundRect(color, point(7f, 5f), Size(3.6f * step, 14f * step), CornerRadius(step))
                drawRoundRect(color, point(13.4f, 5f), Size(3.6f * step, 14f * step), CornerRadius(step))
            }
            Mark.Replay, Mark.Rewind, Mark.Forward -> circularArrow(8.6f, clockwise = mark == Mark.Forward)
            Mark.Back -> { line(20f, 12f, 5f, 12f); line(5f, 12f, 11f, 6f); line(5f, 12f, 11f, 18f) }
            Mark.Arrow -> { line(4f, 12f, 19f, 12f); line(19f, 12f, 13f, 6f); line(19f, 12f, 13f, 18f) }
            Mark.Refresh -> circularArrow(7.8f, clockwise = true)
            Mark.History -> {
                drawArc(color, -151f, 306f, false, point(4f, 4f), Size(16*step, 16*step),
                    style = Stroke(1.7f*step, cap = StrokeCap.Round))
                line(4f, 4f, 4f, 9f); line(4f, 9f, 9f, 9f)
                line(12f, 8f, 12f, 12f); line(12f, 12f, 15f, 14f)
            }
            Mark.Collection -> {
                for (x in listOf(4f, 13f)) drawRoundRect(color, point(x, 4f),
                    Size(6.5f*step, 16*step), CornerRadius(1.5f*step), style = Stroke(1.7f*step))
            }
            Mark.Search -> {
                drawCircle(color, 5.7f*step, point(10f, 10f), style = Stroke(1.7f*step))
                line(14f, 14f, 20f, 20f)
            }
            Mark.Close -> { line(6f, 6f, 18f, 18f); line(6f, 18f, 18f, 6f) }
            Mark.Plus -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
            Mark.Sort -> {
                line(5f, 7f, 19f, 7f); line(5f, 12f, 15f, 12f); line(5f, 17f, 10f, 17f)
            }
            Mark.Check -> { line(5f, 12f, 10f, 17f); line(10f, 17f, 19f, 7f) }
            Mark.Screen, Mark.Exit -> {
                val edge = if (mark == Mark.Screen) 4f else 10f
                val end = 14f - edge
                line(edge, end, edge, edge); line(edge, edge, end, edge)
                line(24f - edge, end, 24f - edge, edge); line(24f - edge, edge, 24f - end, edge)
                line(edge, 24f - end, edge, 24f - edge); line(edge, 24f - edge, end, 24f - edge)
                line(24f - edge, 24f - end, 24f - edge, 24f - edge)
                line(24f - edge, 24f - edge, 24f - end, 24f - edge)
            }
            Mark.Servers -> {
                drawRoundRect(color, point(4f, 4f), Size(16*step, 6*step), CornerRadius(2*step), style = Stroke(1.6f*step))
                drawRoundRect(color, point(4f, 14f), Size(16*step, 6*step), CornerRadius(2*step), style = Stroke(1.6f*step))
                drawCircle(color, 0.9f*step, point(8f, 7f))
                drawCircle(color, 0.9f*step, point(8f, 17f))
            }
            Mark.Next -> {
                line(6f, 6f, 15f, 12f); line(15f, 12f, 6f, 18f); line(6f, 18f, 6f, 6f); line(19f, 6f, 19f, 18f)
            }
            Mark.Calendar -> {
                drawRoundRect(color, point(3.5f, 5.5f), Size(17f * step, 15f * step),
                    CornerRadius(2f * step), style = Stroke(1.6f * step))
                line(4f, 10f, 20f, 10f)
                line(8f, 3.5f, 8f, 7f); line(16f, 3.5f, 16f, 7f)
                drawCircle(color, 1.25f * step, point(12f, 15.5f))
            }
            Mark.Expand -> { line(6f, 9f, 12f, 15f); line(12f, 15f, 18f, 9f) }
            Mark.Collapse -> { line(6f, 15f, 12f, 9f); line(12f, 9f, 18f, 15f) }
            Mark.Open -> {
                line(12f, 5f, 19f, 5f); line(19f, 5f, 19f, 12f); line(19f, 5f, 10f, 14f)
                line(15f, 19f, 5f, 19f); line(5f, 19f, 5f, 9f)
            }
            Mark.Captions -> {
                drawRoundRect(color, point(3f, 5f), Size(18f * step, 14f * step),
                    CornerRadius(2.5f * step), style = Stroke(1.6f * step))
                line(6.7f, 11f, 10.4f, 11f); line(13.6f, 11f, 17.3f, 11f)
                line(6.7f, 14.6f, 17.3f, 14.6f)
            }
            Mark.Settings -> {
                line(4f, 7f, 20f, 7f); line(4f, 17f, 20f, 17f)
                drawCircle(color, 2.5f * step, point(9f, 7f))
                drawCircle(color, 2.5f * step, point(15f, 17f))
            }
            Mark.Brightness -> {
                drawCircle(color, 4.3f * step, point(12f, 12f), style = Stroke(1.6f * step))
                line(12f, 2.5f, 12f, 4.5f); line(12f, 19.5f, 12f, 21.5f)
                line(2.5f, 12f, 4.5f, 12f); line(19.5f, 12f, 21.5f, 12f)
                line(5.2f, 5.2f, 6.6f, 6.6f); line(17.4f, 17.4f, 18.8f, 18.8f)
                line(5.2f, 18.8f, 6.6f, 17.4f); line(17.4f, 6.6f, 18.8f, 5.2f)
            }
            Mark.Volume, Mark.Muted -> {
                drawPath(Path().apply {
                    moveTo(3f * step, 9f * step); lineTo(7f * step, 9f * step)
                    lineTo(12f * step, 5f * step); lineTo(12f * step, 19f * step)
                    lineTo(7f * step, 15f * step); lineTo(3f * step, 15f * step); close()
                }, color, style = Stroke(1.6f * step))
                if (mark == Mark.Muted) {
                    line(16f, 9f, 21f, 15f); line(21f, 9f, 16f, 15f)
                } else {
                    drawArc(color, -55f, 110f, false, point(6f, 5f), Size(14f * step, 14f * step),
                        style = Stroke(1.5f * step, cap = StrokeCap.Round))
                    drawArc(color, -50f, 100f, false, point(9f, 8f), Size(8f * step, 8f * step),
                        style = Stroke(1.5f * step, cap = StrokeCap.Round))
                }
            }
        }
    }
}

@Composable
internal fun RoundAction(mark: Mark, name: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick, modifier.size(48.dp).semantics { contentDescription = name }) {
        Box(Modifier.size(41.dp).background(Ink.copy(alpha = .7f), CircleShape)
            .border(1.dp, Edge, CircleShape), contentAlignment = Alignment.Center) { Glyph(mark, size = 20.dp) }
    }
}

@Composable
internal fun Action(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Mark = Mark.Play,
    bright: Boolean = true
) {
    Button(onClick, modifier, shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = if (bright) Lime else Edge,
            contentColor = if (bright) Ink else Paper)) {
        Glyph(icon, if (bright) Ink else Paper, 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(label, fontWeight = FontWeight.Bold)
    }
}

/** Downloads show artwork once, keeps it in the app's cache folder, and holds recent images in memory. */
private object ArtCache {
    private val memory = android.util.LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(40)

    fun cached(url: String?) = url?.let(memory::get)

    suspend fun load(context: android.content.Context, url: String): androidx.compose.ui.graphics.ImageBitmap? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            memory.get(url)?.let { return@withContext it }
            val name = java.security.MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
                .joinToString("") { "%02x".format(it) }
            val file = java.io.File(context.cacheDir, "art/$name")
            val bytes = if (file.isFile) file.readBytes() else {
                val response = org.jsoup.Jsoup.connect(url).userAgent(CatalogSource.USER_AGENT).referrer("${CatalogSource.ROOT}/")
                    // Image proxies pick the format from Accept; only ask for formats Android decodes everywhere.
                    .header("Accept", "image/webp,image/jpeg,image/png,image/*;q=0.8")
                    .ignoreContentType(true).maxBodySize(8_000_000).timeout(20_000).execute()
                response.bodyAsBytes().also { file.parentFile?.mkdirs(); file.writeBytes(it) }
            }
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 900) sample *= 2
            val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                ?: run { PlaybackLog.write("Artwork not decodable: $url"); file.delete(); return@withContext null }
            bitmap.asImageBitmap().also { memory.put(url, it) }
        }
}

@Composable
internal fun RemoteImage(
    url: String?, modifier: Modifier = Modifier,
    contentScale: androidx.compose.ui.layout.ContentScale = androidx.compose.ui.layout.ContentScale.Crop,
    alignment: Alignment = Alignment.Center
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val image by androidx.compose.runtime.produceState(ArtCache.cached(url), url) {
        // A slow or failed download (jsoup reports timeouts as UncheckedIOException) just leaves the placeholder.
        if (value == null && url != null) value = try {
            ArtCache.load(context, url)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            PlaybackLog.write("Artwork failed: $url", error)
            null
        }
    }
    val loaded = image
    if (loaded != null) androidx.compose.foundation.Image(loaded, null, modifier, alignment, contentScale)
    else Box(modifier.background(Panel))
}

/** A show's poster ([wide] false) or banner artwork ([wide] true), bundled or downloaded from the site. */
@Composable
internal fun SeriesArt(
    series: Series, wide: Boolean, modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center
) {
    RemoteImage(if (wide) series.backdropUrl ?: series.posterUrl else series.posterUrl ?: series.backdropUrl,
        modifier, alignment = alignment)
}
