package com.bliss.blisschat.ui.event

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.Dp
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import com.bliss.blisschat.R

private class Flake(val x: Float, val speed: Float, val size: Float, val phase: Float, val sway: Float, val alpha: Float, val offset: Float)

/** Snow falling from the top to the bottom over the whole app. It never takes touches. */
@Composable
fun SnowOverlay(count: Int = 70) {
    val flakes = remember {
        val r = Random(7)
        List(count) {
            Flake(
                x = r.nextFloat(), speed = 0.05f + r.nextFloat() * 0.09f, size = 1.4f + r.nextFloat() * 3.4f,
                phase = r.nextFloat() * (2 * PI).toFloat(), sway = 0.01f + r.nextFloat() * 0.025f,
                alpha = 0.55f + r.nextFloat() * 0.45f, offset = r.nextFloat()
            )
        }
    }
    var t by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = androidx.compose.runtime.withFrameNanos { it }
        while (true) androidx.compose.runtime.withFrameNanos { t = it - start }
    }
    Canvas(Modifier.fillMaxSize()) {
        val sec = t / 1_000_000_000f
        flakes.forEach { f ->
            val y = (((f.offset + sec * f.speed) % 1f) * (size.height + 20f)) - 10f
            val x = (f.x + sin(sec * 0.9f + f.phase) * f.sway) * size.width
            val r = f.size * density / 2.2f
            drawCircle(Color.White.copy(alpha = f.alpha * 0.28f), r * 1.9f, Offset(x, y))
            drawCircle(Color.White.copy(alpha = f.alpha), r, Offset(x, y))
        }
    }
}

/** The garland of the event: hangs from the very top of a screen (under the status bar) and twinkles slightly. */
@Composable
fun GarlandBar(modifier: Modifier = Modifier) {
    var t by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) androidx.compose.runtime.withFrameNanos { t = it } }
    val a = 0.88f + 0.12f * sin(t / 1_000_000_000f * 2.4f)
    Image(
        painter = painterResource(R.drawable.ev_garland), contentDescription = null,
        contentScale = ContentScale.FillWidth, modifier = modifier.fillMaxWidth().alpha(a)
    )
}

/**
 * The frame image has a transparent hole of about 65.5 % of its width in the middle (a bit below the centre).
 * Draws it around an avatar of [size]; call it inside a Box of exactly the avatar's size.
 */
@Composable
fun AvatarFrameOverlay(size: Dp, modifier: Modifier = Modifier) {
    val full = size / 0.655f
    Image(
        painter = painterResource(R.drawable.ev_frame), contentDescription = null, contentScale = ContentScale.FillBounds,
        modifier = modifier
            .wrapContentUnbounded()
            .requiredSizeOf(full)
            .offsetOf(full, size)
    )
}

private fun Modifier.wrapContentUnbounded(): Modifier = this.then(Modifier.wrapContentSize(androidx.compose.ui.Alignment.Center, unbounded = true))
private fun Modifier.requiredSizeOf(full: Dp): Modifier = this.then(Modifier.requiredSize(full))
// frame centre of the hole is at (0.504, 0.537) of the image: shift so that it matches the centre of the avatar
private fun Modifier.offsetOf(full: Dp, avatar: Dp): Modifier = this.then(Modifier.offset(x = full * (0.5f - 0.504f), y = full * (0.5f - 0.537f)))

/** Premium bubble: a snow cap along the top edge and candy canes on two corners, drawn over the bubble. */
@Composable
fun Modifier.snowyBubble(): Modifier {
    val candy = androidx.compose.ui.graphics.ImageBitmap.imageResource(R.drawable.ev_candy)
    return this.drawWithContent {
        drawContent()
        val d = density
        // snow cap: overlapping white blobs sitting on the top edge
        var x = 14f * d
        var i = 0
        while (x < size.width - 10f * d) {
            val r = (4f + (i * 7 % 5)) * d
            drawCircle(Color.White, r, Offset(x, 0.5f * d))
            drawCircle(Color(0xFFCFE6F7), r, Offset(x, 0.5f * d), style = androidx.compose.ui.graphics.drawscope.Stroke(0.8f * d))
            x += 9f * d; i++
        }
        drawRect(Color.White, Offset(12f * d, -1f * d), androidx.compose.ui.geometry.Size((size.width - 24f * d).coerceAtLeast(0f), 3f * d))
        // candy canes
        val cs = (26f * d).toInt()
        rotate(30f, Offset(size.width - 8f * d, 6f * d)) {
            drawImage(candy, dstOffset = androidx.compose.ui.unit.IntOffset((size.width - 8f * d - cs / 2).toInt(), (6f * d - cs / 2).toInt()), dstSize = androidx.compose.ui.unit.IntSize(cs, cs))
        }
        rotate(-150f, Offset(8f * d, size.height - 6f * d)) {
            drawImage(candy, dstOffset = androidx.compose.ui.unit.IntOffset((8f * d - cs / 2).toInt(), (size.height - 6f * d - cs / 2).toInt()), dstSize = androidx.compose.ui.unit.IntSize(cs, cs))
        }
    }
}

/** Garland hanging over the top bar of a screen; put it as a child of the screen's root Box. */
@Composable
fun androidx.compose.foundation.layout.BoxScope.GarlandTop(show: Boolean) {
    if (show) GarlandBar(
        Modifier.align(androidx.compose.ui.Alignment.TopStart)
            .androidx_statusBars()
            .offset(y = (-8).dp)
            .zIndex(10f)
    )
}

private fun Modifier.androidx_statusBars(): Modifier = this.then(Modifier.statusBarsPadding())
