package com.fluxsend

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

val Night = Color(0xFF070B1F)
val Panel = Color(0xFF121940)
val Cyan = Color(0xFF00E5FF)
val Magenta = Color(0xFFD04BFF)
val Lime = Color(0xFF5CFFB0)
val Amber = Color(0xFFFFB84D)
val Pink = Color(0xFFFF5C93)

private val glyphs = listOf(R.drawable.ic_bolt, R.drawable.ic_rocket, R.drawable.ic_star,
    R.drawable.ic_moon, R.drawable.ic_crown, R.drawable.ic_heart)
private val pairs = listOf(Cyan to Color(0xFF2A5BFF), Magenta to Color(0xFF5B2AFF), Amber to Pink, Lime to Color(0xFF0091A8))
const val AVATARS = 12

@Composable
fun Avatar(id: String, size: Dp, modifier: Modifier = Modifier) {
    val i = (id.toIntOrNull() ?: 0).coerceIn(0, AVATARS - 1)
    val (a, b) = pairs[(i + i / 6) % 4]
    Box(modifier.size(size).background(Brush.linearGradient(listOf(a, b)), CircleShape), Alignment.Center) {
        Icon(painterResource(glyphs[i % 6]), null, Modifier.size(size * 0.55f), tint = Color.White)
    }
}

@Composable
fun IconBadge(icon: Int, color: Color, size: Dp = 56.dp) =
    Box(Modifier.size(size).background(color.copy(alpha = 0.18f), RoundedCornerShape(18.dp)), Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(size * 0.5f), tint = color)
    }

@Composable
fun BigCard(title: String, detail: String, icon: Int, colors: List<Color>, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Column(modifier.height(168.dp).background(Brush.linearGradient(colors), shape)
        .border(1.dp, Color.White.copy(alpha = 0.35f), shape).clickable(onClick = onClick).padding(18.dp)) {
        Icon(painterResource(icon), null, Modifier.size(48.dp), tint = Color.White)
        Spacer(Modifier.weight(1f))
        Text(title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
        Text(detail, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
    }
}

@Composable
fun RowCard(icon: Int, color: Color, title: String, detail: String, action: String? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(Modifier.fillMaxWidth().background(Panel, shape).border(1.dp, color.copy(alpha = 0.5f), shape)
        .clickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, color)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(detail, color = Color.LightGray, fontSize = 13.sp)
        }
        action?.let { Text(it, color = color, fontWeight = FontWeight.Bold) }
    }
}
