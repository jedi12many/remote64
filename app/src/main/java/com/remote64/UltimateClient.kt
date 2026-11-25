package com.remote64

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Machine commands from the Ultimate firmware REST API (firmware 3.11+). */
enum class MachineCommand(val route: String, val label: String) {
    RESET("machine:reset", "Reset"),
    REBOOT("machine:reboot", "Reboot"),
    PAUSE("machine:pause", "Pause"),
    RESUME("machine:resume", "Resume"),
    MENU("machine:menu_button", "Menu"),
    POWER_OFF("machine:poweroff", "Power off"),
}

data class DeviceInfo(
    val product: String,
    val firmware: String,
    val hostname: String,
)

/** One setting as reported by GET /v1/configs/<category>/<item>. */
data class ConfigItem(
    val name: String,
    val current: Any,
    val kind: Kind,
    val choices: List<String> = emptyList(),
    val min: Int? = null,
    val max: Int? = null,
    val default: Any? = null,
) {
    enum class Kind { CHOICE, NUMBER, TEXT }

    val display: String get() = current.toString()

    companion object {
        fun parse(name: String, raw: Any): ConfigItem {
            if (raw !is JSONObject) {
                // Plain value (category listing without details).
                return if (raw is Number) ConfigItem(name, raw.toInt(), Kind.NUMBER)
                else ConfigItem(name, raw.toString(), Kind.TEXT)
            }
            val current = raw.opt("current") ?: ""
            val default = raw.opt("default")
            raw.optJSONArray("values")?.let { arr ->
                return ConfigItem(
                    name, current.toString(), Kind.CHOICE,
                    choices = (0 until arr.length()).map { arr.getString(it) }.distinct(),
                    default = default,
                )
            }
            if (raw.has("min") && raw.has("max")) {
                return ConfigItem(
                    name, (current as? Number)?.toInt() ?: current.toString().toIntOrNull() ?: 0, Kind.NUMBER,
                    min = raw.optInt("min"), max = raw.optInt("max"), default = default,
                )
            }
            val presets = raw.optJSONArray("presets")
            return ConfigItem(
                name, current.toString(), Kind.TEXT,
                choices = presets?.let { p -> (0 until p.length()).map { p.getString(it) } } ?: emptyList(),
                default = default,
            )
        }
    }
}

sealed class ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>()
    data class Failed(val message: String) : ApiResult<Nothing>()
}

/**
 * Talks to a C64 Ultimate / Ultimate 64 over plain HTTP on the local network.
 * The network password, if one is set on the device, goes in the X-Password header.
 */
