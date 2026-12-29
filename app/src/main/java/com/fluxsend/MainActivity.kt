package com.fluxsend

import android.Manifest
import android.app.DownloadManager
import android.content.Intent
import android.os.Environment
import android.os.StatFs
import android.widget.Toast
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import android.graphics.Bitmap
import android.net.Uri
import android.content.pm.PackageManager
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

private val Night = Color(0xFF070B1F)
private val Panel = Color(0xFF10163A)
private val Cyan = Color(0xFF00E5FF)
private val Magenta = Color(0xFFD04BFF)
private val Lime = Color(0xFF6CFF8F)

class MainActivity : ComponentActivity() {
    private var link: Link? = null
    private var status by mutableStateOf("")
    private var code by mutableStateOf<String?>(null)
    private var busy by mutableStateOf(false)
    private var percent by mutableStateOf<Float?>(null)
    private var speed by mutableFloatStateOf(0f)
    private var profile by mutableStateOf<Profile?>(null)
    private var editing by mutableStateOf(false)
    private var selected = emptyList<Item>()
    private var picking by mutableStateOf<Int?>(null)
    private var access by mutableStateOf(false)

    override fun onResume() { super.onResume(); access = hasAccess() }

    private fun hasAccess() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        profile = Profile.load(this)
        setContent {
            MaterialTheme(darkColorScheme()) {
                val p = profile
                if (p == null || editing) ProfileScreen(p) { it.save(this); profile = it; editing = false }
                else Screen()
            }
        }
    }

    private fun start(): Link {
        link?.close()
        busy = true
        code = null
        percent = null
        return Link(this, { s -> runOnUiThread { status = s } }, { q -> runOnUiThread { code = q } },
            profile!!, { p, v -> runOnUiThread { percent = p; speed = v } })
            .also { link = it }
    }

    private fun reset() {
        link?.close(); link = null; busy = false; code = null; status = ""; percent = null
    }

    override fun onDestroy() { link?.close(); super.onDestroy() }

    @Composable
    private fun Screen() {
        var sending by remember { mutableStateOf(false) }
        val scanner = rememberLauncherForActivityResult(ScanContract()) { r ->
            r.contents?.let { start().send(it, selected) }
        }
        val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
            when {
                r.values.any { !it } -> status = "Permissão negada"
                sending -> scanner.launch(ScanOptions().setPrompt("Aponte para o QR")
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false).setOrientationLocked(false))
                else -> start().receive()
            }
        }
        fun ask(send: Boolean) {
            sending = send
            val list = if (Build.VERSION.SDK_INT >= 33) mutableListOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            else mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (send) list.add(Manifest.permission.CAMERA)
            permissions.launch(list.toTypedArray())
        }
        var tab by remember { mutableIntStateOf(0) }
        var menu by remember { mutableStateOf(false) }
        val storage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { access = it }
        fun pick(start: Int = 0) { picking = start }
        val pickTab = picking
        if (pickTab != null) {
            if (access) Picker(pickTab, { picking = null }) { selected = it; picking = null; ask(true) }
            else {
                BackHandler { picking = null }
                Column(
                    Modifier.fillMaxSize().background(Night).padding(32.dp),
                    Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
                ) {
                    Text("Permita o acesso aos arquivos para escolher o que enviar.", color = Color.White,
                        textAlign = TextAlign.Center)
                    Button({
                        if (Build.VERSION.SDK_INT >= 30) startActivity(Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
                        else storage.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
                    }) { Text("Permitir acesso") }
                    TextButton({ picking = null }) { Text("Voltar") }
                }
            }
            return
        }
        BackHandler(busy) { reset() }
        Scaffold(
            containerColor = Night,
            bottomBar = {
                if (!busy) NavigationBar(containerColor = Panel) {
                    listOf("Início" to R.drawable.ic_home, "Eu" to R.drawable.ic_person).forEachIndexed { i, (name, icon) ->
                        NavigationBarItem(
                            selected = tab == i, onClick = { tab = i },
                            icon = { Icon(painterResource(icon), null) }, label = { Text(name) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Cyan, selectedTextColor = Cyan, indicatorColor = Night,
                                unselectedIconColor = Color.Gray, unselectedTextColor = Color.Gray),
                        )
                    }
                }
            },
        ) { pad ->
            Column(
                Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("FluxSend", Modifier.weight(1f), fontSize = 28.sp, fontWeight = FontWeight.Black,
                        color = Color.White)
                    if (!busy) Box {
                        TextButton({ menu = true }) { Text("+", color = Cyan, fontSize = 32.sp) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Escanear código QR") }, { menu = false; pick() })
                            listOf("Convidar", "Conectar ao PC", "Clonar telefone", "Compartilhar em grupo").forEach {
                                DropdownMenuItem({ Text("$it (em breve)") }, { menu = false; toast("$it: em breve") })
                            }
                        }
                    }
                }
                when {
                    busy -> {
                        code?.let { text ->
                            val image = remember(text) { qrImage(text) }
                            Box(Modifier.neon(Magenta).padding(14.dp)) {
                                Image(image, "QR de conexão", Modifier.size(260.dp))
                            }
                        }
                        Text(status, color = Color.White, textAlign = TextAlign.Center)
                        percent?.let { p ->
                            Text("%.1f MB/s".format(speed), color = Cyan, fontSize = 36.sp, fontWeight = FontWeight.Black)
                            LinearProgressIndicator({ p }, Modifier.fillMaxWidth().height(10.dp), color = Magenta)
                            Text("${(p * 100).toInt()}%", color = Color.White)
                        }
                        OutlinedButton({ reset() }) { Text("Voltar", color = Cyan) }
                    }
                    tab == 0 -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            Orb("Enviar", R.drawable.ic_send, Cyan) { pick() }
                            Orb("Receber", R.drawable.ic_receive, Magenta) { ask(false) }
                            Orb("Arquivos", R.drawable.ic_folder, Lime) { pick(0) }
                        }
                        if (status.isNotEmpty()) Text(status, color = Color.White)
                        Storage()
                        Card("Recebidos", "Toque para abrir os downloads", Cyan) {
                            runCatching { startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) }
                                .onFailure { toast("Não foi possível abrir") }
                        }
                    }
                    else -> {
                        profile?.let {
                            Card("${it.avatar} ${it.name}", "Toque para trocar nome ou avatar", Magenta) { editing = true }
                        }
                        Card("FluxSend 0.4", "Transferência direta, sem internet", Cyan) {}
                    }
                }
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun Modifier.neon(color: Color): Modifier {
        val shape = RoundedCornerShape(22.dp)
        return shadow(14.dp, shape, ambientColor = color, spotColor = color)
            .background(Panel, shape).border(1.5.dp, color, shape)
    }

    @Composable
    private fun Card(title: String, detail: String, color: Color, onClick: () -> Unit) {
        Column(Modifier.fillMaxWidth().neon(color).clickable(onClick = onClick).padding(18.dp)) {
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(detail, color = Color.LightGray)
        }
    }

    @Composable
    private fun Storage() {
        val stat = remember { StatFs(Environment.getDataDirectory().path) }
        val used = 1f - stat.availableBytes.toFloat() / stat.totalBytes
        Row(Modifier.fillMaxWidth().neon(Magenta).padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val line = Stroke(8.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(Color.DarkGray, 0f, 360f, false, style = line)
                    drawArc(Magenta, -90f, 360f * used, false, style = line)
                }
                Text("${(used * 100).toInt()}%", color = Color.White)
            }
            Column(Modifier.padding(start = 18.dp)) {
                Text("Disponível %.2f GB".format(stat.availableBytes / 1e9), color = Color.White,
                    fontWeight = FontWeight.Bold)
                Text("Total %.2f GB".format(stat.totalBytes / 1e9), color = Color.LightGray)
            }
        }
    }

    @Composable
    private fun Orb(label: String, icon: Int, color: Color, onClick: () -> Unit) {
        val scale by rememberInfiniteTransition(label = label).animateFloat(
            0.95f, 1.05f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "respiro",
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(84.dp).scale(scale).shadow(18.dp, CircleShape, ambientColor = color, spotColor = color)
                    .background(Panel, CircleShape).border(2.5.dp, color, CircleShape)
                    .clip(CircleShape).clickable(onClick = onClick),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(icon), label, Modifier.size(36.dp), tint = color) }
            Text(label, Modifier.padding(top = 10.dp), color = Color.White, fontWeight = FontWeight.Bold)
        }
    }

    private fun qrImage(text: String): ImageBitmap {
        val size = 640
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val px = IntArray(size * size) {
            if (m[it % size, it / size]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}
