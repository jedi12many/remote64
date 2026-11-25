package com.remote64

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

class UltimateClientTest {
    private lateinit var server: HttpServer
    private val seen = mutableListOf<String>()
    private var lastPassword: String? = null
    private var status = 200
    private var body = """{"errors":[]}"""

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            seen += "${ex.requestMethod} ${ex.requestURI}"
            lastPassword = ex.requestHeaders.getFirst("X-Password")
            val bytes = body.toByteArray()
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    private fun client(password: String = "") =
        UltimateClient("127.0.0.1:${server.address.port}", password)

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
        server.stop(0)
        val dead = UltimateClient("127.0.0.1:${server.address.port}", timeoutMs = 500)
        assertEquals(ApiResult.Ok(Unit), dead.send(MachineCommand.POWER_OFF))
        assertTrue(dead.send(MachineCommand.RESET) is ApiResult.Failed)
    }

    @Test
    fun normalizesAddresses() {
        assertEquals("http://192.168.1.64", UltimateClient.normalizeBaseUrl(" 192.168.1.64/ "))
        assertEquals("http://c64u.local", UltimateClient.normalizeBaseUrl("http://c64u.local"))
    }
}
