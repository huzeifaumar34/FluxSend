package com.fluxsend

import android.app.ActivityManager
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.*
import kotlin.random.Random

/** Avança continuamente; [rate] muda o ritmo sem dar saltos. */
@Composable
private fun rememberClock(rate: Float = 1f): State<Float> {
    val current by rememberUpdatedState(rate)
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos {
            time.floatValue += (it - last) / 1e9f * current
            last = it
        }
    }
    return time
}

/** Aparelhos fracos desenham menos partículas. */
@Composable
private fun particles(normal: Int): Int {
    val context = LocalContext.current
    val weak = remember { context.getSystemService(ActivityManager::class.java).isLowRamDevice }
    return if (weak) normal / 3 else normal
}

@Composable
fun Starfield(modifier: Modifier = Modifier) {
    val time = rememberClock()
    val count = particles(36)
    val stars = remember(count) { List(count) { floatArrayOf(Random.nextFloat(), Random.nextFloat(), Random.nextFloat()) } }
    Canvas(modifier) {
        val t = time.value
        stars.forEachIndexed { i, (x, y, z) ->
            val py = ((y - t * (0.008f + z * 0.025f)) % 1f + 1f) % 1f
            val alpha = 0.15f + 0.35f * z * (0.6f + 0.4f * sin(t * 2f + i))
            drawCircle(if (i % 3 == 0) Magenta else Cyan, (1f + z * 2f).dp.toPx(),
                Offset(x * size.width, py * size.height), alpha)
        }
    }
}

/** Orbe que respira: os botões de Enviar e Receber. */
@Composable
fun Orb(title: String, detail: String, icon: Int, colors: List<Color>, phase: Int, onClick: () -> Unit) {
    val breath by rememberInfiniteTransition(label = "orbe").animateFloat(0f, 1f,
        infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse,
            StartOffset(phase)), label = "orbe")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(152.dp), Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2
                drawCircle(Brush.radialGradient(listOf(colors[0].copy(alpha = 0.55f), Color.Transparent), radius = r),
                    r, alpha = 0.5f + 0.5f * breath)
                drawCircle(colors[0], r * (0.76f + 0.1f * breath), style = Stroke(1.5.dp.toPx()), alpha = 0.8f - 0.6f * breath)
            }
            Box(Modifier.size(108.dp).scale(0.96f + 0.06f * breath).clip(CircleShape)
                .background(Brush.linearGradient(colors)).clickable(onClick = onClick), Alignment.Center) {
                Icon(painterResource(icon), title, Modifier.size(48.dp), tint = Color.White)
            }
        }
        Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
        Text(detail, color = Color.LightGray, fontSize = 13.sp)
    }
}

/** Anéis pulsando atrás do conteúdo (QR e conexão). O conteúdo fica parado. */
@Composable
fun Rings(size: Dp, content: @Composable () -> Unit) {
    val time = rememberClock()
    Box(Modifier.size(size), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val max = this.size.minDimension / 2
            repeat(3) {
                val p = (time.value * 0.35f + it / 3f) % 1f
                drawCircle(if (it % 2 == 0) Cyan else Magenta, max * (0.55f + 0.45f * p),
                    style = Stroke(2.dp.toPx()), alpha = 1f - p)
            }
        }
        content()
    }
}

/** Feixe entre os dois aparelhos; as partículas correm no ritmo dos MB/s reais. */
@Composable
fun Beam(speed: Float, modifier: Modifier = Modifier) {
    val time = rememberClock(0.15f + (speed / 40f).coerceAtMost(1.6f))
    val count = particles(30)
    val dots = remember(count) { List(count) { floatArrayOf(Random.nextFloat(), Random.nextFloat() - 0.5f, Random.nextFloat()) } }
    Canvas(modifier.fillMaxWidth().height(72.dp)) {
        val y = size.height / 2
        val a = 22.dp.toPx()
        val b = size.width - a
        drawLine(Brush.horizontalGradient(listOf(Cyan, Magenta)), Offset(a, y), Offset(b, y), 4.dp.toPx(), alpha = 0.35f)
        dots.forEach { (start, spread, z) ->
            val p = (start + time.value * (0.6f + z * 0.6f)) % 1f
            val wave = sin(p * PI.toFloat())
            drawCircle(lerp(Cyan, Magenta, p), (1.5f + z * 2.5f).dp.toPx(),
                Offset(a + (b - a) * p, y + spread * wave * size.height * 0.8f), alpha = 0.35f + 0.65f * wave)
        }
        listOf(a to Cyan, b to Magenta).forEach { (x, c) ->
            drawCircle(c, 18.dp.toPx(), Offset(x, y), alpha = 0.25f)
            drawCircle(c, 10.dp.toPx(), Offset(x, y))
        }
    }
}

@Composable
fun Speedometer(fraction: Float, speed: Float) {
    val f by animateFloatAsState(fraction, tween(250), label = "progresso")
    Box(Modifier.size(248.dp), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 18.dp.toPx()
            val area = Size(size.width - w, size.height - w)
            val corner = Offset(w / 2, w / 2)
            drawArc(Panel, 135f, 270f, false, corner, area, style = Stroke(w, cap = StrokeCap.Round))
            drawArc(Brush.sweepGradient(listOf(Magenta, Cyan, Magenta)), 135f, 270f * f.coerceIn(0f, 1f),
                false, corner, area, style = Stroke(w, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("%.1f".format(speed), color = Cyan, fontSize = 52.sp, fontWeight = FontWeight.Black)
            Text("MB/s", color = Color.LightGray)
            Text("${(f * 100).toInt()}%", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** Resultado: explosão de brilho quando dá certo. */
@Composable
fun Burst(ok: Boolean) {
    val play = remember { Animatable(0f) }
    LaunchedEffect(Unit) { play.animateTo(1f, tween(1100, easing = LinearOutSlowInEasing)) }
    val count = particles(60)
    val sparks = remember(count) { List(count) { Random.nextFloat() * 6.283f to (0.45f + Random.nextFloat() * 0.55f) } }
    val color = if (ok) Lime else Pink
    Box(Modifier.size(240.dp), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val p = play.value
            val r = size.minDimension / 2
            drawCircle(color, r * 0.45f, alpha = 0.18f)
            if (ok) sparks.forEachIndexed { i, (angle, reach) ->
                val d = r * (0.3f + 0.7f * reach * p)
                drawCircle(listOf(Cyan, Magenta, Lime, Amber)[i % 4], (4.dp.toPx()) * (1f - p * 0.6f),
                    center + Offset(cos(angle) * d, sin(angle) * d), alpha = 1f - p * p)
            }
        }
        Box(Modifier.size(100.dp).scale(0.5f + 0.5f * play.value).clip(CircleShape).background(color), Alignment.Center) {
            if (ok) Icon(painterResource(R.drawable.ic_check), "Concluído", Modifier.size(58.dp), tint = Night)
            else Text("!", color = Night, fontSize = 60.sp, fontWeight = FontWeight.Black)
        }
    }
}
