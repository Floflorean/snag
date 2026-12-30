package com.floflorean.snag.engine

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

data class GifConversionResult(
    val success: Boolean,
    val error: String? = null
)

/**
 * Converts a downloaded MP4 into a real looping animated .gif (`image/gif`).
 * Uses FFmpegKit's 2-pass `palettegen` / `paletteuse` filtergraph (same proven engine as Shift),
 * with Android's native [MediaMetadataRetriever] + [AnimatedGifEncoder] kept as a fallback.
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

        // Primary: FFmpegKit palettegen/paletteuse (battle-tested in Shift)
        val ffmpegResult = convertWithFfmpeg(inputMp4, outputGif, onProgress)
        if (ffmpegResult.success) {
            return@withContext ffmpegResult
        }

        // Fallback: native MediaMetadataRetriever + pure-Kotlin AnimatedGifEncoder
        val fallbackResult = convertWithRetriever(inputMp4, outputGif, onProgress)
        if (fallbackResult.success) {
            return@withContext fallbackResult
        }

        GifConversionResult(false, ffmpegResult.error ?: fallbackResult.error ?: "GIF conversion failed")
    }

    private suspend fun convertWithFfmpeg(
        inputMp4: File,
        outputGif: File,
        onProgress: (Float) -> Unit
    ): GifConversionResult {
        return try {
            val durationMs = runCatching {
                val info = FFprobeKit.getMediaInformation(inputMp4.absolutePath).mediaInformation
                val sec = info?.duration?.toDoubleOrNull() ?: 0.0
                (sec * 1000.0).toLong().coerceAtLeast(0L)
            }.getOrDefault(0L)

            val filter = "fps=15,scale=min(iw\\,540):-1:flags=lanczos,split[s0][s1];" +
                "[s0]palettegen=max_colors=128[p];[s1][p]paletteuse=dither=bayer"
            val args = arrayOf(
                "-y",
                "-i", inputMp4.absolutePath,
                "-vf", filter,
                "-loop", "0",
                outputGif.absolutePath
            )

            val errorMsg = suspendCancellableCoroutine<String?> { cont ->
                val session = FFmpegKit.executeWithArgumentsAsync(
                    args,
                    { completed ->
                        val rc = completed.returnCode
                        when {
                            ReturnCode.isSuccess(rc) -> {
                                if (cont.isActive) cont.resume(null)
                            }
                            ReturnCode.isCancel(rc) -> {
                                if (cont.isActive) cont.cancel(CancellationException("Conversion cancelled"))
                            }
                            else -> {
                                val detail = completed.failStackTrace
                                    ?.lineSequence()
                                    ?.lastOrNull { it.isNotBlank() }
                                    ?: "FFmpeg exited with code ${rc?.value ?: -1}"
                                if (cont.isActive) cont.resume(detail)
                            }
                        }
                    },
                    null,
                    { stats ->
                        if (durationMs > 0L) {
                            val ratio = (stats.time.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 0.99f)
                            onProgress(ratio)
                        }
                    }
                )
                cont.invokeOnCancellation {
                    FFmpegKit.cancel(session.sessionId)
                }
            }

            if (errorMsg != null) {
                runCatching { outputGif.delete() }
                GifConversionResult(false, errorMsg)
            } else if (outputGif.exists() && outputGif.length() > 0L) {
                onProgress(1f)
                GifConversionResult(true)
            } else {
                GifConversionResult(false, "FFmpeg produced an empty GIF")
            }
        } catch (ce: CancellationException) {
            runCatching { outputGif.delete() }
            throw ce
        } catch (t: Throwable) {
            runCatching { outputGif.delete() }
            GifConversionResult(false, t.message ?: t.javaClass.simpleName)
        }
    }

    private suspend fun convertWithRetriever(
        inputMp4: File,
        outputGif: File,
        onProgress: (Float) -> Unit
    ): GifConversionResult {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(inputMp4.absolutePath)

            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?: return GifConversionResult(false, "Could not read video duration")
            if (durationMs <= 0L) {
                return GifConversionResult(false, "Video duration is zero")
            }

            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            var rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()
            var rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()

            if (rawW == null || rawH == null || rawW <= 0 || rawH <= 0) {
                val probe = extractFrameWithFallback(retriever, 0L, null, null)
                    ?: return GifConversionResult(false, "Could not decode initial frame")
                try {
                    rawW = probe.width
                    rawH = probe.height
                } finally {
                    probe.recycle()
                }
            }

            val (srcW, srcH) = if (rotation == 90 || rotation == 270) rawH to rawW else rawW to rawH
            if (srcW <= 0 || srcH <= 0) {
                return GifConversionResult(false, "Invalid video dimensions (${srcW}x${srcH})")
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
            val frameCount = ((durationMs / 1000.0) * baseFps).roundToInt().coerceIn(1, MAX_FRAMES)
            val stepMs = (durationMs.toDouble() / frameCount.toDouble()).coerceAtLeast(40.0)
            val delayMs = stepMs.roundToInt().coerceAtLeast(40)
            val maxTimeUs = ((durationMs - 1L).coerceAtLeast(0L)) * 1000L

            val pixelBuffer = IntArray(targetW * targetH)
            val encoder = AnimatedGifEncoder().apply {
                setRepeat(0)
                setDelay(delayMs)
                setQuality(10)
            }

            var encodedFrames = 0
            BufferedOutputStream(outputGif.outputStream(), 32 * 1024).use { bos ->
                if (!encoder.start(bos)) {
                    return GifConversionResult(false, "Could not start GIF encoder")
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
                    return GifConversionResult(false, "No frames could be decoded from MP4")
                }
                if (!encoder.finish()) {
                    runCatching { outputGif.delete() }
                    return GifConversionResult(false, "Failed to finalize GIF stream")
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
                    retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, targetW, targetH, params)
                } else {
                    retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, targetW, targetH)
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
