package com.fluxsend

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.text.format.Formatter
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class Item(val uri: Uri, val name: String, val size: Long, val thumb: (() -> Bitmap?)? = null)

private val tabs = listOf("Arquivos", "Vídeos", "Apps", "Fotos", "Músicas")
private val filters = listOf("Pastas", "Documentos", "Compactados", "Grandes")

private fun media(c: Context, base: Uri, thumbs: Boolean, keep: (String, Long) -> Boolean = { _, _ -> true }): List<Item> {
    val out = mutableListOf<Item>()
    c.contentResolver.query(base, arrayOf("_id", "_display_name", "_size"), null, null, "date_modified DESC")?.use {
        while (it.moveToNext()) {
            val name = it.getString(1) ?: continue
            val size = it.getLong(2)
            if (size <= 0 || !keep(name, size)) continue
            val uri = ContentUris.withAppendedId(base, it.getLong(0))
            out += Item(uri, name, size, if (thumbs) ({ c.contentResolver.loadThumbnail(uri, Size(240, 240), null) }) else null)
        }
    }
    return out
}

// Só apps de um único APK: os divididos não instalam apenas com o APK base
private fun apps(c: Context): List<Item> {
    val pm = c.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0).map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }.filter { it.splitSourceDirs.isNullOrEmpty() }
        .map { info ->
            val apk = File(info.sourceDir)
            Item(Uri.fromFile(apk), "${info.loadLabel(pm)}.apk", apk.length()) {
                val icon = info.loadIcon(pm)
                Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888).also {
                    icon.setBounds(0, 0, 144, 144)
                    icon.draw(android.graphics.Canvas(it))
                }
            }
        }.sortedBy { it.name.lowercase() }
}

private fun load(c: Context, tab: Int, filter: Int, folder: File): List<Item> {
    val all = MediaStore.Files.getContentUri("external")
    fun ext(vararg e: String) = media(c, all, false) { n, _ -> n.substringAfterLast('.').lowercase() in e }
    return when (tab) {
        1 -> media(c, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
        2 -> apps(c)
        3 -> media(c, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
        4 -> media(c, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true)
        else -> when (filter) {
            1 -> ext("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt")
            2 -> ext("zip", "rar", "7z", "iso", "apk")
            3 -> media(c, all, false) { _, s -> s > 50_000_000 }
            else -> folder.listFiles().orEmpty()
                .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                .map { Item(Uri.fromFile(it), it.name, if (it.isDirectory) -1 else it.length()) }
        }
    }
}

@Composable
fun Picker(start: Int, onBack: () -> Unit, onNext: (List<Item>) -> Unit) {
    val context = LocalContext.current
    val root = remember { Environment.getExternalStorageDirectory() }
    var tab by remember { mutableIntStateOf(start) }
    var filter by remember { mutableIntStateOf(0) }
    var folder by remember { mutableStateOf(root) }
    val chosen = remember { mutableStateMapOf<Uri, Item>() }
    val loaded by produceState<List<Item>?>(null, tab, filter, folder) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { load(context, tab, filter, folder) }.getOrDefault(emptyList()) }
    }
    val browsing = tab == 0 && filter == 0
    BackHandler { if (browsing && folder != root) folder = folder.parentFile ?: root else onBack() }

    Column(Modifier.fillMaxSize().background(Color(0xFF070B1F)).safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onBack) { Text("Voltar", color = Color(0xFF00E5FF)) }
            Text("Selecionar arquivos", color = Color.White, fontSize = 20.sp)
        }
        ScrollableTabRow(tab, containerColor = Panel, contentColor = Cyan, edgePadding = 0.dp) {
            tabs.forEachIndexed { i, name -> Tab(tab == i, { tab = i }, text = { Text(name, color = Color.White) }) }
        }
        if (tab == 0) Row(Modifier.horizontalScroll(rememberScrollState())) {
            filters.forEachIndexed { i, name ->
                TextButton({ filter = i }) { Text(name, color = if (filter == i) Color(0xFFD04BFF) else Color.Gray) }
            }
        }
        val grid = tab in 1..3
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val list = loaded
            if (list == null) CircularProgressIndicator()
            else if (list.isEmpty()) Text("Nada por aqui", color = Color.Gray)
            else key(tab, filter, folder) {
                LazyVerticalGrid(GridCells.Fixed(if (grid) 3 else 1), Modifier.fillMaxSize()) {
                    items(list) { item ->
                        val marked = item.uri in chosen
                        val click = Modifier.clickable {
                            if (item.size < 0) folder = File(item.uri.path!!)
                            else if (marked) chosen.remove(item.uri)
                            else if (item.size > 0 && chosen.size < 1000) chosen[item.uri] = item
                        }.background(if (marked) Color(0x5500E5FF) else Color.Transparent).padding(8.dp)
                        val info = if (item.size < 0) "Pasta" else Formatter.formatShortFileSize(context, item.size)
                        if (grid) Column(click, horizontalAlignment = Alignment.CenterHorizontally) {
                            Thumb(item, Modifier.size(96.dp))
                            Text(item.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(info, color = Color.Gray, fontSize = 12.sp)
                        } else Row(click, verticalAlignment = Alignment.CenterVertically) {
                            Thumb(item, Modifier.size(48.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(item.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(info, color = Color.Gray, fontSize = 12.sp)
                            }
                            if (item.size >= 0) Checkbox(marked, null)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(Color(0xFF10163A)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${chosen.size} selecionado(s)", Modifier.weight(1f), color = Color.White)
            Button({ onNext(chosen.values.toList()) }, enabled = chosen.isNotEmpty()) { Text("Avançar") }
        }
    }
}

@Composable
private fun Thumb(item: Item, modifier: Modifier) {
    val image by produceState<Bitmap?>(null, item.uri) {
        value = withContext(Dispatchers.IO) { runCatching { item.thumb?.invoke() }.getOrNull() }
    }
    val bitmap = image
    if (bitmap != null) Image(bitmap.asImageBitmap(), null, modifier.clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Crop)
    else Box(modifier.clip(RoundedCornerShape(16.dp)).background(Panel), contentAlignment = Alignment.Center) {
        val name = item.name.lowercase()
        val (icon, color) = when {
            item.size < 0 -> R.drawable.ic_folder to Amber
            name.substringAfterLast('.') in listOf("mp4", "mkv", "avi", "webm") -> R.drawable.ic_video to Magenta
            name.substringAfterLast('.') in listOf("mp3", "m4a", "ogg", "wav") -> R.drawable.ic_music to Pink
            else -> R.drawable.ic_file to Cyan
        }
        Icon(painterResource(icon), null, Modifier.size(32.dp), tint = color)
    }
}
