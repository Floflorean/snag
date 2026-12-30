package com.floflorean.snag.engine

import java.io.IOException
import java.io.OutputStream
import kotlin.math.abs

/**
 * Pure Kotlin GIF89a animated encoder using NeuQuant 256-color quantization
 * and standard variable-width LZW compression.
 *
 * Zero Android dependencies so it stays 100% JVM unit-testable and keeps the APK tiny.
 */
class AnimatedGifEncoder {

    private var width = 0
    private var height = 0
    private var repeat = 0 // 0 = loop forever, -1 = no repeat
    private var delayCs = 8 // centiseconds (1/100s) per frame
    private var sampleFactor = 10 // 1 (best quality) .. 30 (fastest)
    private var firstFrame = true
    private var started = false
    private var out: OutputStream? = null

    fun setRepeat(iter: Int) {
        if (iter >= 0) {
            repeat = iter
        }
    }

    fun setDelay(ms: Int) {
        delayCs = (ms / 10f).toInt().coerceAtLeast(2)
    }

    fun setQuality(quality: Int) {
        sampleFactor = quality.coerceIn(1, 30)
    }

    @Throws(IOException::class)
    fun start(outputStream: OutputStream): Boolean {
        out = outputStream
        firstFrame = true
        started = try {
            writeAscii("GIF89a")
            true
        } catch (_: IOException) {
            false
        }
        return started
    }

    @Throws(IOException::class)
    fun addFrame(argbPixels: IntArray, frameWidth: Int, frameHeight: Int): Boolean {
        val os = out ?: return false
        if (!started || frameWidth <= 0 || frameHeight <= 0 || argbPixels.size < frameWidth * frameHeight) {
            return false
        }

        if (firstFrame) {
            width = frameWidth
            height = frameHeight
            writeLogicalScreenDescriptor(os)
            if (repeat >= 0) {
                writeNetscapeExtension(os)
            }
        }

        val pixelCount = frameWidth * frameHeight
        val bgr = ByteArray(pixelCount * 3)
        var bi = 0
        for (i in 0 until pixelCount) {
            val c = argbPixels[i]
            bgr[bi++] = (c and 0xFF).toByte()          // B
            bgr[bi++] = ((c shr 8) and 0xFF).toByte()  // G
            bgr[bi++] = ((c shr 16) and 0xFF).toByte() // R
        }

        val quant = NeuQuant(bgr, bgr.size, sampleFactor)
        val colorTab = quant.process()
        // Swap BGR -> RGB for GIF local color table
        var ci = 0
        while (ci < colorTab.size) {
            val tmp = colorTab[ci]
            colorTab[ci] = colorTab[ci + 2]
            colorTab[ci + 2] = tmp
            ci += 3
        }

        val indexedPixels = ByteArray(pixelCount)
        var pi = 0
        for (i in 0 until pixelCount) {
            val b = bgr[pi++].toInt() and 0xFF
            val g = bgr[pi++].toInt() and 0xFF
            val r = bgr[pi++].toInt() and 0xFF
            indexedPixels[i] = quant.map(b, g, r).toByte()
        }

        writeGraphicControlExtension(os)
        writeImageDescriptor(os, frameWidth, frameHeight)
        os.write(colorTab, 0, colorTab.size)
        LzwEncoder(frameWidth, frameHeight, indexedPixels, colorDepth = 8).encode(os)

        firstFrame = false
        return true
    }

    @Throws(IOException::class)
    fun finish(): Boolean {
        val os = out ?: return false
        if (!started) return false
        started = false
        val ok = try {
            os.write(0x3B) // GIF trailer
            os.flush()
            true
        } catch (_: IOException) {
            false
        }
        out = null
        firstFrame = true
        return ok
    }

    private fun writeLogicalScreenDescriptor(os: OutputStream) {
        writeShort(os, width)
        writeShort(os, height)
        // Global Color Table flag = 0, Color Resolution = 7 (8-bit), Sort = 0, Size = 0
        os.write(0x70)
        os.write(0) // background color index
        os.write(0) // pixel aspect ratio
    }

