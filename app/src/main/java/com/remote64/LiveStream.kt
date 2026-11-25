package com.remote64

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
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
        val s = DatagramSocket(null).apply {
            reuseAddress = true
            receiveBufferSize = 1 shl 20
            soTimeout = 1000
            bind(InetSocketAddress(port))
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

    fun stop() {
        running = false
        socket?.close()
        socket = null
        thread = null
    }
}

/** Plays the audio stream: 2-byte sequence number, then 192 stereo 16-bit LE samples. */
class AudioPlayer {
    private val track: AudioTrack
    private val receiver: UdpReceiver

    init {
        val rate = 48000
        val format = AudioFormat.Builder()
            .setSampleRate(rate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(min, 768 * 16))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        receiver = UdpReceiver(VideoFrameAssembler.AUDIO_PORT, "audio", 2048) { data, len ->
            if (len > 2) track.write(data, 2, (len - 2) and 3.inv(), AudioTrack.WRITE_NON_BLOCKING)
        }
    }

    fun start() {
        receiver.start()
        track.play()
    }

    fun stop() {
        receiver.stop()
        try { track.stop() } catch (_: IllegalStateException) {}
        track.release()
    }
}
