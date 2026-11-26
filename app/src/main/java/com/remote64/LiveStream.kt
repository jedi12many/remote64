package com.remote64

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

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
