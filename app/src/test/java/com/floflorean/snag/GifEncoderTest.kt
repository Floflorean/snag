package com.floflorean.snag

import com.floflorean.snag.engine.AnimatedGifEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Iterator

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

    @Test
    fun animatedGifEncoder_encodesAndDecodesRealVideoResolution() {
        val w = 480
        val h = 270
        val frames = 6
        val out = ByteArrayOutputStream()
        val encoder = AnimatedGifEncoder().apply {
            setRepeat(0)
            setDelay(70)
            setQuality(10)
        }

        assertTrue(encoder.start(out))
        val buf = IntArray(w * h)
        for (f in 0 until frames) {
            for (y in 0 until h) {
                val g = (y * 255) / h
                for (x in 0 until w) {
                    val r = (x + f * 40) % 256
                    val b = (255 - x / 2 + f * 25) and 0xFF
                    buf[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            assertTrue("Frame $f failed to encode", encoder.addFrame(buf, w, h))
        }
        assertTrue(encoder.finish())

        val gifBytes = out.toByteArray()
        assertTrue("Encoded 480x270 GIF should be substantial", gifBytes.size > 5_000)

        // Decode all frames via host JDK ImageIO (reflection over public interfaces because android.jar omits javax.imageio)
        val imageIoClass = Class.forName("javax.imageio.ImageIO")
        val imageReaderClass = Class.forName("javax.imageio.ImageReader")
        val imageInputStreamClass = Class.forName("javax.imageio.stream.ImageInputStream")
        val bufferedImageClass = Class.forName("java.awt.image.BufferedImage")

        val getReaders = imageIoClass.getMethod("getImageReadersByFormatName", String::class.java)
        val createStream = imageIoClass.getMethod("createImageInputStream", Any::class.java)

        @Suppress("UNCHECKED_CAST")
        val readers = getReaders.invoke(null, "gif") as Iterator<Any>
        assertTrue("No GIF ImageIO reader available", readers.hasNext())
        val reader = readers.next()
        val iis = createStream.invoke(null, ByteArrayInputStream(gifBytes) as InputStream)
        try {
            imageReaderClass.getMethod("setInput", Any::class.java).invoke(reader, iis)
            val count = imageReaderClass.getMethod("getNumImages", Boolean::class.javaPrimitiveType)
                .invoke(reader, true) as Int
            assertEquals("Expected all $frames frames to decode", frames, count)

            val readMethod = imageReaderClass.getMethod("read", Int::class.javaPrimitiveType)
            val getWidth = bufferedImageClass.getMethod("getWidth")
            val getHeight = bufferedImageClass.getMethod("getHeight")
            val getRgb = bufferedImageClass.getMethod("getRGB", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)

            for (i in 0 until count) {
                val img = readMethod.invoke(reader, i)
                assertEquals(w, getWidth.invoke(img) as Int)
                assertEquals(h, getHeight.invoke(img) as Int)
                val px = getRgb.invoke(img, w / 2, h / 2) as Int
                assertTrue("Center pixel should be opaque", ((px ushr 24) and 0xFF) == 0xFF)
            }
        } finally {
            iis?.let { imageInputStreamClass.getMethod("close").invoke(it) }
            imageReaderClass.getMethod("dispose").invoke(reader)
        }
    }
}
