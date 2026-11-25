package com.remote64

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import kotlin.concurrent.thread

class UltimateClientTest {
    private lateinit var server: ServerSocket
    private val seen = mutableListOf<String>()
    private var lastPassword: String? = null
    private var status = 200
    private var body = """{"errors":[]}"""

    /** Minimal one-request-per-connection HTTP server standing in for the C64U. */
    @Before
    fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (true) {
                val socket = try { server.accept() } catch (e: SocketException) { break }
                socket.use { s ->
                    val reader = s.getInputStream().bufferedReader()
                    val requestLine = reader.readLine() ?: return@use
                    val (method, path) = requestLine.split(" ")
                    var password: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val (name, value) = line.split(":", limit = 2).map { it.trim() }
                        if (name.equals("X-Password", ignoreCase = true)) password = value
                    }
                    synchronized(seen) { seen += "$method $path" }
                    lastPassword = password
                    val bytes = body.toByteArray()
                    val head = "HTTP/1.1 $status X\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    s.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
                }
            }
        }
    }

    @After
    fun stop() = server.close()

    private fun client(password: String = "") =
        UltimateClient("127.0.0.1:${server.localPort}", password)

    @Test
    fun sendsEachCommandAsPut() {
        for (cmd in MachineCommand.entries) {
            assertEquals(ApiResult.Ok(Unit), client().send(cmd))
        }
        assertEquals(
            listOf(
                "PUT /v1/machine:reset", "PUT /v1/machine:reboot", "PUT /v1/machine:pause",
                "PUT /v1/machine:resume", "PUT /v1/machine:menu_button", "PUT /v1/machine:poweroff",
            ),
            seen,
        )
    }

    @Test
    fun sendsPasswordHeaderOnlyWhenSet() {
        client().send(MachineCommand.RESET)
        assertEquals(null, lastPassword)
        client("secret").send(MachineCommand.RESET)
        assertEquals("secret", lastPassword)
    }

    @Test
    fun parsesInfo() {
        body = """{"product":"C64 Ultimate","firmware_version":"3.14","hostname":"c64u","errors":[]}"""
        assertEquals(ApiResult.Ok(DeviceInfo("C64 Ultimate", "3.14", "c64u")), client().info())
        assertEquals("GET /v1/info", seen.single())
    }

    @Test
    fun reportsForbiddenAsPasswordProblem() {
        status = 403
        val r = client().send(MachineCommand.RESET) as ApiResult.Failed
        assertTrue(r.message.contains("password"))
    }

    @Test
    fun reportsFirmwareErrors() {
        body = """{"errors":["Machine is not paused"]}"""
        assertEquals(ApiResult.Failed("Machine is not paused"), client().send(MachineCommand.RESUME))
    }

    @Test
    fun powerOffTreatsDroppedConnectionAsSuccess() {
        val port = server.localPort
        server.close()
        val dead = UltimateClient("127.0.0.1:$port", timeoutMs = 500)
        assertEquals(ApiResult.Ok(Unit), dead.send(MachineCommand.POWER_OFF))
        assertTrue(dead.send(MachineCommand.RESET) is ApiResult.Failed)
    }

    @Test
    fun normalizesAddresses() {
        assertEquals("http://192.168.1.64", UltimateClient.normalizeBaseUrl(" 192.168.1.64/ "))
        assertEquals("http://c64u.local", UltimateClient.normalizeBaseUrl("http://c64u.local"))
    }
}
