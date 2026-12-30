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
    ): Boolean = withContext(Dispatchers.IO) {
        if (!inputMp4.exists() || inputMp4.length() <= 0L) return@withContext false

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(inputMp4.absolutePath)

            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: return@withContext false
            if (durationMs <= 0L) return@withContext false

            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: return@withContext false
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: return@withContext false
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0

            val (srcW, srcH) = if (rotation == 90 || rotation == 270) rawH to rawW else rawW to rawH
            if (srcW <= 0 || srcH <= 0) return@withContext false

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

            val pixelBuffer = IntArray(targetW * targetH)
            val encoder = AnimatedGifEncoder().apply {
                setRepeat(0) // infinite loop
                setDelay(delayMs)
                setQuality(10)
            }

            var encodedFrames = 0
            BufferedOutputStream(outputGif.outputStream(), 32 * 1024).use { bos ->
                if (!encoder.start(bos)) return@withContext false

                for (i in 0 until frameCount) {
                    currentCoroutineContext().ensureActive()
                    val timeUs = (i * stepMs * 1000.0).toLong().coerceAtMost(durationMs * 1000L)
                    val frameBitmap = extractFrame(retriever, timeUs, targetW, targetH)
                    if (frameBitmap != null) {
                        val fitBitmap = if (frameBitmap.width != targetW || frameBitmap.height != targetH) {
                            Bitmap.createScaledBitmap(frameBitmap, targetW, targetH, true).also {
                                if (it !== frameBitmap) frameBitmap.recycle()
                            }
                        } else {
                            frameBitmap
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
                    return@withContext false
                }
                if (!encoder.finish()) return@withContext false
            }

            outputGif.exists() && outputGif.length() > 0L
        } catch (ce: CancellationException) {
            runCatching { outputGif.delete() }
            throw ce
        } catch (_: Throwable) {
            runCatching { outputGif.delete() }
            false
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        targetW: Int,
        targetH: Int
    ): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST,
                targetW,
                targetH
            )
        } else {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
        }
    }.getOrNull()
}
