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

    private fun request(method: String, route: String): ApiResult<String> {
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
            if (method == "PUT") {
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
