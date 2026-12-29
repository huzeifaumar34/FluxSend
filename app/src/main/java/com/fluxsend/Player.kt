package com.fluxsend

import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

private val videoTypes = setOf("mp4", "mkv", "webm", "3gp", "avi", "mov", "ts")
private val audioTypes = setOf("mp3", "m4a", "ogg", "wav", "aac", "flac", "opus", "amr", "mid")

private fun extension(item: Item) = item.name.substringAfterLast('.', "").lowercase()
fun playable(item: Item) = item.size > 0 && extension(item).let { it in videoTypes || it in audioTypes }

private fun clock(ms: Int) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

@Composable
fun Player(item: Item, onClose: () -> Unit) {
    val audio = extension(item) in audioTypes
    var view by remember { mutableStateOf<VideoView?>(null) }
    var position by remember { mutableIntStateOf(0) }
    var duration by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    BackHandler(onBack = onClose)
    LaunchedEffect(view) {
        while (true) {
            view?.let { position = it.currentPosition; playing = it.isPlaying }
            delay(300)
        }
    }
    DisposableEffect(Unit) { onDispose { view?.stopPlayback() } }
    Column(Modifier.fillMaxSize().background(Night).pointerInput(Unit) { detectTapGestures { } }
        .safeDrawingPadding().padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Text(item.name, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            AndroidView({ context ->
                VideoView(context).apply {
                    setOnPreparedListener { duration = it.duration; start() }
                    setOnCompletionListener { playing = false }
                    setOnErrorListener { _, _, _ -> failed = true; true }
                    setVideoURI(item.uri)
                    view = this
                }
            })
            if (audio) Box(Modifier.fillMaxSize().background(Night), Alignment.Center) {
                IconBadge(R.drawable.ic_music, Amber, 180.dp)
            }
            if (failed) Text("Este celular não consegue reproduzir o arquivo", color = Pink, textAlign = TextAlign.Center)
        }
        Slider(dragging ?: if (duration > 0) position.toFloat() / duration else 0f,
            { dragging = it },
            onValueChangeFinished = {
                dragging?.let { view?.seekTo((it * duration).toInt()) }
                dragging = null
            })
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(clock(position), color = Color.LightGray)
            Text(clock(duration), color = Color.LightGray)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton({ view?.let { it.seekTo(maxOf(it.currentPosition - 10_000, 0)) } }) { Text("-10 s") }
            Button({ view?.let { if (it.isPlaying) it.pause() else it.start(); playing = it.isPlaying } }) {
                Text(if (playing) "Pausar" else "Tocar")
            }
            OutlinedButton({ view?.let { it.seekTo(it.currentPosition + 10_000) } }) { Text("+10 s") }
        }
        TextButton(onClose) { Text("Fechar") }
    }
}
