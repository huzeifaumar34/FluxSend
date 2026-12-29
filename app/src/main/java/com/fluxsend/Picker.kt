package com.fluxsend

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.text.format.Formatter
import android.util.LruCache
import android.util.Size
import androidx.compose.animation.core.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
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

class Item(val uri: Uri, val name: String, val size: Long, val thumb: (() -> Bitmap?)? = null, val stamp: Long = 0,
    val parts: List<String> = emptyList()) // APKs de um app dividido

private val tabs = listOf("Arquivos", "Vídeos", "Apps", "Fotos", "Músicas")
private val filters = listOf("Pastas", "Documentos", "Compactados", "Grandes")

private fun media(c: Context, base: Uri, thumbs: Boolean, keep: (String, Long) -> Boolean = { _, _ -> true }): List<Item> {
    val out = mutableListOf<Item>()
    c.contentResolver.query(base, arrayOf("_id", "_display_name", "_size", "date_modified"), null, null, "date_modified DESC")?.use {
        while (it.moveToNext()) {
            val name = it.getString(1) ?: continue
            val size = it.getLong(2)
            if (size <= 0 || !keep(name, size)) continue
            val uri = ContentUris.withAppendedId(base, it.getLong(0))
            out += Item(uri, name, size, if (thumbs) ({ c.contentResolver.loadThumbnail(uri, Size(240, 240), null) }) else null,
                it.getLong(3))
        }
    }
    return out
}

// Apps divididos vão com todos os seus APKs
private fun apps(c: Context): List<Item> {
    val pm = c.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0).map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .map { info ->
            val apk = File(info.sourceDir)
            val splits = info.splitSourceDirs.orEmpty().toList()
            val parts = if (splits.isEmpty()) emptyList() else listOf(info.sourceDir) + splits
            Item(Uri.fromFile(apk), "${info.loadLabel(pm)}.apk",
                if (parts.isEmpty()) apk.length() else parts.sumOf { File(it).length() },
                stamp = apk.lastModified() / 1000, parts = parts, thumb = {
                val icon = info.loadIcon(pm)
                Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888).also {
                    icon.setBounds(0, 0, 144, 144)
                    icon.draw(android.graphics.Canvas(it))
                }
            })
        }.sortedByDescending { it.stamp }
}

private fun load(c: Context, tab: Int, filter: Int, folder: File, hidden: Boolean): List<Item> {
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
                .filter { hidden || !it.name.startsWith(".") }
                .sortedWith(compareBy<File> { !it.isDirectory }.thenByDescending { it.lastModified() })
                .map { Item(Uri.fromFile(it), it.name, if (it.isDirectory) -1 else it.length(), stamp = it.lastModified() / 1000) }
        }
    }
}

private val tabIcons = listOf(R.drawable.ic_folder, R.drawable.ic_video, R.drawable.ic_apps,
    R.drawable.ic_photo, R.drawable.ic_music)
private val tabColors = listOf(Cyan, Magenta, Lime, Pink, Amber)
private val viewIcons = listOf(R.drawable.ic_grid, R.drawable.ic_cards, R.drawable.ic_list)
private val sorts = listOf("Recentes", "Nome", "Maiores")

@Composable
private fun Tool(icon: Int, label: String, color: Color = Color.White, onClick: () -> Unit) =
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Panel).clickable(onClick = onClick),
        Alignment.Center) { Icon(painterResource(icon), label, Modifier.size(22.dp), tint = color) }

