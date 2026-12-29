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
import android.location.LocationManager
import android.net.wifi.WifiManager
import kotlinx.coroutines.delay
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
import androidx.compose.animation.Crossfade
import android.text.format.Formatter
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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

class MainActivity : ComponentActivity() {
    private var link: Link? = null
    private var status by mutableStateOf("")
    private var code by mutableStateOf<String?>(null)
    private var busy by mutableStateOf(false)
    private var progress by mutableStateOf<Progress?>(null)
    private var outcome by mutableStateOf<Outcome?>(null)
    private var lastQr: String? = null // só no emissor, para "Tentar de novo"
    private var profile by mutableStateOf<Profile?>(null)
    private var editing by mutableStateOf(false)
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
            MaterialTheme(darkColorScheme(primary = Cyan, onPrimary = Night, secondary = Magenta,
                background = Night, surface = Panel)) {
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
        progress = null
        outcome = null
        status = ""
        // Avisos atrasados de uma conexão antiga são ignorados
        var mine: Link? = null
        fun ui(block: () -> Unit) = runOnUiThread { if (link === mine && mine != null) block() }
        return Link(this, { s -> ui { status = s } }, { q -> ui { code = q } }, profile!!,
            { p -> ui { progress = p } }, { o -> ui { outcome = o; code = null } })
            .also { mine = it; link = it }
    }

    private fun send(qr: String) {
        lastQr = qr
        start().send(qr, Selection.load(this))
    }

    private fun reset() {
        link?.close(); link = null; busy = false; code = null; status = ""; progress = null
        outcome = null; lastQr = null
    }

    override fun onDestroy() { link?.close(); super.onDestroy() }

