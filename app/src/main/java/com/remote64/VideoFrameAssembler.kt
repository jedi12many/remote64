package com.remote64

/** The 16 VIC-II colours (a common measured palette), as ARGB. */
object C64Palette {
    val argb = intArrayOf(
        0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF68372B.toInt(), 0xFF70A4B2.toInt(),
        0xFF6F3D86.toInt(), 0xFF588D43.toInt(), 0xFF352879.toInt(), 0xFFB8C76F.toInt(),
        0xFF6F4F25.toInt(), 0xFF433900.toInt(), 0xFF9A6759.toInt(), 0xFF444444.toInt(),
        0xFF6C6C6C.toInt(), 0xFF9AD284.toInt(), 0xFF6C5EB5.toInt(), 0xFF959595.toInt(),
    )
}

/**
 * Rebuilds frames from the Ultimate's VIC video stream (UDP, default port 11000).
 *
 * Each datagram: 12-byte header (seq, frame, line [bit 15 = last packet of frame],
 * pixels per line = 384, lines per packet = 4, bits per pixel = 4, encoding = 0),
 * then 4-bit colour indices, low nibble first.
 *
 * [onFrame] receives the shared pixel buffer; copy it before returning.
 */
class VideoFrameAssembler(private val onFrame: (pixels: IntArray, width: Int, height: Int) -> Unit) {
    val pixels = IntArray(WIDTH * MAX_LINES)
    var framesCompleted = 0
        private set
    var packetsRejected = 0
        private set

    fun accept(data: ByteArray, length: Int) {
        if (length < HEADER) { packetsRejected++; return }
        val rawLine = u16(data, 4)
        val last = rawLine and 0x8000 != 0
        val line = rawLine and 0x7FFF
        val width = u16(data, 6)
        val linesPerPacket = data[8].toInt() and 0xFF
        val bitsPerPixel = data[9].toInt() and 0xFF
        val encoding = u16(data, 10)
        if (width != WIDTH || bitsPerPixel != 4 || encoding != 0 ||
            length < HEADER + linesPerPacket * WIDTH / 2
        ) { packetsRejected++; return }

        val pal = C64Palette.argb
        for (l in 0 until linesPerPacket) {
            val y = line + l
            if (y >= MAX_LINES) break
            var src = HEADER + l * (WIDTH / 2)
            var dst = y * WIDTH
            repeat(WIDTH / 2) {
                val b = data[src++].toInt()
                pixels[dst++] = pal[b and 0x0F]
                pixels[dst++] = pal[(b shr 4) and 0x0F]
            }
        }
        if (last) {
            framesCompleted++
            onFrame(pixels, WIDTH, minOf(line + linesPerPacket, MAX_LINES))
        }
    }

    private fun u16(d: ByteArray, at: Int) = (d[at].toInt() and 0xFF) or ((d[at + 1].toInt() and 0xFF) shl 8)

    companion object {
        const val WIDTH = 384
        const val MAX_LINES = 272
        const val HEADER = 12
        const val VIDEO_PORT = 11000
        const val AUDIO_PORT = 11001
    }
}
