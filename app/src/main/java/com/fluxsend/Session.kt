package com.fluxsend

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A transferência em curso. Vive fora da tela para continuar em segundo plano. */
object Session {
    private var link: Link? = null
    private val main = Handler(Looper.getMainLooper())

    var busy by mutableStateOf(false); private set
    var status by mutableStateOf(""); private set
    var code by mutableStateOf<String?>(null); private set
    var progress by mutableStateOf<Progress?>(null); private set
    var outcome by mutableStateOf<Outcome?>(null); private set
    var lastQr: String? = null; private set // só no emissor, para "Tentar de novo"
    var visible = false

    val active get() = link != null && outcome == null

    private fun start(context: Context): Link {
        val app = context.applicationContext
        link?.close()
        busy = true
        code = null
        progress = null
        outcome = null
        status = ""
        lastQr = null
        // Avisos atrasados de uma conexão antiga são ignorados
        var mine: Link? = null
        fun ui(block: () -> Unit) { main.post { if (link === mine) block() } }
        val new = Link(app, { s -> ui { status = s } }, { q -> ui { code = q } }, Profile.load(app)!!,
            { p -> ui { progress = p } }, { o -> ui { outcome = o; code = null } })
        mine = new
        link = new
        app.startForegroundService(Intent(app, TransferService::class.java))
        return new
    }

    fun receive(context: Context) = start(context).receive()

    fun send(context: Context, qr: String) {
        val new = start(context)
        lastQr = qr
        new.send(qr, Selection.load(context))
    }

    fun reset() {
        link?.close(); link = null; busy = false; code = null; status = ""; progress = null
        outcome = null; lastQr = null
    }
}
