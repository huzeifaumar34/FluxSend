package com.fluxsend.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.awt.Desktop
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import javax.swing.SwingUtilities

private val Night = Color(0xFF070B1F)
private val Panel = Color(0xFF121940)
private val Cyan = Color(0xFF00E5FF)
private val Lime = Color(0xFF5CFFB0)
private val Pink = Color(0xFFFF5C93)

/** Endereços da rede local, deixando os de máquinas virtuais por último. */
private fun addresses(): List<String> = NetworkInterface.getNetworkInterfaces().toList()
    .filter { it.isUp && !it.isLoopback }
    .sortedBy { n -> listOf("virtual", "vmware", "vbox", "hyper-v", "vpn").any { it in n.displayName.lowercase() } }
    .flatMap { n -> n.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress } }
    .map { it.hostAddress }

@Composable
private fun Qr(text: String) {
    val matrix = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0) }
    Box(Modifier.background(Color.White, RoundedCornerShape(24.dp)).padding(8.dp)) {
        Canvas(Modifier.size(280.dp)) {
            val cell = size.width / matrix.width
            for (x in 0 until matrix.width) for (y in 0 until matrix.height)
                if (matrix[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

private class State {
    var transfer by mutableStateOf<Transfer?>(null)
    var message by mutableStateOf("No celular: Enviar, escolha os arquivos e leia este código.")
    var ok by mutableStateOf<Boolean?>(null)
}

fun main() {
    val folder = File(System.getProperty("user.home"), "Downloads/FluxSend")
    val state = State()
    fun ui(block: () -> Unit) = SwingUtilities.invokeLater(block)
    val events = object : Events {
        override fun started(peer: String) = ui { state.ok = null; state.message = "Recebendo de $peer…" }
        override fun progress(t: Transfer) = ui { state.transfer = t }
        override fun finished(peer: String, count: Int, bytes: Long, seconds: Float) = ui {
            state.transfer = null
            state.ok = true
            state.message = "Recebido de $peer: %d arquivo(s), %.1f MB em %.1f s".format(count, bytes / 1e6, seconds)
        }
        override fun failed(message: String) = ui {
            state.transfer = null
            state.ok = false
            state.message = "$message. No celular, toque em \"Tentar de novo\"."
        }
    }
    val pc = System.getenv("COMPUTERNAME") ?: "Computador"
    val receiver = Receiver(folder, pc, events).also { it.start() }

    application {
        Window(onCloseRequest = { receiver.close(); exitApplication() }, title = "FluxSend",
            state = rememberWindowState(width = 460.dp, height = 720.dp)) {
            MaterialTheme(darkColorScheme(primary = Cyan, onPrimary = Night)) {
                var found by remember { mutableStateOf(addresses()) }
                var choice by remember { mutableIntStateOf(0) }
                Column(Modifier.fillMaxSize().background(Night).verticalScroll(rememberScrollState()).padding(24.dp),
                    Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                    Text("FluxSend", color = Cyan, fontSize = 30.sp, fontWeight = FontWeight.Black)
                    val t = state.transfer
                    val host = found.getOrNull(choice % maxOf(found.size, 1))
                    if (t != null) Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(22.dp)).padding(20.dp),
                        Arrangement.spacedBy(10.dp)) {
                        Text("%.1f MB/s".format(t.speed), color = Cyan, fontSize = 40.sp, fontWeight = FontWeight.Black)
                        LinearProgressIndicator({ t.fraction }, Modifier.fillMaxWidth().height(12.dp))
                        Text(t.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Arquivo ${t.index} de ${t.count} · %.1f de %.1f MB".format(t.done / 1e6, t.total / 1e6),
                            color = Color.LightGray, fontSize = 13.sp)
                    } else if (host != null) {
                        Qr(receiver.qr(host))
                        Text("Computador: $host", color = Color.Gray, fontSize = 13.sp)
                        if (found.size > 1) TextButton({ choice++ }) { Text("Não conecta? Tentar outra rede") }
                    } else Text("Conecte o computador a uma rede local.", color = Pink)
                    Text(state.message, textAlign = TextAlign.Center,
                        color = when (state.ok) { true -> Lime; false -> Pink; null -> Color.White })
                    Text("Os dois precisam estar na mesma rede. Se o Windows perguntar, permita o acesso em redes privadas.",
                        color = Color.Gray, fontSize = 12.sp, textAlign = TextAlign.Center)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button({ folder.mkdirs(); runCatching { Desktop.getDesktop().open(folder) } }) { Text("Abrir pasta") }
                        OutlinedButton({ found = addresses() }) { Text("Atualizar rede") }
                    }
                }
            }
        }
    }
}
