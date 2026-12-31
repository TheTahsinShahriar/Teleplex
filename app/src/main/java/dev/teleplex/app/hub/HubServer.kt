package dev.teleplex.app.hub

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.BindException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger

class HubRequest(val method: String, val path: String, val query: Map<String, String>, val body: ByteArray, /** The Plex mode PIN, when the page was asked for it. */ val pin: String = "") {
    /** A backup on its way in, which is too big to hold in [body]. */
    var upload: InputStream? = null
    var password: String = ""
}

class HubResponse(val status: Int, val type: String, val body: ByteArray) {
    /** Writes the answer as it goes, in place of [body]. The closed connection marks its end. */
    var stream: ((OutputStream) -> Unit)? = null
    constructor(status: Int, json: String) : this(status, "application/json; charset=utf-8", json.toByteArray())
}

/** Which phones may use the page. */
interface HubAccess {
    fun allows(token: String): Boolean
    /** Adds a phone and returns its token. */
    fun pair(): String
}

internal fun sameText(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

/**
 * The small web server behind the phone page. Everything under /api needs a token, which a
 * phone gets once by sending the code shown on the TV.
 */
class HubServer(
    private val open: (path: String) -> HubResponse?,
    private val api: (HubRequest) -> HubResponse,
    private val access: HubAccess,
) : Closeable {

    /** The pairing code, empty while pairing is closed. */
    @Volatile
    var code: String = ""
        private set

    fun newCode() {
        val random = SecureRandom()
        code = String(CharArray(6) { ALPHABET[random.nextInt(ALPHABET.length)] })
        wrongCodes.set(0)
    }

    fun clearCode() {
        code = ""
    }

    private val wrongCodes = AtomicInteger()
    private val workers = Executors.newFixedThreadPool(6)
    private val socket = listen()
    val port: Int get() = socket.localPort

    init {
        Thread({ accept() }, "hub").apply { isDaemon = true }.start()
    }

    private fun listen(): ServerSocket {
        for (port in 8080..8089) {
            try {
                return ServerSocket(port)
            } catch (e: BindException) {
                continue
            }
        }
        return ServerSocket(0)
    }

    private fun accept() {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                return
            }
            try {
                workers.execute { client.use(::serve) }
            } catch (e: RejectedExecutionException) {
                client.close()
            }
        }
    }

    private fun serve(client: Socket) {
        try {
            client.soTimeout = 15_000
            val response = answer(BufferedInputStream(client.getInputStream()))
            val head = listOfNotNull(
                "HTTP/1.1 ${response.status} ${if (response.status < 400) "OK" else "Error"}",
                "Content-Type: ${response.type}",
                "Content-Length: ${response.body.size}".takeIf { response.stream == null },
                "Connection: close",
                "Cache-Control: no-store",
                "X-Content-Type-Options: nosniff",
                "X-Frame-Options: DENY",
                "Referrer-Policy: no-referrer",
                "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
                    "font-src 'self'; connect-src 'self'; img-src 'self' data: blob:; manifest-src 'self'",
            ).joinToString("\r\n", postfix = "\r\n\r\n")
            client.getOutputStream().apply {
                write(head.toByteArray())
                response.stream?.invoke(this) ?: write(response.body)
                flush()
            }
        } catch (e: IOException) {
            // The phone went away; there's nobody to tell.
        }
    }

    private fun answer(input: InputStream): HubResponse {
        val request = input.line()?.split(' ') ?: return error(400, "Bad request")
        if (request.size < 3) return error(400, "Bad request")
        val headers = HashMap<String, String>()
        while (true) {
            val line = input.line() ?: return error(400, "Bad request")
            if (line.isEmpty()) break
            if (headers.size > 60) return error(400, "Bad request")
            headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim()
        }
        // Only ever reached by address, so a web page elsewhere can't point its own name at the TV.
        if (!IP_HOST.matches(headers["host"].orEmpty())) return error(403, "Open this page by the address shown on the TV.")
        val path = request[1].substringBefore('?')
        if (!path.startsWith("/api/")) {
            return (if (request[0] == "GET") open(path) else null) ?: error(404, "Not found")
        }
        if (path == "/api/pair" && request[0] == "POST") return pair(headers["x-code"].orEmpty().uppercase())
        if (!access.allows(headers["x-token"].orEmpty())) return error(401, "Connect to the TV first.")
        if (path == "/api/restore" && request[0] == "POST") {
            val size = headers["content-length"]?.toLongOrNull() ?: return error(400, "Bad request")
            val call = HubRequest("POST", "restore", emptyMap(), ByteArray(0), headers["x-pin"].orEmpty())
            call.upload = Limited(input, size)
            call.password = try {
                URLDecoder.decode(headers["x-password"].orEmpty(), "UTF-8")
            } catch (e: IllegalArgumentException) {
                return error(400, "Bad request")
            }
            return try {
                api(call).also {
                    // Read what's left, or the phone never gets to the answer.
                    val rest = ByteArray(8192)
                    while (call.upload!!.read(rest) >= 0) Unit
                }
            } catch (e: Exception) {
                error(500, "Something went wrong on the TV.")
            }
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length !in 0..MAX_BODY) return error(413, "That file is over 12 MB.")
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = input.read(body, read, length - read)
            if (count < 0) return error(400, "The upload stopped early.")
            read += count
        }
        return try {
            val query = request[1].substringAfter('?', "").split('&').filter { '=' in it }
                .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            api(HubRequest(request[0], path.removePrefix("/api/"), query, body, headers["x-pin"].orEmpty()))
        } catch (e: Exception) {
            error(500, "Something went wrong on the TV.")
        }
    }

    /** Stops at the end of the upload, where the socket would wait for more. */
    private class Limited(private val input: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int = if (left <= 0) -1 else input.read().also { if (it >= 0) left-- }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            return input.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
        }
    }

    @Synchronized
    private fun pair(sent: String): HubResponse = when {
        code.isEmpty() -> error(403, "On the TV, open Settings, Library, then Phone and laptop to get a code.")
        wrongCodes.get() >= MAX_WRONG -> error(423, "Too many wrong codes. Close and reopen the phone screen on the TV.")
        !sameText(sent, code) -> {
            wrongCodes.incrementAndGet()
            error(401, "That code isn't right. Check the TV.")
        }
        else -> HubResponse(200, """{"token":"${access.pair()}"}""")
    }

    private fun InputStream.line(): String? {
        val out = StringBuilder()
        while (true) {
            val c = read()
            if (c < 0 || out.length > 8192) return null
            if (c == '\n'.code) return out.toString().trimEnd('\r')
            out.append(c.toChar())
        }
    }

    override fun close() {
        socket.close()
        workers.shutdown()
    }

    companion object {
        /** No letters or digits that look alike. */
        private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        private const val MAX_WRONG = 20
        private const val MAX_BODY = 12 shl 20
        private val IP_HOST = Regex("""\d{1,3}(\.\d{1,3}){3}(:\d+)?""")

        fun error(status: Int, message: String) = HubResponse(status, """{"error":"$message"}""")

        /** The TV's address on the home network, or null when it isn't on one. */
        fun address(): String? = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { if (it.name.startsWith("eth")) 0 else if (it.name.startsWith("wlan")) 1 else 2 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        } catch (e: IOException) {
            null
        }
    }
}
