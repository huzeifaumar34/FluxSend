package com.fluxsend.desktop

import java.io.*
import java.net.*
import java.security.*
import java.util.Properties
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

private const val CHUNK = 256 * 1024
private const val MAX_FILES = 10_000
private const val TIMEOUT = 60_000

class Transfer(
    val fraction: Float, val speed: Float, val done: Long, val total: Long,
    val index: Int, val count: Int, val name: String,
)

interface Events {
    fun started(peer: String)
    fun progress(t: Transfer)
    fun finished(peer: String, count: Int, bytes: Long, seconds: Float)
    fun failed(message: String)
}

private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)

private fun random(n: Int): String {
    val abc = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
    val r = SecureRandom()
    return String(CharArray(n) { abc[r.nextInt(abc.length)] })
}

private val reserved = Regex("(?i)^(CON|PRN|AUX|NUL|COM\\d|LPT\\d)(\\..*)?$")

/** Caminho seguro dentro da pasta de destino, também válido no Windows. */
fun safe(path: String): List<String> = path.replace('\\', '/').split('/')
    .map { part ->
        part.map { if (it < ' ' || it in "<>:\"|?*") '_' else it }.joinToString("").trimEnd('.', ' ')
    }
    .filter { it.isNotBlank() }
    .map { if (reserved.matches(it)) "_$it" else it }
    .ifEmpty { listOf("arquivo") }

