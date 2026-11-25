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
    private var lastContentType: String? = null
    private var lastBody: String = ""
    /** Optional per-path reply; falls back to [body]. */
    private var replies: Map<String, String> = emptyMap()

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
                    var contentType: String? = null
                    var length = 0
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val (name, value) = line.split(":", limit = 2).map { it.trim() }
                        when (name.lowercase()) {
                            "x-password" -> password = value
                            "content-type" -> contentType = value
                            "content-length" -> length = value.toInt()
                        }
                    }
                    val buf = CharArray(length)
                    var read = 0
                    while (read < length) {
                        val n = reader.read(buf, read, length - read)
                        if (n < 0) break
                        read += n
                    }
                    synchronized(seen) { seen += "$method $path" }
                    lastPassword = password
                    lastContentType = contentType
                    lastBody = String(buf, 0, read)
                    val bytes = (replies[path] ?: body).toByteArray()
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

    @Test
    fun listsConfigCategories() {
        body = """{"categories":["Drive A Settings","Audio Mixer"],"errors":[]}"""
        assertEquals(ApiResult.Ok(listOf("Drive A Settings", "Audio Mixer")), client().configCategories())
        assertEquals("GET /v1/configs", seen.single())
    }

    @Test
    fun readsCategoryItemsWithDetails() {
        body = """{"Drive A Settings":{
            "Drive":{"current":"Enabled","values":["Disabled","Enabled"],"default":"Enabled"},
            "Drive Bus ID":{"current":8,"min":8,"max":11,"format":"%d","default":8},
            "ROM for 1541 mode":{"current":"1541.rom","presets":["1541.rom","jiffy.rom"],"default":"1541.rom"},
            "Name":{"current":"c64u","default":""}
          },"errors":[]}"""
        val items = (client().configItems("Drive A Settings") as ApiResult.Ok).value.associateBy { it.name }
        assertEquals("GET /v1/configs/Drive%20A%20Settings/*", seen.single())

        assertEquals(ConfigItem.Kind.CHOICE, items.getValue("Drive").kind)
        assertEquals(listOf("Disabled", "Enabled"), items.getValue("Drive").choices)
        assertEquals("Enabled", items.getValue("Drive").current)

        val bus = items.getValue("Drive Bus ID")
        assertEquals(ConfigItem.Kind.NUMBER, bus.kind)
        assertEquals(8, bus.current)
        assertEquals(8 to 11, bus.min to bus.max)

        val rom = items.getValue("ROM for 1541 mode")
        assertEquals(ConfigItem.Kind.TEXT, rom.kind)
        assertEquals(listOf("1541.rom", "jiffy.rom"), rom.choices)

        assertEquals(ConfigItem.Kind.TEXT, items.getValue("Name").kind)
    }

    @Test
    fun setsConfigWithExactNamesAsJson() {
        assertEquals(ApiResult.Ok(Unit), client().setConfig("Drive A Settings", "Drive Bus ID", 9))
        assertEquals("POST /v1/configs", seen.single())
        assertEquals("application/json", lastContentType)
        val sent = org.json.JSONObject(lastBody)
        assertEquals(9, sent.getJSONObject("Drive A Settings").getInt("Drive Bus ID"))

        client().setConfig("Drive A Settings", "Drive", "Disabled")
        assertEquals("Disabled", org.json.JSONObject(lastBody).getJSONObject("Drive A Settings").getString("Drive"))
    }

    @Test
    fun reportsRejectedConfigValue() {
        status = 400
        body = """{"errors":["Value 12 is outside of the allowable range (8-11)"]}"""
        assertEquals(
            ApiResult.Failed("Value 12 is outside of the allowable range (8-11)"),
            client().setConfig("Drive A Settings", "Drive Bus ID", 12),
        )
    }

    @Test
    fun flashCommands() {
        client().saveConfigToFlash()
        client().loadConfigFromFlash()
        client().resetConfigToDefault()
        assertEquals(
            listOf("PUT /v1/configs:save_to_flash", "PUT /v1/configs:load_from_flash", "PUT /v1/configs:reset_to_default"),
            seen,
        )
    }

    @Test
    fun encodesCategoryPaths() {
        assertEquals("Drive%20A%20Settings", UltimateClient.pathPattern("Drive A Settings"))
        assertEquals("A*B%26C", UltimateClient.pathPattern("A/B&C"))
    }

    @Test
    fun startsAndStopsStreams() {
        client().startStream("video", "192.168.1.20:11000")
        client().stopStream("video")
        assertEquals(
            listOf("PUT /v1/streams/video:start?ip=192.168.1.20:11000", "PUT /v1/streams/video:stop"),
            seen,
        )
    }

    @Test
    fun findsLocalAddressTowardsDevice() {
        assertEquals("127.0.0.1", client().localAddressTowardsDevice())
    }
}
