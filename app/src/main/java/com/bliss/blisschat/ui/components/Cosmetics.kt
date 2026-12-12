package com.bliss.blisschat.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bliss.blisschat.data.economy.Shop
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A nickname in the style the user bought (colour / rainbow), followed by the verified, support and "видодел" badges. */
@Composable
fun StyledName(
    name: String, nick: String, maker: Boolean, modifier: Modifier = Modifier,
    verified: Boolean = false, support: Boolean = false,
    style: TextStyle = MaterialTheme.typography.titleMedium, color: Color = Color.Unspecified, badgeSize: Dp = 18.dp
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val fixed = Shop.nickColor(nick)
        if (nick == Shop.RAINBOW) {
            val t by rememberInfiniteTransition(label = "rainbow").animateFloat(0f, 1f, infiniteRepeatable(tween(3500, easing = LinearEasing), RepeatMode.Restart), label = "r")
            val shift = t * 400f
            val brush = Brush.linearGradient(
                listOf(Color(0xFFFF4D5E), Color(0xFFFFC83D), Color(0xFF3DDC84), Color(0xFF22D3EE), Color(0xFFA77BFF), Color(0xFFFF4D5E)),
                start = Offset(shift, 0f), end = Offset(shift + 400f, 0f), tileMode = TileMode.Repeated
            )
            Text(name, style = style.copy(brush = brush), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        } else {
            Text(name, style = style, color = fixed ?: color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        }
        if (verified) { Spacer(Modifier.width(4.dp)); VerifiedBadge(badgeSize) }
        if (support) { Spacer(Modifier.width(3.dp)); SupportBadge(badgeSize) }
        if (maker) { Spacer(Modifier.width(5.dp)); MakerBadge() }
    }
}

/** The "видодел" badge of Premium owners. */
@Composable
fun MakerBadge() {
    Box(
        Modifier.background(Brush.horizontalGradient(listOf(Color(0xFFFF8A00), Color(0xFFFF2D87))), CircleShape).padding(horizontal = 7.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center
    ) { Text("▶ видодел", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
}

/** A banner bought in the shop: a photo, or a video of at most 10 seconds that plays muted in a loop. */
@Composable
fun BannerView(url: String, type: String, thumb: String, modifier: Modifier = Modifier) {
    if (type == "video") com.bliss.blisschat.ui.feed.ClipPlayer(url, thumb, prepare = true, play = true, modifier = modifier, crop = true, muted = true)
    else coil.compose.AsyncImage(model = url, contentDescription = null, modifier = modifier, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
}
