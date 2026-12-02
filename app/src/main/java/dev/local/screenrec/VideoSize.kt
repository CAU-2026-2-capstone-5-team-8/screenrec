package dev.local.screenrec

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Picks the recording size: short side about 1080px, both sides multiples of 16, screen aspect kept. */
object VideoSize {
    fun pick(realW: Int, realH: Int): Pair<Int, Int> {
        val short = min(realW, realH)
        val long = max(realW, realH)
        val caps = avcCaps()
        for (target in intArrayOf(1080, 720, 540, 480)) {
            val (s, l) = fit(short, long, min(target, short))
            val size = if (realW <= realH) s to l else l to s
            if (caps == null || caps.isSizeSupported(size.first, size.second)) return size
        }
        val (s, l) = fit(short, long, 480)
        return if (realW <= realH) s to l else l to s
    }

    /** Largest short side <= target whose long side lands exactly on a multiple of 16; otherwise the nearest. */
    fun fit(short: Int, long: Int, target: Int): Pair<Int, Int> {
        val top = target / 16 * 16
        var s = top
        while (s >= 16 && s >= top - 256) {
            if (s.toLong() * long % short == 0L) {
                val l = (s.toLong() * long / short).toInt()
                if (l % 16 == 0) return s to l
            }
            s -= 16
        }
        return top to ((top.toDouble() * long / short) / 16).roundToInt() * 16
    }

    fun bitrate(w: Int, h: Int): Int = (w.toLong() * h * 30 * 0.08).toInt().coerceIn(2_000_000, 12_000_000)

    /** The first (preferred, usually hardware) H.264 encoder, which MediaRecorder uses. */
    private fun avcCaps(): MediaCodecInfo.VideoCapabilities? =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .firstOrNull { info -> info.isEncoder && info.supportedTypes.any { it.equals("video/avc", true) } }
            ?.let { runCatching { it.getCapabilitiesForType("video/avc").videoCapabilities }.getOrNull() }
}
