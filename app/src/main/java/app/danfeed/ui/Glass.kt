package app.danfeed.ui

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

// Frosted glass: what scrolls behind a bar is drawn a second time inside the bar, blurred.

/** Holds a copy of what is behind the bars. Null where the bars are plain: with the floating dock, and before Android 12, which can't blur. */
@Composable fun rememberBehind(bars: Boolean): GraphicsLayer? = if (bars && Build.VERSION.SDK_INT >= 31) rememberGraphicsLayer() else null
fun Modifier.behindGlass(copy: GraphicsLayer?) = if (copy == null) this else drawWithContent {
    copy.record { this@drawWithContent.drawContent() }
    drawLayer(copy)
}
/** Fills the top [height] with the blurred copy, of which [top] is the first line behind this bar. [moved] is read so that it's redrawn with every scroll. */
@Composable fun Modifier.glass(copy: GraphicsLayer?, look: Look, moved: () -> Int, height: (Float) -> Float = { it }, top: (Float) -> Float = { 0f }): Modifier {
    val blurred = rememberGraphicsLayer()
    return graphicsLayer {}.drawBehind {
        moved()
        val h = height(size.height)
        if (h < 1f) return@drawBehind
        if (copy != null) {
            val soft = 26.dp.toPx(); val y = top(size.height)
            blurred.renderEffect = BlurEffect(soft, soft, TileMode.Clamp)
            blurred.clip = true
            blurred.record(size = IntSize(size.width.toInt(), h.toInt())) { drawRect(look.bg); translate(top = -y) { drawLayer(copy) } }
            drawLayer(blurred)
        }
        drawRect(look.bg.copy(alpha = if (copy != null) .72f else .97f), size = Size(size.width, h))
    }
}
