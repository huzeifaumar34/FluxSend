package com.fluxsend

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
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
private const val MAX_FILES = 10_000
private const val TIMEOUT = 60_000 // inclui o tempo de conferir um arquivo parcial grande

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
    private val progress: (Progress?) -> Unit,
    private val ended: (Outcome) -> Unit,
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
    @Volatile private var latest: Socket? = null
    @Volatile private var finished = false
    private val turn = Any()

    // ---------- Receptor ----------
    fun receive() {
        status("Abrindo o portal…")
        val ch = p2p.initialize(app, Looper.getMainLooper(), null) ?: return fail("Wi-Fi Direct indisponível")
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

    private fun create(ch: WifiP2pManager.Channel, ssid: String, pass: String, band: Int, tries: Int = 3) {
        if (closed) return
        val config = WifiP2pConfig.Builder().setNetworkName(ssid).setPassphrase(pass)
            .setGroupOperatingBand(band).build()
        p2p.createGroup(ch, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = waitGroup(ch, ssid, pass, 20)
            override fun onFailure(reason: Int) {
                if (reason == WifiP2pManager.BUSY && tries > 0) { // Wi-Fi ainda ligando
                    p2p.removeGroup(ch, null)
                    main.postDelayed({ create(ch, ssid, pass, band, tries - 1) }, 1500)
                } else if (band == WifiP2pConfig.GROUP_OWNER_BAND_5GHZ) {
                    status("5 GHz indisponível, tentando outra banda…")
                    create(ch, ssid, pass, WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
                } else fail("Falha ao criar o grupo ($reason). Desligue o hotspot, reinicie o Wi-Fi e tente de novo.")
            }
        })
    }

    private fun waitGroup(ch: WifiP2pManager.Channel, ssid: String, pass: String, tries: Int) {
        if (closed) return
        p2p.requestGroupInfo(ch) { group ->
            when {
                group != null -> serve(ssid, pass)
                tries > 0 -> main.postDelayed({ waitGroup(ch, ssid, pass, tries - 1) }, 300)
                else -> fail("O grupo não ficou pronto. Tente de novo.")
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
            val data = JSONObject().put("v", 3).put("s", ssid).put("p", pass).put("h", HOST)
                .put("o", s.localPort).put("t", token)
                .put("f", sha256(store.getCertificate(ALIAS).encoded)).toString()
            qr(data)
            status("Peça para o outro celular escanear")
            // Cada conexão tem a sua thread: uma nova tentativa derruba a antiga, que ficou presa
            while (!finished && !closed) {
                val c = try { s.accept() } catch (e: IOException) { if (finished) break else throw e }
                Thread { handle(c, token, data, s) }.start()
            }
        } catch (e: Exception) {
            if (!closed) fail(e.message)
        }
    }.start()

    private fun handle(c: Socket, token: String, data: String, s: ServerSocket) {
        var authed = false
        try {
            c.use {
                it.soTimeout = 15_000
                val input = DataInputStream(BufferedInputStream(it.getInputStream(), CHUNK))
                if (input.readUTF() != token) return
                authed = true
                it.soTimeout = TIMEOUT
                latest = c
                runCatching { current?.close() }
                synchronized(turn) {
                    if (latest !== c || finished || closed) return
                    current = c
                    receiveFiles(input, DataOutputStream(it.getOutputStream()))
                    finished = true
                }
                runCatching { s.close() }
                main.postDelayed({ channel?.let { ch -> p2p.removeGroup(ch, null) } }, 1500)
            }
        } catch (e: Exception) {
            if (authed && latest === c && !closed && !finished) { // mantém o portal aberto para retomar
                progress(null)
                qr(data)
                status((if (e is NoSpace) "${e.message}. Libere espaço" else "Transferência interrompida") +
                    ". No outro celular, toque em \"Tentar de novo\".")
            }
        }
    }

    private fun fail(message: String?) =
        ended(Outcome(false, "Não deu certo", message ?: "Conexão interrompida"))

    // ---------- Emissor ----------
    fun send(text: String, files: List<Item>) {
        try {
            val d = JSONObject(text)
            if (d.getInt("v") != 3) return fail("Atualize o FluxSend nos dois celulares")
            if (files.isEmpty()) return fail("Nenhum arquivo selecionado")
            // QR de celular traz a rede Wi-Fi Direct; o do computador usa o Wi-Fi atual
            val direct = d.has("s")
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (direct) request.setNetworkSpecifier(WifiNetworkSpecifier.Builder().setSsid(d.getString("s"))
                .setWpa2Passphrase(d.getString("p")).build())
            val cb = object : ConnectivityManager.NetworkCallback() {
                private var started = false
                override fun onAvailable(network: Network) {
                    if (!started) { started = true; transfer(network, d, files) }
                }
                override fun onLost(network: Network) { runCatching { current?.close() } }
                override fun onUnavailable() = fail(if (direct) "Não foi possível conectar"
                    else "Ligue o Wi-Fi na mesma rede do computador")
            }
            callback = cb
            status(if (direct) "Confirme a conexão no aviso do Android…" else "Conectando ao computador…")
            cm.requestNetwork(request.build(), cb, 60_000)
        } catch (e: Exception) {
            fail("QR inválido")
        }
    }

    private fun transfer(network: Network, d: JSONObject, files: List<Item>) = Thread {
        try {
            status("Preparando os arquivos…")
            val list = expand(files)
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
            raw.soTimeout = TIMEOUT
            raw.connect(InetSocketAddress(d.getString("h"), d.getInt("o")), 10_000)
            (tls.socketFactory.createSocket(raw, d.getString("h"), d.getInt("o"), true) as SSLSocket).use {
                it.startHandshake()
                sendFiles(DataOutputStream(it.outputStream), DataInputStream(it.inputStream),
                    d.getString("t"), list)
            }
        } catch (e: Exception) {
            if (!closed) fail(e.message)
        } finally {
            release() // devolve o Wi-Fi normal ao celular
        }
    }.start()

    private fun release() {
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
    }

    // ---------- Arquivos ----------
    private class NoSpace(message: String) : IOException(message)

    private fun missing(needed: Long, free: Long) =
        "precisa de %.2f GB e há %.2f GB livres".format(needed / 1e9, free / 1e9)

    private class Outgoing(val uri: Uri, val path: String, val size: Long, val stamp: Long)

    private inner class Meter(private val total: Long, private val count: Int) {
        private var done = 0L
        private var moved = 0L // bytes que de fato passaram pela rede
        private var last = SystemClock.elapsedRealtime()
        private var lastMoved = 0L
        private var speed = 0f
        private val start = last
        var index = 0
        var name = ""
        val bytes get() = moved
        val seconds get() = maxOf(SystemClock.elapsedRealtime() - start, 1L) / 1000f
        fun skip(n: Long) { done += n; report(true) }
        fun add(n: Int) { done += n; moved += n; report(false) }
        private fun report(force: Boolean) {
            val now = SystemClock.elapsedRealtime()
            val dt = now - last
            if (!force && dt < 200 && done < total) return
            if (dt >= 200) {
                val instant = (moved - lastMoved) / 1000f / dt
                speed = if (speed == 0f) instant else speed * 0.7f + instant * 0.3f
                last = now
                lastMoved = moved
            }
            progress(Progress(if (total > 0) done.toFloat() / total else 1f, speed, done, total, index, count, name))
        }
        fun outcome(verb: String, apps: List<AppPackage> = emptyList()) = Outcome(true, verb,
            "%d arquivo(s), %.1f MB em %.1f s (%.1f MB/s)".format(count, total / 1e6f, seconds, moved / 1e6f / seconds), apps)
    }

    private fun record(sent: Boolean, peer: String, names: List<String>, meter: Meter, ok: Boolean) =
        History.add(app, Entry(System.currentTimeMillis(), sent, peer, names.size, meter.bytes, meter.seconds, ok,
            names.take(3).joinToString { it.substringAfterLast('/') }))

    private fun realSize(uri: Uri, fallback: Long) = runCatching {
        app.contentResolver.openFileDescriptor(uri, "r")!!.use { it.statSize }
    }.getOrDefault(-1L).let { if (it >= 0) it else fallback }

    // Pastas viram a lista dos seus arquivos, com o caminho relativo
    private fun expand(items: List<Item>): List<Outgoing> {
        val out = mutableListOf<Outgoing>()
        items.forEach { item ->
            if (item.size < 0) {
                val root = File(item.uri.path!!)
                root.walkTopDown().filter { it.isFile && it.length() > 0 }.forEach {
                    val path = it.relativeTo(root.parentFile!!).invariantSeparatorsPath
                    out += Outgoing(Uri.fromFile(it), path, it.length(), it.lastModified() / 1000)
                    if (out.size > MAX_FILES) throw IOException("Mais de $MAX_FILES arquivos")
                }
            } else if (item.parts.isNotEmpty()) {
                // App dividido: chega como uma pasta "Nome.apks" com todos os APKs
                val dir = item.name.removeSuffix(".apk").replace('/', '_') + ".apks"
                item.parts.map(::File).forEach {
                    out += Outgoing(Uri.fromFile(it), "$dir/${it.name}", it.length(), it.lastModified() / 1000)
                }
            } else {
                val size = realSize(item.uri, item.size) // o índice de mídia pode estar desatualizado
                out += Outgoing(item.uri, item.name.replace('/', '_'), size, item.stamp)
            }
        }
        if (out.isEmpty()) throw IOException("As pastas escolhidas estão vazias")
        if (out.size > MAX_FILES) throw IOException("Mais de $MAX_FILES arquivos")
        return out
    }

    private fun open(uri: Uri) = app.contentResolver.openInputStream(uri) ?: throw IOException("Arquivo inacessível")

    private fun digest(source: InputStream, length: Long, hash: MessageDigest, buffer: ByteArray) {
        var left = length
        while (left > 0) {
            val n = source.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) throw IOException("Arquivo mudou durante o envio")
            hash.update(buffer, 0, n)
            left -= n
        }
    }

    private fun sendFiles(out: DataOutputStream, input: DataInputStream, token: String, list: List<Outgoing>) {
        out.writeUTF(token)
        out.writeUTF(me.name)
        out.writeUTF(me.avatar)
        out.writeInt(list.size)
        list.forEach { out.writeUTF(it.path); out.writeLong(it.size); out.writeLong(it.stamp) }
        out.flush()
        val peer = input.readUTF()
        if (!input.readBoolean()) throw IOException("Falta espaço no outro celular: " +
            missing(input.readLong(), input.readLong()))
        status("Enviando para $peer…")
        val meter = Meter(list.sumOf { it.size }, list.size)
        val buffer = ByteArray(CHUNK)
        var ok = false
        try {
            list.forEachIndexed { i, file ->
                meter.index = i + 1
                meter.name = file.path.substringAfterLast('/')
                val have = input.readLong()
                val theirs = if (have > 0) ByteArray(32).also { input.readFully(it) } else null
                var hash = MessageDigest.getInstance("SHA-256")
                var source = open(file.uri)
                try {
                    var from = 0L
                    if (theirs != null && have <= file.size) {
                        digest(source, have, hash, buffer)
                        if ((hash.clone() as MessageDigest).digest().contentEquals(theirs)) from = have
                        else { // o que está lá não é este arquivo: começa do zero
                            source.close()
                            source = open(file.uri)
                            hash = MessageDigest.getInstance("SHA-256")
                        }
                    }
                    out.writeLong(from)
                    meter.skip(from)
                    var left = file.size - from
                    while (left > 0) {
                        val n = source.read(buffer, 0, minOf(left, CHUNK.toLong()).toInt())
                        if (n < 0) throw IOException("Arquivo mudou durante o envio")
                        out.write(buffer, 0, n)
                        hash.update(buffer, 0, n)
                        left -= n
                        meter.add(n)
                    }
                    if (source.read() >= 0) throw IOException("${meter.name} mudou de tamanho durante o envio")
                } finally {
                    source.close()
                }
                out.write(hash.digest())
                out.flush()
                if (!input.readBoolean()) throw IOException("${meter.name} chegou corrompido")
            }
            ok = true
            runCatching { out.writeBoolean(true); out.flush() }
        } finally {
            record(true, peer, list.map { it.path }, meter, ok)
        }
        ended(meter.outcome("Enviado!"))
    }

    // Nada de "..", nomes vazios ou barras invertidas: o arquivo não sai de Download/FluxSend
    private fun safe(path: String) = path.replace('\\', '/').split('/')
        .filter { it.isNotBlank() && it != "." && it != ".." }
        .ifEmpty { listOf("arquivo") }

    private fun create(parts: List<String>): Uri {
        val fileName = parts.last()
        val type = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(fileName.substringAfterLast('.', "").lowercase())
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, type ?: "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH,
                (listOf("Download", "FluxSend") + parts.dropLast(1)).joinToString("/"))
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        return app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Não foi possível salvar")
    }

    private fun receiveFiles(input: DataInputStream, out: DataOutputStream) {
        val name = input.readUTF()
        input.readUTF() // avatar
        val count = input.readInt()
        require(count in 1..MAX_FILES)
        val list = List(count) { Triple(input.readUTF(), input.readLong(), input.readLong()) }
        require(list.all { it.second >= 0 })
        out.writeUTF(me.name)
        val resolver = app.contentResolver
        val saved = app.getSharedPreferences("resume", 0) // o que já chegou, inteiro ou em parte
        val seen = HashMap<String, Int>()
        val keys = list.map { (path, size, stamp) ->
            val base = "${safe(path).joinToString("/")}|$size|$stamp"
            "$base|${seen.merge(base, 1, Int::plus)}" // nomes repetidos no mesmo envio
        }
        // Confere o espaço antes de começar, descontando o que já chegou
        val needed = list.indices.sumOf { i ->
            val size = list[i].second
            val have = saved.getString(keys[i], null)?.let { realSize(Uri.parse(it), -1) } ?: -1L
            if (have in 0..size) size - have else size
        }
        val free = StatFs(Environment.getExternalStorageDirectory().path).availableBytes
        val fits = needed + 50_000_000 <= free
        out.writeBoolean(fits)
        if (!fits) { out.writeLong(needed); out.writeLong(free) }
        out.flush()
        if (!fits) {
            runCatching { input.read() } // deixa o outro lado ler o aviso antes de fechar
            throw NoSpace("Falta espaço: " + missing(needed, free))
        }
        qr(null)
        status("Recebendo de $name…")
        val meter = Meter(list.sumOf { it.second }, count)
        val buffer = ByteArray(CHUNK)
        val apks = LinkedHashMap<String, Pair<String, MutableList<Uri>>>()
        var ok = false
        try {
            list.forEachIndexed { i, (path, size, _) ->
                val parts = safe(path)
                meter.index = i + 1
                meter.name = parts.last()
                val key = keys[i]

                var uri = saved.getString(key, null)?.let(Uri::parse)
                var have = uri?.let { realSize(it, -1) } ?: -1L
                if (have < 0 || have > size) { uri = null; have = 0 }
                var hash = MessageDigest.getInstance("SHA-256")
                if (have > 0) open(uri!!).use { digest(it, have, hash, buffer) }
                out.writeLong(have)
                if (have > 0) out.write((hash.clone() as MessageDigest).digest())
                out.flush()

                val from = input.readLong()
                require(from == 0L || from == have)
                if (from == 0L) {
                    hash = MessageDigest.getInstance("SHA-256")
                    if (uri != null && have < size) resolver.delete(uri, null, null) // parcial inútil
                    uri = null
                }
                val target = uri ?: create(parts).also { saved.edit().putString(key, it.toString()).apply() }
                meter.skip(from)
                if (from < size || uri == null) {
                    val pfd = resolver.openFileDescriptor(target, "rw") ?: throw IOException("Não foi possível salvar")
                    ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { stream ->
                        stream.channel.truncate(from)
                        stream.channel.position(from)
                        var left = size - from
                        while (left > 0) {
                            val n = input.read(buffer, 0, minOf(left, CHUNK.toLong()).toInt())
                            if (n < 0) throw EOFException("Conexão interrompida")
                            stream.write(buffer, 0, n)
                            hash.update(buffer, 0, n)
                            left -= n
                            meter.add(n)
                        }
                    }
                }
                val expected = ByteArray(32).also { input.readFully(it) }
                val good = expected.contentEquals(hash.digest())
                if (!good) {
                    resolver.delete(target, null, null)
                    saved.edit().remove(key).apply()
                } else resolver.update(target, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                out.writeBoolean(good)
                out.flush()
                if (!good) throw IOException("${meter.name} chegou corrompido")
                if (meter.name.endsWith(".apk", true)) {
                    val dir = parts.getOrNull(parts.size - 2)?.takeIf { it.endsWith(".apks") }
                    val group = if (dir != null) parts.dropLast(1).joinToString("/") else parts.joinToString("/")
                    val label = dir?.removeSuffix(".apks") ?: meter.name.dropLast(4)
                    apks.getOrPut(group) { label to mutableListOf() }.second.add(target)
                }
            }
            ok = true
            runCatching { input.readBoolean() } // espera o outro lado confirmar antes de fechar
        } finally {
            record(false, name, list.map { it.first }, meter, ok)
        }
        val received = apks.values.map { AppPackage(it.first, it.second) }
        ReceivedApps.add(app, received)
        ended(meter.outcome("Recebido!", received))
    }

    fun close() {
        closed = true
        main.removeCallbacksAndMessages(null)
        // Fechar um socket TLS usa a rede, o que o Android proíbe na thread da tela
        val listening = server
        val open = current
        Thread {
            runCatching { listening?.close() }
            runCatching { open?.close() }
        }.start()
        release()
        channel?.let { p2p.removeGroup(it, null) }
    }
}