    private fun writeNetscapeExtension(os: OutputStream) {
        os.write(0x21) // Extension introducer
        os.write(0xFF) // Application extension label
        os.write(11)   // Block size
        writeAscii("NETSCAPE2.0")
        os.write(3)    // Sub-block size
        os.write(1)    // Loop sub-block ID
        writeShort(os, repeat) // 0 = infinite loop
        os.write(0)    // Block terminator
    }

    private fun writeGraphicControlExtension(os: OutputStream) {
        os.write(0x21) // Extension introducer
        os.write(0xF9) // Graphic Control label
        os.write(4)    // Block size
        os.write(0x04) // Disposal = do not dispose (restore none), no transparency
        writeShort(os, delayCs)
        os.write(0)    // Transparent color index (unused)
        os.write(0)    // Block terminator
    }

    private fun writeImageDescriptor(os: OutputStream, w: Int, h: Int) {
        os.write(0x2C) // Image separator
        writeShort(os, 0) // left
        writeShort(os, 0) // top
        writeShort(os, w)
        writeShort(os, h)
        // Local Color Table flag = 1, Interlace = 0, Sort = 0, LCT size = 7 (256 colors)
        os.write(0x87)
    }

    private fun writeAscii(s: String) {
        val os = out ?: return
        for (ch in s) {
            os.write(ch.code and 0xFF)
        }
    }

    private fun writeShort(os: OutputStream, value: Int) {
        os.write(value and 0xFF)
        os.write((value shr 8) and 0xFF)
    }
}

/**
 * NeuQuant Neural-Net Quantization Algorithm (Anthony Dekker, 1994).
 * Maps 24-bit BGR pixel data to an optimal 256-color palette.
 */
