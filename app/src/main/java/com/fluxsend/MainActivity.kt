package com.fluxsend

import android.Manifest
import android.graphics.Bitmap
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { MaterialTheme(darkColorScheme()) { Screen() } }
    }

    private fun start(): Link {
        link?.close()
        busy = true
        code = null
        return Link(this, { s -> runOnUiThread { status = s } }, { q -> runOnUiThread { code = q } })
            .also { link = it }
    }

    private fun reset() {
        link?.close(); link = null; busy = false; code = null; status = ""
    }

    override fun onDestroy() { link?.close(); super.onDestroy() }

    @Composable
    private fun Screen() {
        var sending by remember { mutableStateOf(false) }
        val scanner = rememberLauncherForActivityResult(ScanContract()) { r ->
            r.contents?.let { start().send(it) }
        }
        val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
            when {
                r.values.any { !it } -> status = "Permissão negada"
                sending -> scanner.launch(ScanOptions().setPrompt("Aponte para o QR")
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false))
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
        BackHandler(busy) { reset() }
        Column(
            Modifier.fillMaxSize().background(Color(0xFF070B1F)).safeDrawingPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterVertically),
        ) {
            Text("FluxSend", color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Black)
            if (!busy) {
                Orb("Enviar", Color(0xFF00E5FF)) { ask(true) }
                Orb("Receber", Color(0xFFD04BFF)) { ask(false) }
            }
            code?.let { text ->
                val image = remember(text) { qrImage(text) }
                Image(image, "QR de conexão", Modifier.size(280.dp))
            }
            Text(status, color = Color.White, textAlign = TextAlign.Center)
            if (busy) OutlinedButton({ reset() }) { Text("Voltar") }
        }
    }

    @Composable
    private fun Orb(label: String, color: Color, onClick: () -> Unit) {
        val scale by rememberInfiniteTransition(label = label).animateFloat(
            0.94f, 1.06f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "respiro",
        )
        Box(
            Modifier.size(170.dp).scale(scale).clip(CircleShape)
                .background(Brush.radialGradient(listOf(color.copy(alpha = 0.15f), color.copy(alpha = 0.7f))))
                .border(2.dp, color, CircleShape).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Text(label, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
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
