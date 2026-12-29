package com.fluxsend

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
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
private const val CHUNK = 256 * 1024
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
    private val me: Profile,
    private val progress: (Float, Float) -> Unit,
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val p2p = app.getSystemService(WifiP2pManager::class.java)
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private var channel: WifiP2pManager.Channel? = null
    private var server: ServerSocket? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var closed = false
    @Volatile private var current: Socket? = null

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
                current = c
                var authed = false
                try {
                    c.use {
                        it.soTimeout = 30_000
                        val input = DataInputStream(BufferedInputStream(it.getInputStream(), CHUNK))
                        if (input.readUTF() == token) {
                            authed = true
                            receiveFiles(input, DataOutputStream(it.getOutputStream()))
                            done = true
                        }
                    }
                } catch (e: Exception) {
                    if (authed) throw e // falhou no meio da transferência
                }
            }
        } catch (e: Exception) {
            if (!closed) status("Erro: ${e.message}")
        }
    }.start()

    // ---------- Emissor ----------
    fun send(text: String, files: List<Uri>) {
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
                    if (!started) { started = true; transfer(network, d, files) }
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

    private fun transfer(network: Network, d: JSONObject, files: List<Uri>) = Thread {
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
            current = raw
            raw.soTimeout = 30_000
            raw.connect(InetSocketAddress(d.getString("h"), d.getInt("o")), 10_000)
            (tls.socketFactory.createSocket(raw, d.getString("h"), d.getInt("o"), true) as SSLSocket).use {
                it.startHandshake()
                sendFiles(DataOutputStream(it.outputStream), DataInputStream(it.inputStream),
                    d.getString("t"), files)
            }
        } catch (e: Exception) {
            if (!closed) status("Erro: ${e.message}")
        }
    }.start()

    // ---------- Arquivos ----------
    private inner class Meter(private val total: Long) {
        private var done = 0L
        private var last = 0L
        private val start = SystemClock.elapsedRealtime()
        private fun seconds() = maxOf(SystemClock.elapsedRealtime() - start, 1L) / 1000f
        fun add(n: Int) {
            done += n
            val now = SystemClock.elapsedRealtime()
            if (now - last > 250 || done == total) {
                last = now
                progress(if (total > 0) done.toFloat() / total else 1f, done / 1e6f / seconds())
            }
        }
        fun summary(count: Int) = "✅ %d arquivo(s), %.1f MB em %.1f s (%.1f MB/s)"
            .format(count, total / 1e6f, seconds(), total / 1e6f / seconds())
    }

    private fun info(uri: Uri): Pair<String, Long> {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(1)) return (it.getString(0) ?: "arquivo") to it.getLong(1)
        }
        throw IOException("Não foi possível ler o tamanho de um arquivo")
    }

    private fun sendFiles(out: DataOutputStream, input: DataInputStream, token: String, files: List<Uri>) {
        val list = files.map { info(it) }
        out.writeUTF(token)
        out.writeUTF(me.name)
        out.writeUTF(me.avatar)
        out.writeInt(list.size)
        list.forEach { out.writeUTF(it.first); out.writeLong(it.second) }
        out.flush()
        status("Enviando para ${input.readUTF()}…")
        val meter = Meter(list.sumOf { it.second })
        val buffer = ByteArray(CHUNK)
        files.zip(list).forEach { (uri, file) ->
            val hash = MessageDigest.getInstance("SHA-256")
            var left = file.second
            (app.contentResolver.openInputStream(uri) ?: throw IOException("Arquivo inacessível")).use { source ->
                while (left > 0) {
                    val n = source.read(buffer, 0, minOf(left, CHUNK.toLong()).toInt())
                    if (n < 0) throw IOException("Arquivo mudou durante o envio")
                    out.write(buffer, 0, n)
                    hash.update(buffer, 0, n)
                    left -= n
                    meter.add(n)
                }
            }
            out.write(hash.digest())
            out.flush()
            if (!input.readBoolean()) throw IOException("${file.first} chegou corrompido")
        }
        status(meter.summary(list.size))
    }

    private fun receiveFiles(input: DataInputStream, out: DataOutputStream) {
        val name = input.readUTF()
        val avatar = input.readUTF()
        val count = input.readInt()
        require(count in 1..1000)
        val list = List(count) { input.readUTF() to input.readLong() }
        out.writeUTF("${me.avatar} ${me.name}")
        out.flush()
        qr(null)
        status("Recebendo de $avatar $name…")
        val meter = Meter(list.sumOf { it.second })
        val buffer = ByteArray(CHUNK)
        val resolver = app.contentResolver
        list.forEach { (rawName, size) ->
            val fileName = rawName.substringAfterLast('/').substringAfterLast('\\')
            val type = MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(fileName.substringAfterLast('.', "").lowercase())
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, type ?: "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/FluxSend")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Não foi possível salvar")
            var ok = false
            try {
                val hash = MessageDigest.getInstance("SHA-256")
                (resolver.openOutputStream(uri) ?: throw IOException("Não foi possível salvar")).use { target ->
                    var left = size
                    while (left > 0) {
                        val n = input.read(buffer, 0, minOf(left, CHUNK.toLong()).toInt())
                        if (n < 0) throw EOFException("Conexão interrompida")
                        target.write(buffer, 0, n)
                        hash.update(buffer, 0, n)
                        left -= n
                        meter.add(n)
                    }
                }
                val expected = ByteArray(32).also { input.readFully(it) }
                ok = expected.contentEquals(hash.digest())
                out.writeBoolean(ok)
                out.flush()
                if (!ok) throw IOException("$fileName chegou corrompido")
            } finally {
                if (ok) resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                else resolver.delete(uri, null, null)
            }
        }
        status(meter.summary(count))
    }

    fun close() {
        closed = true
        main.removeCallbacksAndMessages(null)
        runCatching { server?.close() }
        runCatching { current?.close() }
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        channel?.let { p2p.removeGroup(it, null) }
    }
}