@Composable
private fun Chip(text: String, on: Boolean, color: Color, icon: Int? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(Modifier.clip(shape).background(if (on) color else Panel).clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val ink = if (on) Night else Color.White
        icon?.let { Icon(painterResource(it), null, Modifier.padding(end = 6.dp).size(18.dp), tint = ink) }
        Text(text, color = ink, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

@Composable
private fun Mark(on: Boolean, color: Color, modifier: Modifier = Modifier) =
    Box(modifier.size(26.dp).background(if (on) color else Color(0x99000000), CircleShape)
        .border(2.dp, Color.White, CircleShape), Alignment.Center) {
        if (on) Icon(painterResource(R.drawable.ic_check), "Selecionado", Modifier.size(16.dp), tint = Night)
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Picker(start: Int, onBack: () -> Unit, onNext: (List<Item>) -> Unit) {
    val context = LocalContext.current
    val root = remember { Environment.getExternalStorageDirectory() }
    var tab by remember { mutableIntStateOf(start) }
    var filter by remember { mutableIntStateOf(0) }
    var folder by remember { mutableStateOf(root) }
    var sort by remember { mutableIntStateOf(0) }
    var hidden by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf<Item?>(null) }
    val spots = remember { HashMap<Uri, Offset>() } // onde cada cartão está na tela
    val flights = remember { mutableStateListOf<Flight>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var capsule by remember { mutableStateOf(Offset.Zero) }
    var query by remember { mutableStateOf<String?>(null) }
    val views = remember { mutableStateMapOf(0 to 2, 1 to 1, 2 to 0, 3 to 0, 4 to 2) }
    val chosen = remember { mutableStateMapOf<Uri, Item>() }
    val loaded by produceState<List<Item>?>(null, tab, filter, folder, hidden) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { load(context, tab, filter, folder, hidden) }.getOrDefault(emptyList()) }
    }
    val list = loaded?.filter { it.name.contains(query.orEmpty(), true) }?.let { l ->
        when (sort) {
            1 -> l.sortedWith(compareBy({ it.size >= 0 }, { it.name.lowercase() }))
            2 -> l.sortedWith(compareBy<Item> { it.size >= 0 }.thenByDescending { it.size })
            else -> l
        }
    }
    val view = views[tab] ?: 0
    val color = tabColors[tab]
    val browsing = tab == 0 && filter == 0
    BackHandler {
        if (query != null) query = null
        else if (browsing && folder != root) folder = folder.parentFile ?: root
        else onBack()
    }
    // Pasta: tocar abre, o círculo marca a pasta inteira
    fun mark(item: Item) {
        if (item.uri in chosen) chosen.remove(item.uri)
        else if (item.size != 0L && chosen.size < 1000) {
            chosen[item.uri] = item
            val from = spots[item.uri]
            if (from != null && flights.size < 6) flights += Flight(System.nanoTime(), item, from)
        }
    }
    fun toggle(item: Item) {
        if (item.size < 0) { folder = File(item.uri.path!!); query = null }
        else mark(item)
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
    Column(Modifier.fillMaxSize().background(Night).safeDrawingPadding()) {
        Row(Modifier.padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Tool(R.drawable.ic_back, "Voltar", onClick = onBack)
            Text("Selecionar", Modifier.weight(1f), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
            Tool(R.drawable.ic_search, "Buscar", color) { query = if (query == null) "" else null }
            Tool(viewIcons[view], "Mudar vista", color) { views[tab] = (view + 1) % 3 }
        }
        query?.let { q ->
            OutlinedTextField(q, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                placeholder = { Text("Buscar pelo nome") }, singleLine = true, shape = RoundedCornerShape(18.dp))
        }
        LazyRow(state = rememberLazyListState(), contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val order = listOf(3, 1, 4, 2, 0).sortedBy { if (it == start) 0 else 1 }
            items(order) { i -> Chip(tabs[i], tab == i, tabColors[i], tabIcons[i]) { tab = i; query = null } }
        }
        if (tab == 0) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            Arrangement.spacedBy(8.dp)) {
            filters.forEachIndexed { i, name -> Chip(name, filter == i, Cyan) { filter = i } }
        }
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (browsing) folder.name.takeIf { folder != root } ?: "Memória interna"
                else "${list?.size ?: 0} itens", Modifier.weight(1f), color = Color.Gray, maxLines = 1)
            TextButton({ sort = (sort + 1) % 3 }) {
                Icon(painterResource(R.drawable.ic_sort), null, Modifier.size(16.dp), tint = color)
                Text(" ${sorts[sort]}", color = color)
            }
            val files = list.orEmpty().filter { it.size != 0L }
            val all = files.isNotEmpty() && files.all { it.uri in chosen }
            TextButton({
                if (all) files.forEach { chosen.remove(it.uri) }
                else files.forEach { if (chosen.size < 1000) chosen[it.uri] = it }
            }) { Text(if (all) "Limpar" else "Marcar tudo", color = color) }
        }
        if (browsing) TextButton({ hidden = !hidden }, Modifier.padding(horizontal = 4.dp)) {
            Text(if (hidden) "Esconder ocultos" else "Mostrar ocultos", color = Color.Gray, fontSize = 12.sp)
        }
        if (tab == 1 || tab == 4) Text("Toque e segure para reproduzir",
            Modifier.padding(horizontal = 12.dp), color = Color.Gray, fontSize = 12.sp)
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            if (list == null) CircularProgressIndicator(color = color)
            else if (list.isEmpty()) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconBadge(tabIcons[tab], color, 88.dp)
                Text("Nada por aqui", Modifier.padding(12.dp), color = Color.Gray)
            }
            else key(tab, filter, folder, view) {
                LazyVerticalGrid(GridCells.Fixed(if (view == 0) 3 else if (view == 1) 2 else 1), Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(list, key = { it.uri.toString() }) { item ->
                        val marked = item.uri in chosen
                        val shape = RoundedCornerShape(20.dp)
                        val card = Modifier.onGloballyPositioned { spots[item.uri] = it.boundsInRoot().center }
                            .clip(shape).background(Panel)
                            .border(if (marked) 2.5.dp else 1.dp, if (marked) color else Color(0x22FFFFFF), shape)
                            .combinedClickable(onClick = { toggle(item) },
                                onLongClick = { if (playable(item)) playing = item else toggle(item) })
                        val title = item.name.removeSuffix(if (tab == 2) ".apk" else "")
                        val info = if (item.size < 0) "Pasta" else Formatter.formatShortFileSize(context, item.size)
                        if (view == 2) Row(card.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Thumb(item, Modifier.size(54.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.Bold)
                                Text(info, color = Color.Gray, fontSize = 12.sp)
                            }
                            Mark(marked, color, Modifier.clickable { mark(item) })
                        } else Column(card) {
                            Box(Modifier.fillMaxWidth().aspectRatio(if (tab == 1 && view == 1) 1.3f else 1f)) {
                                Thumb(item, Modifier.fillMaxSize().padding(if (tab == 2) 16.dp else 0.dp))
                                Mark(marked, color, Modifier.align(Alignment.TopEnd).padding(6.dp).clickable { mark(item) })
                            }
                            Column(Modifier.padding(8.dp)) {
                                Text(title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                                Text(info, color = color, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
        val total = chosen.values.sumOf { maxOf(it.size, 0L) }
        val folders = chosen.values.count { it.size < 0 }
        // A cápsula enche e dá um salto a cada item que entra
        val fill by animateFloatAsState(1f - 1f / (1f + chosen.size / 6f), tween(600), label = "encher")
        val bounce = remember { Animatable(1f) }
        LaunchedEffect(chosen.size) {
            if (chosen.isNotEmpty()) {
                delay(if (flights.isNotEmpty()) 450L else 0L)
                bounce.animateTo(1.04f, tween(90))
                bounce.animateTo(1f, spring(dampingRatio = 0.35f))
            }
        }
        Row(Modifier.padding(12.dp).fillMaxWidth()
            .onGloballyPositioned { capsule = it.boundsInRoot().center }
            .graphicsLayer { scaleX = bounce.value; scaleY = bounce.value }
            .clip(RoundedCornerShape(26.dp)).background(Panel)
            .drawBehind { drawRect(color.copy(alpha = 0.22f), size = size.copy(width = size.width * fill)) }
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(26.dp)).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${chosen.size} selecionado(s)", color = Color.White, fontWeight = FontWeight.Bold)
                Text(Formatter.formatShortFileSize(context, total) + if (folders > 0) " + $folders pasta(s)" else "",
                    color = color, fontSize = 13.sp)
            }
            Button({ onNext(chosen.values.toList()) }, enabled = chosen.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Night)) {
                Text("Avançar", fontWeight = FontWeight.Black)
            }
        }
    }
    flights.forEach { flight ->
        key(flight.id) { Flying(flight, flight.from - origin, capsule - origin) { flights.remove(flight) } }
    }
    playing?.let { Player(it) { playing = null } }
    }
}

private class Flight(val id: Long, val item: Item, val from: Offset)

/** A miniatura voa em arco do cartão até a cápsula. */
@Composable
private fun Flying(flight: Flight, from: Offset, to: Offset, done: () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
        done()
    }
    Box(Modifier.size(64.dp).graphicsLayer {
        val p = progress.value
        translationX = from.x + (to.x - from.x) * p - size.width / 2
        translationY = from.y + (to.y - from.y) * p - size.height / 2 - sin(p * PI.toFloat()) * 90.dp.toPx()
        scaleX = 1f - 0.65f * p
        scaleY = scaleX
        rotationZ = 25f * p
        alpha = 1f - 0.4f * p * p
    }) { Thumb(flight.item, Modifier.fillMaxSize()) }
}

// Miniaturas já carregadas, para o voo não começar em branco
private val thumbs = LruCache<Uri, Bitmap>(60)

@Composable
private fun Thumb(item: Item, modifier: Modifier) {
    val image by produceState<Bitmap?>(thumbs.get(item.uri), item.uri) {
        if (value == null) value = withContext(Dispatchers.IO) {
            runCatching { item.thumb?.invoke() }.getOrNull()?.also { thumbs.put(item.uri, it) }
        }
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
