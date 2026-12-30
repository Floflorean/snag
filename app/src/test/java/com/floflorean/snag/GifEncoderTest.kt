package com.floflorean.snag

import com.floflorean.snag.engine.AnimatedGifEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class GifEncoderTest {

    @Test
    fun animatedGifEncoder_writesValidLoopingGif89a() {
        val w = 16
        val h = 16
        val redFrame = IntArray(w * h) { 0xFFFF0000.toInt() }
        val blueFrame = IntArray(w * h) { i ->
            if ((i % w) < w / 2) 0xFF0EA5E9.toInt() else 0xFF111113.toInt()
        }

        val out = ByteArrayOutputStream()
        val encoder = AnimatedGifEncoder().apply {
            setRepeat(0)
            setDelay(80)
            setQuality(10)
        }

        assertTrue(encoder.start(out))
        assertTrue(encoder.addFrame(redFrame, w, h))
        assertTrue(encoder.addFrame(blueFrame, w, h))
        assertTrue(encoder.finish())

        val bytes = out.toByteArray()
        assertTrue("GIF output should be non-trivial", bytes.size > 100)

        // Header: "GIF89a"
        val header = String(bytes, 0, 6, Charsets.US_ASCII)
        assertEquals("GIF89a", header)

        // NETSCAPE2.0 infinite loop application extension
        val ascii = String(bytes, Charsets.ISO_8859_1)
        assertTrue("Missing NETSCAPE2.0 loop block", ascii.contains("NETSCAPE2.0"))

        // Graphic Control Extension (0x21 0xF9) should appear for each frame (2x)
        var gceCount = 0
        for (i in 0 until bytes.size - 1) {
            if (bytes[i] == 0x21.toByte() && bytes[i + 1] == 0xF9.toByte()) {
                gceCount++
            }
        }
        assertEquals(2, gceCount)

        // Image Descriptor (0x2C) should appear at least twice
        assertTrue("Expected at least two image descriptors", bytes.count { it == 0x2C.toByte() } >= 2)

        // Trailer byte must be 0x3B
        assertEquals(0x3B.toByte(), bytes.last())
    }
}
