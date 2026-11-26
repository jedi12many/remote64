package com.remote64

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class UdpReceiverTest {
    @Test
    fun receivesPacketsOnItsPortAndStops() {
        val got = CountDownLatch(1)
        var size = 0
        val r = UdpReceiver(0, "test", 2048) { _, len -> size = len; got.countDown() }
        r.start()
        val port = r.boundPort
        assertTrue(port > 0)
        DatagramSocket().use { it.send(DatagramPacket(ByteArray(780), 780, InetAddress.getLoopbackAddress(), port)) }
        assertTrue(got.await(3, TimeUnit.SECONDS))
        assertEquals(780, size)
        r.stop()
        assertEquals(-1, r.boundPort)
    }
}
