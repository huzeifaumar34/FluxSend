package com.fluxsend

import android.annotation.SuppressLint
import android.content.Context
import android.net.*
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.p2p.*
import android.os.*
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.io.*
import java.net.*
import java.security.*
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import javax.net.ssl.*

private const val HOST = "192.168.49.1" // IP padrão do dono do grupo Wi-Fi Direct
private const val ALIAS = "fluxsend-tls"

private fun sha256(b: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

private fun random(n: Int): String {
    val abc = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
    val r = SecureRandom()
    return String(CharArray(n) { abc[r.nextInt(abc.length)] })
}

@SuppressLint("MissingPermission")
class Link(
    context: Context,
    private val status: (String) -> Unit,
    private val qr: (String?) -> Unit,
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val p2p = app.getSystemService(WifiP2pManager::class.java)
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private var channel: WifiP2pManager.Channel? = null
    private var server: ServerSocket? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var closed = false

    // ---------- Receptor ----------
    fun receive() {
        status("Abrindo o portal…")
        val ch = p2p.initialize(app, Looper.getMainLooper(), null) ?: return status("Wi-Fi Direct indisponível")
        channel = ch
        val ssid = "DIRECT-fx-${random(6)}"
        val pass = random(16)
        // Remove um grupo antigo antes de criar o novo
        val next = object : WifiP2pManager.ActionListener {
            override fun onSuccess() = create(ch, ssid, pass, WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
            override fun onFailure(reason: Int) = create(ch, ssid, pass, WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
        }
        p2p.removeGroup(ch, next)
    }

    private fun create(ch: WifiP2pManager.Channel, ssid: String, pass: String, band: Int) {
        if (closed) return
        val config = WifiP2pConfig.Builder().setNetworkName(ssid).setPassphrase(pass)
            .setGroupOperatingBand(band).build()
        p2p.createGroup(ch, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = waitGroup(ch, ssid, pass, 20)
            override fun onFailure(reason: Int) {
                if (band == WifiP2pConfig.GROUP_OWNER_BAND_5GHZ) {
                    status("5 GHz indisponível, tentando outra banda…")
                    create(ch, ssid, pass, WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
                } else status("Falha ao criar o grupo ($reason). Ligue o Wi-Fi e a localização.")
            }
        })
    }

    private fun waitGroup(ch: WifiP2pManager.Channel, ssid: String, pass: String, tries: Int) {
        if (closed) return
        p2p.requestGroupInfo(ch) { group ->
            when {
                group != null -> serve(ssid, pass)
                tries > 0 -> main.postDelayed({ waitGroup(ch, ssid, pass, tries - 1) }, 300)
                else -> status("O grupo não ficou pronto. Tente de novo.")
            }
        }
    }

    private fun serve(ssid: String, pass: String) = Thread {
        try {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!store.containsAlias(ALIAS)) {
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                    initialize(
                        KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                                KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                            .build()
                    )
                    generateKeyPair()
                }
            }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(store, null)
            val tls = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
            val s = tls.serverSocketFactory.createServerSocket(0)
            server = s
            val token = random(20)
            val data = JSONObject().put("v", 1).put("s", ssid).put("p", pass).put("h", HOST)
                .put("o", s.localPort).put("t", token)
                .put("f", sha256(store.getCertificate(ALIAS).encoded))
            qr(data.toString())
            status("Peça para o outro celular escanear")
            var done = false
            while (!done && !closed) {
                val c = s.accept()
                try {
                    c.use {
                        it.soTimeout = 10_000
                        if (DataInputStream(it.getInputStream()).readUTF() == token) {
                            DataOutputStream(it.getOutputStream()).apply { writeUTF("OK"); flush() }
                            done = true
                        }
                    }
                } catch (e: IOException) { /* conexão inválida: continua esperando */ }
            }
            if (done) { qr(null); status("Conectado! Mensagem de teste recebida ⚡") }
        } catch (e: Exception) {
            if (!closed) status("Erro: ${e.message}")
        }
    }.start()

    // ---------- Emissor ----------
    fun send(text: String) {
        try {
            val d = JSONObject(text)
            require(d.getInt("v") == 1)
            val spec = WifiNetworkSpecifier.Builder().setSsid(d.getString("s"))
                .setWpa2Passphrase(d.getString("p")).build()
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(spec).build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                private var started = false
                override fun onAvailable(network: Network) {
                    if (!started) { started = true; hello(network, d) }
                }
                override fun onUnavailable() = status("Não foi possível conectar")
            }
            callback = cb
            status("Confirme a conexão no aviso do Android…")
            cm.requestNetwork(request, cb, 60_000)
        } catch (e: Exception) {
            status("QR inválido")
        }
    }

    private fun hello(network: Network, d: JSONObject) = Thread {
        try {
            val trust = object : X509TrustManager {
                override fun checkClientTrusted(c: Array<X509Certificate>, a: String) =
                    throw CertificateException()
                override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {
                    if (sha256(c[0].encoded) != d.getString("f")) throw CertificateException("Certificado diferente do QR")
                }
                override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
            }
            val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
            val raw = Socket()
            network.bindSocket(raw)
            raw.soTimeout = 10_000
            raw.connect(InetSocketAddress(d.getString("h"), d.getInt("o")), 10_000)
            (tls.socketFactory.createSocket(raw, d.getString("h"), d.getInt("o"), true) as SSLSocket).use {
                it.startHandshake()
                DataOutputStream(it.outputStream).apply { writeUTF(d.getString("t")); flush() }
                val ok = DataInputStream(it.inputStream).readUTF() == "OK"
                status(if (ok) "Conectado! Mensagem de teste enviada ⚡" else "Resposta inesperada")
            }
        } catch (e: Exception) {
            if (!closed) status("Erro: ${e.message}")
        }
    }.start()

    fun close() {
        closed = true
        main.removeCallbacksAndMessages(null)
        runCatching { server?.close() }
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        channel?.let { p2p.removeGroup(it, null) }
    }
}
