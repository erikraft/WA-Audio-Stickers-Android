package com.erikraft.soundstickers

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

internal object NativeExportRules {
    val supportedFps = listOf(30, 25, 20, 15, 12, 10, 8, 6, 5)

    const val MIN_CLIP_SECONDS = 0.1
    const val MAX_CLIP_SECONDS = 10.0
    const val MIN_IMAGE_SECONDS = 0.5
    const val MAX_IMAGE_SECONDS = 10.0
    const val DEFAULT_IMAGE_DURATION_MS = 5_000L

    fun chooseFps(sourceFps: Double?, isImage: Boolean): Int {
        if (isImage) return 5
        val measured = sourceFps
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.coerceAtMost(30.0)
            ?: 30.0

        return supportedFps.minWithOrNull(
            compareBy<Int>({ abs(it - measured) }, { -it })
        ) ?: 30
    }

    fun resolveFps(selection: String?, sourceFps: Double?, isImage: Boolean): Int? {
        if (selection == null || selection == "auto") {
            return chooseFps(sourceFps, isImage)
        }
        val parsed = selection.toIntOrNull() ?: return null
        return parsed.takeIf { it in supportedFps }
    }

    fun isValidClip(startSeconds: Double, endSeconds: Double, durationSeconds: Double): Boolean {
        if (!startSeconds.isFinite() || !endSeconds.isFinite() || !durationSeconds.isFinite()) {
            return false
        }
        if (startSeconds < 0.0 || endSeconds - startSeconds < MIN_CLIP_SECONDS) {
            return false
        }
        if (durationSeconds <= 0.0) return false
        if (endSeconds > durationSeconds + 0.001) return false
        return endSeconds - startSeconds <= MAX_CLIP_SECONDS + 0.001
    }

    /** Rounds a timeline position to the tenth of a second shown by the editor. */
    fun snapSeconds(value: Double): Double {
        if (!value.isFinite()) return 0.0
        return floor(value * 10.0 + 0.5) / 10.0
    }

    /**
     * Keeps a range handle usable: inside the source, at least [MIN_CLIP_SECONDS] long and never
     * longer than [MAX_CLIP_SECONDS].
     */
    fun clampClipRange(
        startSeconds: Double,
        endSeconds: Double,
        durationSeconds: Double
    ): Pair<Double, Double> {
        val duration = if (durationSeconds.isFinite() && durationSeconds > 0.0) {
            durationSeconds
        } else {
            MIN_CLIP_SECONDS
        }
        val latestStart = max(0.0, duration - MIN_CLIP_SECONDS)
        val start = snapSeconds(startSeconds).coerceIn(0.0, latestStart)
        val earliestEnd = start + MIN_CLIP_SECONDS
        val latestEnd = minOf(duration, start + MAX_CLIP_SECONDS)
        val end = snapSeconds(endSeconds).coerceIn(earliestEnd, max(earliestEnd, latestEnd))
        return snapSeconds(start) to snapSeconds(end)
    }

    /** Clip length used when the visual source is a still image. */
    fun clampImageDuration(seconds: Double): Double {
        val safe = if (seconds.isFinite()) seconds else MIN_IMAGE_SECONDS
        return snapSeconds(safe.coerceIn(MIN_IMAGE_SECONDS, MAX_IMAGE_SECONDS))
    }
}
