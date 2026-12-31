package dev.teleplex.app.hub

import java.net.Socket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class HubServerTest {

    private val server = HubServer(
        open = { if (it == "/") HubResponse(200, "text/html", "page".toByteArray()) else null },
        api = { HubResponse(200, "${it.method} ${it.path} ${it.query["key"]} ${String(it.body)}") },
        access = object : HubAccess {
            override fun allows(token: String) = token == "secret"
            override fun pair() = "secret"
        },
    )

    @AfterTest
    fun stop() = server.close()

    private fun send(line: String, code: String? = null, host: String = "127.0.0.1:${server.port}", body: String = ""): String =
        Socket("127.0.0.1", server.port).use { socket ->
            val head = "$line HTTP/1.1\r\nHost: $host\r\n" + (code?.let { "X-Code: $it\r\nX-Token: $it\r\n" } ?: "") + "Content-Length: ${body.length}\r\n\r\n"
            socket.getOutputStream().write((head + body).toByteArray())
            socket.getInputStream().readBytes().decodeToString()
        }

    private fun String.status() = split(' ')[1].toInt()

    @Test
    fun pageIsOpenButDataNeedsAToken() {
        assertContains(send("GET /"), "page")
        assertEquals(401, send("GET /api/titles").status())
        assertContains(send("POST /api/cover?key=m%3Adune", "secret", body = "hi"), "POST cover m:dune hi")
        assertEquals(404, send("GET /etc/passwd").status())
    }

    @Test
    fun otherHostNamesAreRefused() =
        assertEquals(403, send("GET /api/titles", "secret", host = "evil.example").status())

    @Test
    fun guessingLocksTheServer() {
        server.newCode()
        repeat(20) { send("POST /api/pair", "AAAAA$it") }
        assertEquals(423, send("POST /api/pair", server.code).status())
    }

    @Test
    fun pairingWorksOnlyWhileTheCodeIsShown() {
        assertEquals(403, send("POST /api/pair", "").status())
        server.newCode()
        val code = server.code
        assertContains(send("POST /api/pair", code.lowercase()), "secret")
        server.clearCode()
        assertEquals(403, send("POST /api/pair", code).status())
    }
}
