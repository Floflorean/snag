package com.floflorean.snag.engine

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

data class GifConversionResult(
    val success: Boolean,
    val error: String? = null
)

/**
 * Converts a looping MP4 (such as an X/Twitter GIF) into a real looping animated .gif
 * using Android's native [MediaMetadataRetriever] and [AnimatedGifEncoder].
 * Zero FFmpeg dependency keeps Snag under ~1.3 MB.
 */
object Mp4ToGifConverter {

    private const val MAX_DIMENSION = 480
    private const val MAX_FRAMES = 180

    suspend fun convert(
        inputMp4: File,
        outputGif: File,
        onProgress: (Float) -> Unit
    ): GifConversionResult = withContext(Dispatchers.IO) {
        if (!inputMp4.exists() || inputMp4.length() <= 0L) {
            return@withContext GifConversionResult(false, "Input MP4 file is missing or empty")
        }

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(inputMp4.absolutePath)

            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?: return@withContext GifConversionResult(false, "Could not read video duration")
            if (durationMs <= 0L) {
                return@withContext GifConversionResult(false, "Video duration is zero")
            }

            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            var rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()
            var rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()

            // Fall back to first decoded frame dimensions if container metadata is missing
            if (rawW == null || rawH == null || rawW <= 0 || rawH <= 0) {
                val probe = extractFrameWithFallback(retriever, 0L, null, null)
                    ?: return@withContext GifConversionResult(false, "Could not decode initial frame")
                try {
                    rawW = probe.width
                    rawH = probe.height
                } finally {
                    probe.recycle()
                }
            }

            val (srcW, srcH) = if (rotation == 90 || rotation == 270) rawH to rawW else rawW to rawH
            if (srcW <= 0 || srcH <= 0) {
                return@withContext GifConversionResult(false, "Invalid video dimensions (${srcW}x${srcH})")
            }

            val maxSide = max(srcW, srcH)
            val scale = if (maxSide > MAX_DIMENSION) MAX_DIMENSION.toFloat() / maxSide.toFloat() else 1f
            val targetW = ((srcW * scale).roundToInt() and 1.inv()).coerceAtLeast(2)
            val targetH = ((srcH * scale).roundToInt() and 1.inv()).coerceAtLeast(2)

            val baseFps = when {
                durationMs <= 8_000L -> 15
                durationMs <= 15_000L -> 12
                else -> 10
            }
            val rawFrameCount = ((durationMs / 1000.0) * baseFps).roundToInt().coerceAtLeast(1)
            val frameCount = rawFrameCount.coerceAtMost(MAX_FRAMES)
            val stepMs = (durationMs.toDouble() / frameCount.toDouble()).coerceAtLeast(40.0)
            val delayMs = stepMs.roundToInt().coerceAtLeast(40)
            val maxTimeUs = ((durationMs - 1L).coerceAtLeast(0L)) * 1000L

            val pixelBuffer = IntArray(targetW * targetH)
            val encoder = AnimatedGifEncoder().apply {
                setRepeat(0) // infinite loop
                setDelay(delayMs)
                setQuality(10)
            }

            var encodedFrames = 0
            BufferedOutputStream(outputGif.outputStream(), 32 * 1024).use { bos ->
                if (!encoder.start(bos)) {
                    return@withContext GifConversionResult(false, "Could not start GIF encoder")
                }

                for (i in 0 until frameCount) {
                    currentCoroutineContext().ensureActive()
                    val timeUs = (i * stepMs * 1000.0).toLong().coerceAtMost(maxTimeUs)
                    val rawFrame = extractFrameWithFallback(retriever, timeUs, targetW, targetH)
                    if (rawFrame != null) {
                        val softwareFrame = ensureSoftwareArgb8888(rawFrame)
                        val fitBitmap = if (softwareFrame.width != targetW || softwareFrame.height != targetH) {
                            Bitmap.createScaledBitmap(softwareFrame, targetW, targetH, true).also {
                                if (it !== softwareFrame) softwareFrame.recycle()
                            }
                        } else {
                            softwareFrame
                        }
                        try {
                            fitBitmap.getPixels(pixelBuffer, 0, targetW, 0, 0, targetW, targetH)
                            if (encoder.addFrame(pixelBuffer, targetW, targetH)) {
                                encodedFrames++
                            }
                        } finally {
                            fitBitmap.recycle()
                        }
                    }
                    onProgress(((i + 1).toFloat() / frameCount.toFloat()).coerceIn(0f, 1f))
                }

                if (encodedFrames == 0) {
                    encoder.finish()
                    runCatching { outputGif.delete() }
                    return@withContext GifConversionResult(false, "No frames could be decoded from MP4")
                }
                if (!encoder.finish()) {
                    runCatching { outputGif.delete() }
                    return@withContext GifConversionResult(false, "Failed to finalize GIF stream")
                }
            }

            if (outputGif.exists() && outputGif.length() > 0L) {
                GifConversionResult(true)
            } else {
                GifConversionResult(false, "Output GIF file was empty")
            }
        } catch (ce: CancellationException) {
            runCatching { outputGif.delete() }
            throw ce
        } catch (t: Throwable) {
            runCatching { outputGif.delete() }
            GifConversionResult(false, t.message ?: t.javaClass.simpleName)
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Ensures the returned bitmap is readable by [Bitmap.getPixels] on Android 8–15,
     * copying hardware-backed bitmaps (common on Samsung One UI) to software ARGB_8888.
     */
    private fun ensureSoftwareArgb8888(src: Bitmap): Bitmap {
        val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE
        if (!isHardware && src.config == Bitmap.Config.ARGB_8888) {
            return src
        }
        val copy = src.copy(Bitmap.Config.ARGB_8888, false)
        if (copy != null && copy !== src) {
            src.recycle()
            return copy
        }
        return src
    }

    private fun extractFrameWithFallback(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        targetW: Int?,
        targetH: Int?
    ): Bitmap? {
        if (targetW != null && targetH != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val scaled = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val params = MediaMetadataRetriever.BitmapParams().apply {
                        preferredConfig = Bitmap.Config.ARGB_8888
                    }
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST,
                        targetW,
                        targetH,
                        params
                    )
                } else {
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST,
                        targetW,
                        targetH
                    )
                }
            }.getOrNull()
            if (scaled != null) return scaled
        }

        val closest = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val params = MediaMetadataRetriever.BitmapParams().apply {
                    preferredConfig = Bitmap.Config.ARGB_8888
                }
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, params)
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
            }
        }.getOrNull()
        if (closest != null) return closest

        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val params = MediaMetadataRetriever.BitmapParams().apply {
                    preferredConfig = Bitmap.Config.ARGB_8888
                }
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, params)
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
        }.getOrNull()
    }
}
