package com.bliss.blisschat.ui.event

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import com.bliss.blisschat.data.event.PaintStroke
import com.bliss.blisschat.data.event.PaintTool
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

const val FILL_W = 240
const val FILL_H = 320

/**
 * The paint bucket: renders the picture on a small grid, flood-fills the area around the tap and returns it as spans
 * (pairs of points) that [drawStroke] paints. Null when there is nothing to do (same colour / outside).
 */
fun floodFillSpans(strokes: List<PaintStroke>, nx: Float, ny: Float, color: Int): List<Pair<Float, Float>>? {
    val bmp = ImageBitmap(FILL_W, FILL_H)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, ComposeCanvas(bmp), Size(FILL_W.toFloat(), FILL_H.toFloat())) { drawPicture(strokes) }
    val px = IntArray(FILL_W * FILL_H)
    bmp.readPixels(px)
    val sx = (nx * FILL_W).toInt().coerceIn(0, FILL_W - 1)
    val sy = (ny * FILL_H).toInt().coerceIn(0, FILL_H - 1)
    val target = px[sy * FILL_W + sx]
    if (target == color) return null
    fun near(c: Int): Boolean {
        val dr = ((c shr 16) and 255) - ((target shr 16) and 255)
        val dg = ((c shr 8) and 255) - ((target shr 8) and 255)
        val db = (c and 255) - (target and 255)
        return dr * dr + dg * dg + db * db < 60 * 60
    }
    val seen = BooleanArray(FILL_W * FILL_H)
    val out = ArrayList<Pair<Float, Float>>()
    val stack = ArrayDeque<Int>()
    stack.addLast(sy * FILL_W + sx)
    var spans = 0
    while (stack.isNotEmpty() && spans < 6000) {
        val start = stack.removeLast()
        val y = start / FILL_W
        val x = start % FILL_W
        if (seen[start] || !near(px[start])) continue
        var l = x
        while (l > 0 && !seen[y * FILL_W + l - 1] && near(px[y * FILL_W + l - 1])) l--
        var r = x
        while (r < FILL_W - 1 && !seen[y * FILL_W + r + 1] && near(px[y * FILL_W + r + 1])) r++
        for (i in l..r) seen[y * FILL_W + i] = true
        out.add(l.toFloat() / FILL_W to y.toFloat() / FILL_H)
        out.add((r.toFloat()) / FILL_W to y.toFloat() / FILL_H)
        spans++
        for (ny2 in intArrayOf(y - 1, y + 1)) {
            if (ny2 < 0 || ny2 >= FILL_H) continue
            var i = l
            while (i <= r) {
                val k = ny2 * FILL_W + i
                if (!seen[k] && near(px[k])) {
                    stack.addLast(k)
                    while (i <= r && !seen[ny2 * FILL_W + i] && near(px[ny2 * FILL_W + i])) i++
                } else i++
            }
        }
    }
    return out.takeIf { it.isNotEmpty() }
}

/** Draws a whole picture (white sheet + strokes) into a canvas of any size: the strokes keep their relative positions. */
fun DrawScope.drawPicture(strokes: List<PaintStroke>, live: PaintStroke? = null) {
    drawRect(Color.White)
    strokes.forEach { drawStroke(it) }
    live?.let { drawStroke(it) }
}