class UltimateClient(
    host: String,
    private val password: String = "",
    private val timeoutMs: Int = 4000,
) {
    private val baseUrl: String = normalizeBaseUrl(host)

    fun info(): ApiResult<DeviceInfo> = request("GET", "info").let { result ->
        when (result) {
            is ApiResult.Failed -> result
            is ApiResult.Ok -> try {
                val json = JSONObject(result.value)
                ApiResult.Ok(
                    DeviceInfo(
                        product = json.optString("product", "Ultimate"),
                        firmware = json.optString("firmware_version", "?"),
                        hostname = json.optString("hostname", ""),
                    )
                )
            } catch (e: Exception) {
                ApiResult.Failed("Unexpected reply from device")
            }
        }
    }

    fun send(command: MachineCommand): ApiResult<Unit> =
        when (val result = request("PUT", command.route)) {
            is ApiResult.Ok -> ApiResult.Ok(Unit)
            is ApiResult.Failed ->
                // Power off usually cuts the connection before a reply arrives.
                if (command == MachineCommand.POWER_OFF && result.message.startsWith(NETWORK_PREFIX)) {
                    ApiResult.Ok(Unit)
                } else {
                    result
                }
        }

    // ---- Data streams (video / audio sent over UDP to this phone) ----

    /** Starts stream [name] ("video" or "audio") towards [destination] ("ip:port"). */
    fun startStream(name: String, destination: String): ApiResult<Unit> =
        unit(request("PUT", "streams/$name:start?ip=$destination"))

    fun stopStream(name: String): ApiResult<Unit> = unit(request("PUT", "streams/$name:stop"))

    /** This phone's own address on the network that leads to the C64U. */
    fun localAddressTowardsDevice(): String? = try {
        val host = URL(baseUrl).host
        java.net.DatagramSocket().use { s ->
            s.connect(java.net.InetAddress.getByName(host), 80)
            s.localAddress?.hostAddress?.takeIf { it != "0.0.0.0" }
        }
    } catch (e: Exception) {
        null
    }

    // ---- Configuration (the same settings as the Ultimate menu) ----

    fun configCategories(): ApiResult<List<String>> = when (val r = request("GET", "configs")) {
        is ApiResult.Failed -> r
        is ApiResult.Ok -> try {
            val arr = JSONObject(r.value).getJSONArray("categories")
            ApiResult.Ok((0 until arr.length()).map { arr.getString(it) })
        } catch (e: Exception) {
            ApiResult.Failed("Unexpected reply from device")
        }
    }

    /** All items of one category, with their allowed values. */
    fun configItems(category: String): ApiResult<List<ConfigItem>> =
        when (val r = request("GET", "configs/${pathPattern(category)}/*")) {
            is ApiResult.Failed -> r
            is ApiResult.Ok -> try {
                val root = JSONObject(r.value)
                val cat = root.optJSONObject(category)
                    ?: root.keys().asSequence().filter { it != "errors" }
                        .firstNotNullOfOrNull { root.optJSONObject(it) }
                    ?: JSONObject()
                ApiResult.Ok(cat.keys().asSequence().map { name -> ConfigItem.parse(name, cat.get(name)) }.toList())
            } catch (e: Exception) {
                ApiResult.Failed("Unexpected reply from device")
            }
        }

    /** Sets one item by exact name. [value] is an Int for numeric items, otherwise a String. */
    fun setConfig(category: String, item: String, value: Any): ApiResult<Unit> {
        val body = JSONObject().put(category, JSONObject().put(item, value)).toString()
        return when (val r = request("POST", "configs", body)) {
            is ApiResult.Ok -> ApiResult.Ok(Unit)
            is ApiResult.Failed -> r
        }
    }

    fun saveConfigToFlash(): ApiResult<Unit> = unit(request("PUT", "configs:save_to_flash"))
    fun loadConfigFromFlash(): ApiResult<Unit> = unit(request("PUT", "configs:load_from_flash"))
    fun resetConfigToDefault(): ApiResult<Unit> = unit(request("PUT", "configs:reset_to_default"))

    private fun unit(r: ApiResult<String>): ApiResult<Unit> = when (r) {
        is ApiResult.Ok -> ApiResult.Ok(Unit)
        is ApiResult.Failed -> r
    }

    private fun request(method: String, route: String, jsonBody: String? = null): ApiResult<String> {
        val conn = try {
            URL("$baseUrl/v1/$route").openConnection() as HttpURLConnection
        } catch (e: Exception) {
            return ApiResult.Failed("Invalid address: $baseUrl")
        }
        return try {
            conn.requestMethod = method
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.useCaches = false
            if (password.isNotEmpty()) conn.setRequestProperty("X-Password", password)
            if (jsonBody != null) {
                val bytes = jsonBody.toByteArray(Charsets.UTF_8)
                // The firmware compares the content type exactly, so no charset suffix.
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            } else if (method == "PUT") {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(0)
                conn.outputStream.close()
            }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            when {
                code == 403 -> ApiResult.Failed("Wrong or missing network password")
                code !in 200..299 -> ApiResult.Failed(errorsFrom(body) ?: "Device returned HTTP $code")
                else -> errorsFrom(body)?.let { ApiResult.Failed(it) } ?: ApiResult.Ok(body)
            }
        } catch (e: IOException) {
            ApiResult.Failed("$NETWORK_PREFIX ${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val NETWORK_PREFIX = "Can't reach device:"

        fun normalizeBaseUrl(host: String): String {
            var h = host.trim().trimEnd('/')
            if (!h.startsWith("http://") && !h.startsWith("https://")) h = "http://$h"
            return h
        }

        /**
         * Percent-encodes a category name for the URL path. The firmware matches path
         * parts as patterns, so a '/' inside a name is replaced by the '*' wildcard.
         */
        fun pathPattern(name: String): String = buildString {
            for (b in name.replace('/', '*').toByteArray(Charsets.UTF_8)) {
                val c = b.toInt() and 0xFF
                if (c.toChar().isLetterOrDigit() && c < 0x80 || c.toChar() in "-._~*") append(c.toChar())
                else append('%').append("%02X".format(c))
            }
        }

        /** Joins the firmware's "errors" array, or null when there are none. */
        fun errorsFrom(body: String): String? = try {
            val arr = JSONObject(body).optJSONArray("errors")
            if (arr == null || arr.length() == 0) null
            else (0 until arr.length()).joinToString("; ") { arr.getString(it) }
        } catch (e: Exception) {
            null
        }
    }
}
