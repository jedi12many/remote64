package com.remote64

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoFrameAssemblerTest {
    private fun packet(line: Int, last: Boolean, fill: (x: Int, y: Int) -> Int): ByteArray {
        val w = VideoFrameAssembler.WIDTH
        val data = ByteArray(12 + 4 * w / 2)
        val l = line or (if (last) 0x8000 else 0)
        data[4] = l.toByte(); data[5] = (l shr 8).toByte()
        data[6] = (w and 0xFF).toByte(); data[7] = (w shr 8).toByte()
        data[8] = 4; data[9] = 4
        for (y in 0 until 4) for (x in 0 until w step 2) {
            val lo = fill(x, line + y) and 15
            val hi = fill(x + 1, line + y) and 15
            data[12 + y * w / 2 + x / 2] = (lo or (hi shl 4)).toByte()
        }
        return data
    }

    @Test
    fun decodesNibblesLowFirstAndReportsFrameOnLastPacket() {
        val frames = mutableListOf<Pair<Int, Int>>()
        val a = VideoFrameAssembler { _, w, h -> frames += w to h }
        val colour = { x: Int, y: Int -> (x + y) % 16 }
        for (line in 0 until 272 step 4) {
            val p = packet(line, last = line == 268, fill = colour)
            a.accept(p, p.size)
        }
        assertEquals(listOf(384 to 272), frames)
        val pal = C64Palette.argb
        assertEquals(pal[0], a.pixels[0])
        assertEquals(pal[1], a.pixels[1])
        assertEquals(pal[(5 + 100) % 16], a.pixels[100 * 384 + 5])
    }

    @Test
    fun ntscFrameIs240LinesHigh() {
        var height = 0
        val a = VideoFrameAssembler { _, _, h -> height = h }
        val p = packet(236, last = true) { _, _ -> 6 }
        a.accept(p, p.size)
        assertEquals(240, height)
    }

    @Test
    fun rejectsShortOrUnknownPackets() {
        val a = VideoFrameAssembler { _, _, _ -> error("no frame expected") }
        a.accept(ByteArray(5), 5)
        val p = packet(0, last = true) { _, _ -> 0 }
        p[10] = 1 // RLE encoding, not supported
        a.accept(p, p.size)
        assertEquals(2, a.packetsRejected)
    }
}