private fun DrawScope.drawStroke(s: PaintStroke) {
    val w = size.width
    val h = size.height
    val color = Color(s.color)
    val sw = (s.width * w).coerceAtLeast(1f)
    fun pt(i: Int) = Offset(s.pts[i].first * w, s.pts[i].second * h)
    when (s.tool) {
        PaintTool.FILL -> {
            if (s.pts.isEmpty()) drawRect(color)   // the old "fill everything"
            else {
                // spans of a flood fill: pairs of points (x0, y), (x1, y) on the FILL_W x FILL_H grid
                val cw = w / FILL_W
                val ch = h / FILL_H
                var i = 0
                while (i + 1 < s.pts.size) {
                    val a = s.pts[i]; val b = s.pts[i + 1]
                    drawRect(color, Offset(a.first * w, a.second * h), Size((b.first - a.first) * w + cw * 0.6f, ch * 1.15f))
                    i += 2
                }
            }
        }
        PaintTool.BRUSH -> when {
            s.pts.isEmpty() -> Unit
            s.pts.size == 1 -> drawCircle(color, sw / 2f, pt(0))
            else -> {
                val path = Path().apply { moveTo(pt(0).x, pt(0).y); for (i in 1 until s.pts.size) lineTo(pt(i).x, pt(i).y) }
                drawPath(path, color, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        PaintTool.LINE -> if (s.pts.size >= 2) drawLine(color, pt(0), pt(1), sw, StrokeCap.Round)
        PaintTool.RECT -> if (s.pts.size >= 2) {
            val a = pt(0); val b = pt(1)
            drawRect(color, Offset(min(a.x, b.x), min(a.y, b.y)), Size(abs(a.x - b.x), abs(a.y - b.y)), style = Stroke(width = sw, join = StrokeJoin.Round))
        }
        PaintTool.OVAL -> if (s.pts.size >= 2) {
            val a = pt(0); val b = pt(1)
            drawOval(color, Offset(min(a.x, b.x), min(a.y, b.y)), Size(abs(a.x - b.x), abs(a.y - b.y)), style = Stroke(width = sw))
        }
    }
}

/** A picture to look at (no touches). */
@Composable
fun PaintView(strokes: List<PaintStroke>, modifier: Modifier = Modifier) {
    Canvas(modifier) { drawPicture(strokes) }
}

/**
 * The drawing board. [strokes] is the list the user edits (the owner keeps it, so undo / clear work from outside).
 * [tool], [color] and [width] (a fraction of the picture's width) describe the next stroke.
 */
@Composable
fun PaintBoard(strokes: SnapshotStateList<PaintStroke>, tool: Int, color: Int, width: Float, enabled: Boolean, modifier: Modifier = Modifier) {
    val live = remember { mutableStateListOf<Pair<Float, Float>>() }
    val liveStroke = if (live.isNotEmpty() && tool != PaintTool.FILL) PaintStroke(tool, color, width, live.toList()) else null
    Canvas(
        modifier
            .pointerInput(tool, color, width, enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onTap = { o ->
                    when (tool) {
                        PaintTool.FILL -> floodFillSpans(strokes.toList(), o.x / size.width, o.y / size.height, color)?.let { strokes.add(PaintStroke(PaintTool.FILL, color, 0f, it)) }
                        PaintTool.BRUSH -> strokes.add(PaintStroke(PaintTool.BRUSH, color, width, listOf(o.x / size.width to o.y / size.height)))
                        else -> Unit
                    }
                })
            }
            .pointerInput(tool, color, width, enabled) {
                if (!enabled || tool == PaintTool.FILL) return@pointerInput
                detectDragGestures(
                    onDragStart = { o -> live.clear(); live.add(o.x / size.width to o.y / size.height) },
                    onDrag = { change, _ ->
                        change.consume()
                        val p = change.position.x / size.width to change.position.y / size.height
                        if (tool == PaintTool.BRUSH) {
                            val last = live.lastOrNull()
                            // points closer than this add nothing to the picture but weight to the stored text
                            if (last == null || hypot(p.first - last.first, p.second - last.second) > 0.003f) live.add(p.first.coerceIn(0f, 1f) to p.second.coerceIn(0f, 1f))
                        } else {
                            val first = live.firstOrNull() ?: p
                            live.clear(); live.add(first); live.add(p.first.coerceIn(0f, 1f) to p.second.coerceIn(0f, 1f))
                        }
                    },
                    onDragEnd = { if (live.isNotEmpty()) strokes.add(PaintStroke(tool, color, width, live.toList())); live.clear() },
                    onDragCancel = { live.clear() }
                )
            }
    ) { drawPicture(strokes, liveStroke) }
}