private class NeuQuant(
    private val thepicture: ByteArray,
    private val lengthcount: Int,
    sample: Int
) {
    private val samplefac = sample.coerceIn(1, 30)
    private val network = Array(NETSIZE) { IntArray(4) }
    private val netindex = IntArray(256)
    private val bias = IntArray(NETSIZE)
    private val freq = IntArray(NETSIZE)
    private val radpower = IntArray(INITRAD)

    init {
        for (i in 0 until NETSIZE) {
            val p = network[i]
            val v = (i shl (NETBIASSHIFT + 8)) / NETSIZE
            p[0] = v
            p[1] = v
            p[2] = v
            freq[i] = INTBIAS / NETSIZE
            bias[i] = 0
        }
    }

    fun process(): ByteArray {
        learn()
        unbiasnet()
        inxbuild()
        return colorMap()
    }

    fun colorMap(): ByteArray {
        val map = ByteArray(3 * NETSIZE)
        val index = IntArray(NETSIZE)
        for (i in 0 until NETSIZE) {
            index[network[i][3]] = i
        }
        var k = 0
        for (i in 0 until NETSIZE) {
            val j = index[i]
            map[k++] = network[j][0].toByte()
            map[k++] = network[j][1].toByte()
            map[k++] = network[j][2].toByte()
        }
        return map
    }

    fun map(b: Int, g: Int, r: Int): Int {
        var bestd = 1000
        var best = -1
        var i = netindex[g]
        var j = i - 1

        while (i < NETSIZE || j >= 0) {
            if (i < NETSIZE) {
                val p = network[i]
                var dist = p[1] - g
                if (dist >= bestd) {
                    i = NETSIZE
                } else {
                    i++
                    if (dist < 0) dist = -dist
                    var a = p[0] - b
                    if (a < 0) a = -a
                    dist += a
                    if (dist < bestd) {
                        a = p[2] - r
                        if (a < 0) a = -a
                        dist += a
                        if (dist < bestd) {
                            bestd = dist
                            best = p[3]
                        }
                    }
                }
            }
            if (j >= 0) {
                val p = network[j]
                var dist = g - p[1]
                if (dist >= bestd) {
                    j = -1
                } else {
                    j--
                    if (dist < 0) dist = -dist
                    var a = p[0] - b
                    if (a < 0) a = -a
                    dist += a
                    if (dist < bestd) {
                        a = p[2] - r
                        if (a < 0) a = -a
                        dist += a
                        if (dist < bestd) {
                            bestd = dist
                            best = p[3]
                        }
                    }
                }
            }
        }
        return if (best >= 0) best else 0
    }

    private fun learn() {
        var sample = samplefac
        if (lengthcount < MIN_PICTURE_BYTES) sample = 1
        val alphadec = 30 + (sample - 1) / 3
        val samplepixels = lengthcount / (3 * sample)
        var delta = (samplepixels / NCYCLES).coerceAtLeast(1)
        var alpha = INIT_ALPHA
        var radius = INIT_RADIUS

        var rad = radius shr RADIUSBIASSHIFT
        if (rad <= 1) rad = 0
        for (i in 0 until rad) {
            radpower[i] = alpha * ((rad * rad - i * i) * RADBIAS / (rad * rad))
        }

        val step = when {
            lengthcount < MIN_PICTURE_BYTES -> 3
            lengthcount % PRIME1 != 0 -> 3 * PRIME1
            lengthcount % PRIME2 != 0 -> 3 * PRIME2
            lengthcount % PRIME3 != 0 -> 3 * PRIME3
            else -> 3 * PRIME4
        }

        var pix = 0
        var i = 0
        while (i < samplepixels) {
            val b = (thepicture[pix].toInt() and 0xFF) shl NETBIASSHIFT
            val g = (thepicture[pix + 1].toInt() and 0xFF) shl NETBIASSHIFT
            val r = (thepicture[pix + 2].toInt() and 0xFF) shl NETBIASSHIFT
            val j = contest(b, g, r)

            altersingle(alpha, j, b, g, r)
            if (rad != 0) alterneigh(rad, j, b, g, r)

            pix += step
            if (pix >= lengthcount) pix -= lengthcount

            i++
            if (i % delta == 0) {
                alpha -= alpha / alphadec
                radius -= radius / RADIUSDEC
                rad = radius shr RADIUSBIASSHIFT
                if (rad <= 1) rad = 0
                for (k in 0 until rad) {
                    radpower[k] = alpha * ((rad * rad - k * k) * RADBIAS / (rad * rad))
                }
            }
        }
    }

    private fun contest(b: Int, g: Int, r: Int): Int {
        var bestd = Int.MAX_VALUE
        var bestbiasd = bestd
        var bestpos = -1
        var bestbiaspos = bestpos

        for (i in 0 until NETSIZE) {
            val n = network[i]
            var dist = abs(n[0] - b) + abs(n[1] - g) + abs(n[2] - r)
            if (dist < bestd) {
                bestd = dist
                bestpos = i
            }
            val biasdist = dist - (bias[i] shr (INTBIASSHIFT - NETBIASSHIFT))
            if (biasdist < bestbiasd) {
                bestbiasd = biasdist
                bestbiaspos = i
            }
            val betafreq = freq[i] shr BETASHIFT
            freq[i] -= betafreq
            bias[i] += betafreq shl GAMMASHIFT
        }
        freq[bestpos] += BETA
        bias[bestpos] -= BETAGAMMA
        return bestbiaspos
    }

    private fun altersingle(alpha: Int, i: Int, b: Int, g: Int, r: Int) {
        val n = network[i]
        n[0] -= (alpha * (n[0] - b)) / INIT_ALPHA
        n[1] -= (alpha * (n[1] - g)) / INIT_ALPHA
        n[2] -= (alpha * (n[2] - r)) / INIT_ALPHA
    }

    private fun alterneigh(rad: Int, i: Int, b: Int, g: Int, r: Int) {
        val lo = (i - rad).coerceAtLeast(-1)
        val hi = (i + rad).coerceAtMost(NETSIZE)
        var j = i + 1
        var k = i - 1
        var m = 1
        while (j < hi || k > lo) {
            val a = radpower[m++]
            if (j < hi) {
                val p = network[j++]
                p[0] -= (a * (p[0] - b)) / ALPHARADBIAS
                p[1] -= (a * (p[1] - g)) / ALPHARADBIAS
                p[2] -= (a * (p[2] - r)) / ALPHARADBIAS
            }
            if (k > lo) {
                val p = network[k--]
                p[0] -= (a * (p[0] - b)) / ALPHARADBIAS
                p[1] -= (a * (p[1] - g)) / ALPHARADBIAS
                p[2] -= (a * (p[2] - r)) / ALPHARADBIAS
            }
        }
    }

    private fun unbiasnet() {
        for (i in 0 until NETSIZE) {
            network[i][0] = (network[i][0] shr NETBIASSHIFT).coerceIn(0, 255)
            network[i][1] = (network[i][1] shr NETBIASSHIFT).coerceIn(0, 255)
            network[i][2] = (network[i][2] shr NETBIASSHIFT).coerceIn(0, 255)
            network[i][3] = i
        }
    }

    private fun inxbuild() {
        var previouscol = 0
        var startpos = 0
        for (i in 0 until NETSIZE) {
            val p = network[i]
            var smallpos = i
            var smallval = p[1]
            for (j in i + 1 until NETSIZE) {
                val q = network[j]
                if (q[1] < smallval) {
                    smallpos = j
                    smallval = q[1]
                }
            }
            val q = network[smallpos]
            if (i != smallpos) {
                for (c in 0..3) {
                    val tmp = q[c]
                    q[c] = p[c]
                    p[c] = tmp
                }
            }
            if (smallval != previouscol) {
                netindex[previouscol] = (startpos + i) shr 1
                for (j in previouscol + 1 until smallval) {
                    netindex[j] = i
                }
                previouscol = smallval
                startpos = i
            }
        }
        netindex[previouscol] = (startpos + MAXNETPOS) shr 1
        for (j in previouscol + 1 until 256) {
            netindex[j] = MAXNETPOS
        }
    }

    companion object {
        private const val NETSIZE = 256
        private const val PRIME1 = 499
        private const val PRIME2 = 491
        private const val PRIME3 = 487
        private const val PRIME4 = 503
        private const val MIN_PICTURE_BYTES = 3 * PRIME4
        private const val MAXNETPOS = NETSIZE - 1
        private const val NETBIASSHIFT = 4
        private const val NCYCLES = 100
        private const val INTBIASSHIFT = 16
        private const val INTBIAS = 1 shl INTBIASSHIFT
        private const val GAMMASHIFT = 10
        private const val BETASHIFT = 10
        private const val BETA = INTBIAS shr BETASHIFT
        private const val BETAGAMMA = INTBIAS shl (GAMMASHIFT - BETASHIFT)
        private const val INITRAD = NETSIZE shr 3
        private const val RADIUSBIASSHIFT = 6
        private const val RADIUSBIAS = 1 shl RADIUSBIASSHIFT
        private const val INIT_RADIUS = INITRAD * RADIUSBIAS
        private const val RADIUSDEC = 30
        private const val ALPHABIASSHIFT = 10
        private const val INIT_ALPHA = 1 shl ALPHABIASSHIFT
        private const val RADBIASSHIFT = 8
        private const val RADBIAS = 1 shl RADBIASSHIFT
        private const val ALPHARADBIASSHIFT = ALPHABIASSHIFT + RADBIASSHIFT
        private const val ALPHARADBIAS = 1 shl ALPHARADBIASSHIFT
    }
}

