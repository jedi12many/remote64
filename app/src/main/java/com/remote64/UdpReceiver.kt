package com.remote64

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketTimeoutException

/**
 * Receives the Ultimate's UDP data streams on this phone. Each stream runs on its
 * own thread; [stop] closes the sockets and ends the threads.
 */
class UdpReceiver(
    private val port: Int,
    private val name: String,
    private val packetSize: Int,
    private val onPacket: (ByteArray, Int) -> Unit,
) {
    @Volatile private var running = false
    private var socket: DatagramSocket? = null
    private var thread: Thread? = null

    /** Binds the port; throws if it can't. */
    fun start() {
        // Bind in the constructor; configuring an unbound socket first fails on some Android versions.
        val s = DatagramSocket(port)
        try {
            s.soTimeout = 1000
            try { s.receiveBufferSize = 1 shl 20 } catch (_: Exception) {}
        } catch (e: Exception) {
            s.close()
            throw e
        }
        socket = s
        running = true
        thread = Thread({
            val buf = ByteArray(packetSize)
            val packet = DatagramPacket(buf, buf.size)
            while (running) {
                try {
                    packet.length = buf.size
                    s.receive(packet)
                    onPacket(buf, packet.length)
                } catch (e: SocketTimeoutException) {
                    // keep waiting
                } catch (e: Exception) {
                    if (running) Thread.sleep(50) else break
                }
            }
        }, "remote64-$name").apply { isDaemon = true; start() }
    }

    /** The port actually bound (useful when 0 was asked for). */
    val boundPort: Int get() = socket?.localPort ?: -1

    fun stop() {
        running = false
        socket?.close()
        socket = null
        thread = null
    }
}