class Receiver(
    private val folder: File, private val name: String, private val events: Events,
    identity: KeyStore = newIdentity(),
) {
    private val partials = File(folder, ".parciais")
    private val records = File(partials, "recebidos.properties")
    private val token = random(20)
    private val server: ServerSocket
    private val fingerprint: String
    private val turn = Any()
    @Volatile private var current: Socket? = null
    @Volatile private var latest: Socket? = null
    @Volatile private var closed = false

    init {
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(identity, CharArray(0))
        val tls = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        server = tls.serverSocketFactory.createServerSocket(0)
        fingerprint = hex(sha256(identity.getCertificate(identity.aliases().nextElement()).encoded))
    }

    /** Sem "s" (nome de rede): o celular usa o Wi-Fi em que já está. */
    fun qr(host: String) =
        """{"v":3,"h":"$host","o":${server.localPort},"t":"$token","f":"$fingerprint"}"""

    fun start() = Thread {
        while (!closed) {
            val socket = try { server.accept() } catch (e: IOException) { break }
            Thread { handle(socket) }.apply { isDaemon = true }.start()
        }
    }.apply { isDaemon = true }.start()

    fun close() {
        closed = true
        runCatching { server.close() }
        runCatching { current?.close() }
    }

    private fun handle(socket: Socket) {
        var authed = false
        try {
            socket.use {
                it.soTimeout = 15_000
                val input = DataInputStream(BufferedInputStream(it.getInputStream(), CHUNK))
                if (input.readUTF() != token) return
                authed = true
                it.soTimeout = TIMEOUT
                latest = it
                runCatching { current?.close() } // uma nova tentativa derruba a que ficou presa
                synchronized(turn) {
                    if (latest !== it || closed) return
                    current = it
                    receive(input, DataOutputStream(BufferedOutputStream(it.getOutputStream())))
                }
            }
        } catch (e: Exception) {
            if (authed && latest === socket && !closed) events.failed(e.message ?: "Conexão interrompida")
        }
    }

    private fun load() = Properties().apply {
        if (records.isFile) records.inputStream().use { load(it) }
    }

    private fun remember(key: String, file: File) {
        val all = load()
        all[key] = file.absolutePath
        records.outputStream().use { all.store(it, null) }
    }

    private fun free(file: File): File {
        if (!file.exists()) return file
        var n = 1
        while (true) {
            val ext = if (file.extension.isEmpty()) "" else ".${file.extension}"
            val next = File(file.parentFile, "${file.nameWithoutExtension} ($n)$ext")
            if (!next.exists()) return next
            n++
        }
    }

    private fun digest(file: File, hash: MessageDigest, buffer: ByteArray) = file.inputStream().use {
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            hash.update(buffer, 0, n)
        }
    }

    private fun receive(input: DataInputStream, out: DataOutputStream) {
        val peer = input.readUTF()
        input.readUTF() // avatar
        val count = input.readInt()
        require(count in 1..MAX_FILES)
        val list = List(count) { Triple(input.readUTF(), input.readLong(), input.readLong()) }
        require(list.all { it.second >= 0 })
        if (!partials.isDirectory && !partials.mkdirs()) throw IOException("Não foi possível criar ${folder.path}")

        val seen = HashMap<String, Int>()
        val keys = list.map { (path, size, stamp) ->
            val base = "${safe(path).joinToString("/")}|$size|$stamp"
            "$base|${seen.merge(base, 1, Int::plus)}"
        }
        val done = load()
        fun partial(key: String) = File(partials, hex(sha256(key.toByteArray())))
        fun existing(key: String, size: Long): File? {
            val complete = done.getProperty(key)?.let(::File)
            if (complete != null && complete.isFile && complete.length() == size) return complete
            return partial(key).takeIf { it.isFile && it.length() <= size }
        }

        out.writeUTF(name)
        val needed = list.indices.sumOf { list[it].second - (existing(keys[it], list[it].second)?.length() ?: 0L) }
        val space = folder.usableSpace
        val fits = needed + 50_000_000 <= space
        out.writeBoolean(fits)
        if (!fits) { out.writeLong(needed); out.writeLong(space) }
        out.flush()
        if (!fits) {
            runCatching { input.read() }
            throw IOException("Falta espaço no computador: precisa de %.2f GB e há %.2f GB livres"
                .format(needed / 1e9, space / 1e9))
        }

        events.started(peer)
        val total = list.sumOf { it.second }
        var received = 0L
        var moved = 0L
        var speed = 0f
        val start = System.nanoTime()
        var last = start
        var lastMoved = 0L
        var index = 0
        var current = ""
        fun report(force: Boolean) {
            val now = System.nanoTime()
            val ms = (now - last) / 1_000_000
            if (!force && ms < 200) return
            if (ms >= 200) {
                val instant = (moved - lastMoved) / 1000f / ms
                speed = if (speed == 0f) instant else speed * 0.7f + instant * 0.3f
                last = now
                lastMoved = moved
            }
            events.progress(Transfer(if (total > 0) received.toFloat() / total else 1f, speed,
                received, total, index, count, current))
        }

        val buffer = ByteArray(CHUNK)
        list.forEachIndexed { i, (path, size, _) ->
            val parts = safe(path)
            index = i + 1
            current = parts.last()
            val key = keys[i]
            var file = existing(key, size)
            var have = file?.length() ?: 0L
            var hash = MessageDigest.getInstance("SHA-256")
            if (have > 0) digest(file!!, hash, buffer)
            out.writeLong(have)
            if (have > 0) out.write((hash.clone() as MessageDigest).digest())
            out.flush()

            val from = input.readLong()
            require(from == 0L || from == have)
            val complete = file != null && file.parentFile != partials && from == size && from > 0
            if (from == 0L) {
                hash = MessageDigest.getInstance("SHA-256")
                file = null
            }
            received += from
            report(true)
            val target = file ?: partial(key)
            if (!complete) RandomAccessFile(target, "rw").use { raf ->
                raf.setLength(from)
                raf.seek(from)
                var left = size - from
                while (left > 0) {
                    val n = input.read(buffer, 0, minOf(left, CHUNK.toLong()).toInt())
                    if (n < 0) throw EOFException("Conexão interrompida")
                    raf.write(buffer, 0, n)
                    hash.update(buffer, 0, n)
                    left -= n
                    received += n
                    moved += n
                    report(false)
                }
            }
            val expected = ByteArray(32).also { input.readFully(it) }
            val good = expected.contentEquals(hash.digest())
            if (!good) target.delete()
            else if (!complete) {
                val destination = free(parts.fold(folder) { dir, part -> File(dir, part) })
                destination.parentFile.mkdirs()
                if (!target.renameTo(destination)) throw IOException("Não foi possível salvar ${current}")
                remember(key, destination)
            }
            out.writeBoolean(good)
            out.flush()
            if (!good) throw IOException("$current chegou corrompido")
        }
        report(true)
        runCatching { input.readBoolean() }
        events.finished(peer, count, total, (System.nanoTime() - start) / 1e9f)
    }
}