/**
 * Standard GIF variable-width LZW encoder (up to 12-bit codes).
 */
private class LzwEncoder(
    private val imgW: Int,
    private val imgH: Int,
    private val pixAry: ByteArray,
    colorDepth: Int
) {
    private val initCodeSize = colorDepth.coerceAtLeast(2)
    private var remaining = 0
    private var curPixel = 0

    private var nBits = 0
    private val maxbits = BITS
    private var maxcode = 0
    private val maxmaxcode = 1 shl BITS

    private val htab = IntArray(HSIZE)
    private val codetab = IntArray(HSIZE)
    private var freeEnt = 0
    private var clearFlg = false
    private var gInitBits = 0
    private var clearCode = 0
    private var eofCode = 0

    private var curAccum = 0
    private var curBits = 0
    private var aCount = 0
    private val accum = ByteArray(256)

    @Throws(IOException::class)
    fun encode(os: OutputStream) {
        os.write(initCodeSize)
        remaining = imgW * imgH
        curPixel = 0
        compress(initCodeSize + 1, os)
        os.write(0)
    }

    @Throws(IOException::class)
    private fun compress(initBits: Int, outs: OutputStream) {
        gInitBits = initBits
        clearFlg = false
        nBits = gInitBits
        maxcode = maxCode(nBits)
        clearCode = 1 shl (initBits - 1)
        eofCode = clearCode + 1
        freeEnt = clearCode + 2
        aCount = 0

        var ent = nextPixel()
        var hshift = 0
        var fcode = HSIZE
        while (fcode < 65536) {
            hshift++
            fcode *= 2
        }
        hshift = 8 - hshift
        clHash(HSIZE)
        output(clearCode, outs)

        outer@ while (true) {
            val c = nextPixel()
            if (c == EOF) break
            fcode = (c shl maxbits) + ent
            var i = (c shl hshift) xor ent

            if (htab[i] == fcode) {
                ent = codetab[i]
                continue
            } else if (htab[i] >= 0) {
                val disp = if (i == 0) 1 else HSIZE - i
                while (true) {
                    i -= disp
                    if (i < 0) i += HSIZE
                    if (htab[i] == fcode) {
                        ent = codetab[i]
                        continue@outer
                    }
                    if (htab[i] < 0) break
                }
            }

            output(ent, outs)
            ent = c
            if (freeEnt < maxmaxcode) {
                codetab[i] = freeEnt++
                htab[i] = fcode
            } else {
                clBlock(outs)
            }
        }
        output(ent, outs)
        output(eofCode, outs)
    }

    private fun nextPixel(): Int {
        if (remaining == 0) return EOF
        remaining--
        return pixAry[curPixel++].toInt() and 0xFF
    }

    private fun maxCode(bits: Int): Int = (1 shl bits) - 1

    private fun clHash(hsize: Int) {
        for (i in 0 until hsize) htab[i] = -1
    }

    @Throws(IOException::class)
    private fun clBlock(outs: OutputStream) {
        clHash(HSIZE)
        freeEnt = clearCode + 2
        clearFlg = true
        output(clearCode, outs)
    }

    @Throws(IOException::class)
    private fun output(code: Int, outs: OutputStream) {
        curAccum = curAccum and MASKS[curBits]
        curAccum = if (curBits > 0) curAccum or (code shl curBits) else code
        curBits += nBits

        while (curBits >= 8) {
            charOut((curAccum and 0xFF).toByte(), outs)
            curAccum = curAccum shr 8
            curBits -= 8
        }

        if (freeEnt > maxcode || clearFlg) {
            if (clearFlg) {
                nBits = gInitBits
                maxcode = maxCode(nBits)
                clearFlg = false
            } else {
                nBits++
                maxcode = if (nBits == maxbits) maxmaxcode else maxCode(nBits)
            }
        }

        if (code == eofCode) {
            while (curBits > 0) {
                charOut((curAccum and 0xFF).toByte(), outs)
                curAccum = curAccum shr 8
                curBits -= 8
            }
            flushChar(outs)
        }
    }

    @Throws(IOException::class)
    private fun charOut(c: Byte, outs: OutputStream) {
        accum[aCount++] = c
        if (aCount >= 254) flushChar(outs)
    }

    @Throws(IOException::class)
    private fun flushChar(outs: OutputStream) {
        if (aCount > 0) {
            outs.write(aCount)
            outs.write(accum, 0, aCount)
            aCount = 0
        }
    }

    companion object {
        private const val EOF = -1
        private const val BITS = 12
        private const val HSIZE = 5003
        private val MASKS = intArrayOf(
            0x0000, 0x0001, 0x0003, 0x0007, 0x000F, 0x001F, 0x003F, 0x007F,
            0x00FF, 0x01FF, 0x03FF, 0x07FF, 0x0FFF, 0x1FFF, 0x3FFF, 0x7FFF, 0xFFFF
        )
    }
}