    @Composable
    private fun Screen() {
        var sending by rememberSaveable { mutableStateOf(false) }
        val scanner = rememberLauncherForActivityResult(ScanContract()) { r ->
            r.contents?.let { send(it) }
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
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var menu by remember { mutableStateOf(false) }
        var need by remember { mutableStateOf<Boolean?>(null) } // true = enviar
        val storage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { access = it }
        fun pick(start: Int = 0) { picking = start }
        val pickTab = picking
        if (pickTab != null) {
            if (access) Picker(pickTab, { picking = null }) { Selection.save(this, it); picking = null; need = true }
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
        val sendMode = need
        if (sendMode != null) {
            val wifi = remember { applicationContext.getSystemService(WifiManager::class.java) }
            val gps = remember { getSystemService(LocationManager::class.java) }
            var wifiOn by remember { mutableStateOf(wifi.isWifiEnabled) }
            var gpsOn by remember { mutableStateOf(gps.isLocationEnabled) }
            LaunchedEffect(Unit) {
                while (true) {
                    wifiOn = wifi.isWifiEnabled
                    gpsOn = gps.isLocationEnabled
                    if (wifiOn && (sendMode || gpsOn)) { need = null; ask(sendMode); break }
                    delay(700)
                }
            }
            BackHandler { need = null }
            Page {
                Text("Quase lá", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black)
                Text("Ligue o que falta para abrir o portal.", color = Color.LightGray)
                RowCard(R.drawable.ic_wifi, if (wifiOn) Lime else Cyan, "Wi-Fi",
                    if (wifiOn) "Ligado" else "Necessário para a conexão direta", if (wifiOn) "OK" else "Ativar") {
                    startActivity(Intent(Settings.Panel.ACTION_WIFI))
                }
                if (!sendMode) RowCard(R.drawable.ic_location, if (gpsOn) Lime else Magenta, "Localização (GPS)",
                    if (gpsOn) "Ligada" else "Ajuda o Android a criar o grupo", if (gpsOn) "OK" else "Ativar") {
                    startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
                OutlinedButton({ need = null }) { Text("Cancelar", color = Cyan) }
            }
            return
        }
        var confirm by remember { mutableStateOf(false) }
        val running = progress != null && outcome == null
        fun leave() { if (running) confirm = true else reset() }
        BackHandler(busy) { leave() }
        if (confirm && running) AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Cancelar a transferência?") },
            text = { Text("O que já chegou fica guardado, e dá para continuar depois.") },
            confirmButton = { TextButton({ confirm = false; reset() }) { Text("Cancelar envio") } },
            dismissButton = { TextButton({ confirm = false }) { Text("Continuar") } },
        )
        if (busy) Box(Modifier.fillMaxSize().background(Night)) {
            Starfield(Modifier.fillMaxSize())
            Page(Modifier, Color.Transparent) { Connection(::leave) }
        } else Scaffold(containerColor = Night, bottomBar = {
            NavigationBar(containerColor = Panel) {
                listOf("Início" to R.drawable.ic_home, "Histórico" to R.drawable.ic_list, "Eu" to R.drawable.ic_person)
                    .forEachIndexed { i, (name, icon) ->
                        NavigationBarItem(tab == i, { tab = i },
                            icon = { Icon(painterResource(icon), null) }, label = { Text(name) },
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = Night, selectedTextColor = Cyan,
                                indicatorColor = Cyan, unselectedIconColor = Color.Gray, unselectedTextColor = Color.Gray))
                    }
            }
        }) { pad ->
            Box(Modifier.fillMaxSize()) {
                Starfield(Modifier.fillMaxSize())
                Crossfade(tab, label = "aba") { shown ->
                    Page(Modifier.padding(pad), Color.Transparent) {
                        val me = profile ?: return@Page
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(me.avatar, 52.dp, Modifier.clickable { editing = true })
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text("FluxSend", color = Cyan, fontWeight = FontWeight.Bold)
                                Text(me.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
                            }
                        }
                        when (shown) {
                            0 -> Home({ pick(it) }, { need = false })
                            1 -> HistoryList()
                            else -> {
                                RowCard(R.drawable.ic_person, Magenta, "Meu perfil", "Nome e avatar", "Editar") { editing = true }
                                RowCard(R.drawable.ic_bolt, Cyan, "FluxSend 0.8", "Transferência direta, sem internet") {}
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Home(pick: (Int) -> Unit, receive: () -> Unit) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
            Orb("Enviar", "Escolha e escaneie", R.drawable.ic_send,
                listOf(Color(0xFF00B8D9), Color(0xFF2A3FD6)), 0) { pick(0) }
            Orb("Receber", "Mostre seu QR", R.drawable.ic_receive,
                listOf(Color(0xFFB13BEA), Color(0xFF4A1FB8)), 1100) { receive() }
        }
        Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(22.dp)).padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceEvenly) {
            Category("Fotos", R.drawable.ic_photo, Pink) { pick(3) }
            Category("Vídeos", R.drawable.ic_video, Magenta) { pick(1) }
            Category("Músicas", R.drawable.ic_music, Amber) { pick(4) }
            Category("Apps", R.drawable.ic_apps, Lime) { pick(2) }
            Category("Arquivos", R.drawable.ic_folder, Cyan) { pick(0) }
        }
        Storage()
        RowCard(R.drawable.ic_receive, Lime, "Recebidos", "Download/FluxSend", "Abrir") {
            runCatching { startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) }
                .onFailure { toast("Não foi possível abrir") }
        }
    }

    @Composable
    private fun AppRow(app: AppPackage) =
        RowCard(R.drawable.ic_apps, Lime, app.label,
            if (app.uris.size > 1) "App em ${app.uris.size} partes" else "APK", "Instalar") { install(this, app) }

    @Composable
    private fun HistoryList() {
        var entries by remember { mutableStateOf(History.list(this)) }
        val apps = remember { ReceivedApps.list(this) }
        if (apps.isNotEmpty()) {
            Text("Apps recebidos", color = Color.White, fontWeight = FontWeight.Bold)
            apps.forEach { AppRow(it) }
        }
        if (entries.isEmpty()) {
            IconBadge(R.drawable.ic_list, Cyan, 88.dp)
            Text("Nenhuma transferência ainda", color = Color.Gray)
            return
        }
        val date = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }
        entries.forEach { e ->
            val color = if (!e.ok) Pink else if (e.sent) Cyan else Magenta
            val way = if (e.sent) "Enviado para" else "Recebido de"
            RowCard(if (e.sent) R.drawable.ic_send else R.drawable.ic_receive, color,
                "$way ${e.peer}",
                "${e.names}\n${e.count} arquivo(s) · ${Formatter.formatShortFileSize(this, e.bytes)} · " +
                    "${date.format(Date(e.time))}" + if (e.ok) "" else " · interrompido") {}
        }
        TextButton({ History.clear(this); entries = emptyList() }) { Text("Limpar histórico") }
    }

    @Composable
    private fun Page(modifier: Modifier = Modifier, background: Color = Night,
                     content: @Composable ColumnScope.() -> Unit) = Column(
        Modifier.fillMaxSize().background(background).then(modifier).safeDrawingPadding()
            .verticalScroll(rememberScrollState()).padding(20.dp),
        Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally, content,
    )

    @Composable
    private fun Category(label: String, icon: Int, color: Color, onClick: () -> Unit) =
        Column(Modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
            IconBadge(icon, color, 50.dp)
            Text(label, color = Color.White, fontSize = 12.sp)
        }

    @Composable
    private fun Connection(leave: () -> Unit) {
        val end = outcome
        val qrText = code
        val p = progress
        val view = LocalView.current
        LaunchedEffect(end) { if (end?.ok == true) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
        when {
            end != null -> {
                Burst(end.ok)
                Text(end.title, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black)
                Text(end.detail, color = Color.LightGray, textAlign = TextAlign.Center)
                end.apps.forEach { AppRow(it) }
                val again = lastQr
                if (!end.ok && again != null) Button({ send(again) }) { Text("Tentar de novo") }
                Button({ reset() }) { Text(if (end.ok) "Concluir" else "Voltar") }
                return
            }
            qrText != null -> {
                val image = remember(qrText) { qrImage(qrText) }
                Rings(340.dp) {
                    Box(Modifier.background(Color.White, RoundedCornerShape(28.dp)).padding(10.dp)) {
                        Image(image, "QR de conexão", Modifier.size(240.dp))
                    }
                }
            }
            p != null -> {
                Speedometer(p.fraction, p.speed)
                Beam(p.speed)
                Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(22.dp)).padding(16.dp),
                    Arrangement.spacedBy(6.dp)) {
                    Text(p.name, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text("Arquivo ${p.index} de ${p.count}", color = Color.LightGray, fontSize = 13.sp)
                    val left = if (p.speed > 0.01f) ((p.total - p.done) / 1e6f / p.speed).toInt() else null
                    Text("${Formatter.formatShortFileSize(this@MainActivity, p.done)} de " +
                        Formatter.formatShortFileSize(this@MainActivity, p.total) +
                        (left?.let { " · faltam %d:%02d".format(it / 60, it % 60) } ?: ""),
                        color = Cyan, fontSize = 13.sp)
                }
            }
            else -> Rings(260.dp) {
                Icon(painterResource(R.drawable.ic_bolt), null, Modifier.size(80.dp), tint = Cyan)
            }
        }
        Text(status, color = Color.White, textAlign = TextAlign.Center, fontSize = 17.sp)
        OutlinedButton({ leave() }) { Text(if (p != null) "Cancelar" else "Voltar", color = Cyan) }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    @Composable
    private fun Storage() {
        val stat = remember { StatFs(Environment.getDataDirectory().path) }
        val used = 1f - stat.availableBytes.toFloat() / stat.totalBytes
        Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(22.dp)).padding(18.dp)) {
            Text("Armazenamento  ${(used * 100).toInt()}% usado", color = Color.White, fontWeight = FontWeight.Bold)
            LinearProgressIndicator({ used }, Modifier.fillMaxWidth().padding(vertical = 12.dp).height(10.dp),
                color = Magenta, trackColor = Night)
            Text("%.2f GB livres de %.2f GB".format(stat.availableBytes / 1e9, stat.totalBytes / 1e9),
                color = Color.LightGray, fontSize = 13.sp)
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
