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
        var need by remember { mutableStateOf<Boolean?>(null) } // true = enviar
        val storage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { access = it }
        fun pick(start: Int = 0) { picking = start }
        val pickTab = picking
        if (pickTab != null) {
            if (access) Picker(pickTab, { picking = null }) { selected = it; picking = null; need = true }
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
        BackHandler(busy) { reset() }
        if (busy) Page { Connection() }
        else Scaffold(containerColor = Night, bottomBar = {
            NavigationBar(containerColor = Panel) {
                listOf("Início" to R.drawable.ic_home, "Eu" to R.drawable.ic_person).forEachIndexed { i, (name, icon) ->
                    NavigationBarItem(tab == i, { tab = i },
                        icon = { Icon(painterResource(icon), null) }, label = { Text(name) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = Night, selectedTextColor = Cyan,
                            indicatorColor = Cyan, unselectedIconColor = Color.Gray, unselectedTextColor = Color.Gray))
                }
            }
        }) { pad ->
            Page(Modifier.padding(pad)) {
                val me = profile ?: return@Page
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(me.avatar, 52.dp, Modifier.clickable { editing = true })
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("FluxSend", color = Cyan, fontWeight = FontWeight.Bold)
                        Text(me.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
                    }
                }
                if (tab == 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        BigCard("Enviar", "Escolha e escaneie", R.drawable.ic_send,
                            listOf(Color(0xFF00B8D9), Color(0xFF2A3FD6)), Modifier.weight(1f)) { pick() }
                        BigCard("Receber", "Mostre seu QR", R.drawable.ic_receive,
                            listOf(Color(0xFFB13BEA), Color(0xFF4A1FB8)), Modifier.weight(1f)) { need = false }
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
                } else {
                    RowCard(R.drawable.ic_person, Magenta, "Meu perfil", "Nome e avatar", "Editar") { editing = true }
                    RowCard(R.drawable.ic_bolt, Cyan, "FluxSend 0.6", "Transferência direta, sem internet") {}
                }
            }
        }
    }

    @Composable
    private fun Page(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
        Modifier.fillMaxSize().background(Night).then(modifier).safeDrawingPadding()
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
    private fun Connection() {
        val pulse by rememberInfiniteTransition(label = "pulso").animateFloat(
            0.92f, 1.08f, infiniteRepeatable(tween(1200), RepeatMode.Reverse), label = "pulso")
        val qrText = code
        val p = percent
        if (qrText != null) {
            val image = remember(qrText) { qrImage(qrText) }
            Box(Modifier.background(Color.White, RoundedCornerShape(28.dp)).padding(12.dp)) {
                Image(image, "QR de conexão", Modifier.size(260.dp))
            }
        } else if (p != null) Box(Modifier.size(240.dp), Alignment.Center) {
            CircularProgressIndicator({ p }, Modifier.fillMaxSize(), color = Magenta, strokeWidth = 16.dp, trackColor = Panel)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("%.1f".format(speed), color = Cyan, fontSize = 48.sp, fontWeight = FontWeight.Black)
                Text("MB/s  ${(p * 100).toInt()}%", color = Color.White)
            }
        } else Box(Modifier.size(200.dp).scale(pulse).border(3.dp, Cyan, CircleShape), Alignment.Center) {
            Icon(painterResource(R.drawable.ic_bolt), null, Modifier.size(80.dp), tint = Cyan)
        }
        Text(status, color = Color.White, textAlign = TextAlign.Center, fontSize = 17.sp)
        OutlinedButton({ reset() }) { Text("Voltar", color = Cyan) }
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
