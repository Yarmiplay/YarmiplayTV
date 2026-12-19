package com.yarmiplaytv.player

/**
 * A centred audio wave for the player UI. Samples are in `-1..1` and never go through mpv's
 * filter graph, so drawing or hiding the picture cannot restart playback.
 */
object Waveform {
    const val POINTS = 96

    /** Mix interleaved PCM down to [out] points, each the peak of its slice, scaled to `-1..1`. */
    fun fromPcm(samples: ShortArray, count: Int, channels: Int, out: FloatArray) {
        val frames = if (channels <= 0) 0 else count / channels
        if (frames <= 0 || out.isEmpty()) {
            out.fill(0f)
            return
        }
        for (i in out.indices) {
            val start = i * frames / out.size
            val end = ((i + 1) * frames / out.size).coerceAtLeast(start + 1).coerceAtMost(frames)
            var peak = 0
            var signed = 0
            var frame = start
            while (frame < end) {
                var ch = 0
                val base = frame * channels
                while (ch < channels && base + ch < count) {
                    val sample = samples[base + ch].toInt()
                    val abs = if (sample < 0) -sample else sample
                    if (abs > peak) {
                        peak = abs
                        signed = sample
                    }
                    ch++
                }
                frame++
            }
            out[i] = if (peak == 0) 0f else (signed / 32768f).coerceIn(-1f, 1f)
        }
    }

    /** Idle motion while samples aren't available. Paused playback should hold the last frame instead. */
    fun idleInto(phase: Float, out: FloatArray) {
        val n = out.size
        for (i in 0 until n) {
            val t = if (n <= 1) 0.5f else i / (n - 1f)
            val envelope = 0.35f + 0.65f * kotlin.math.sin(Math.PI * t).toFloat()
            val a = kotlin.math.sin(phase * 2.15f + t * 9.4f)
            val b = 0.45f * kotlin.math.sin(phase * 3.6f + t * 17.2f)
            out[i] = ((a + b) * envelope * 0.55f).coerceIn(-1f, 1f)
        }
    }

    /** Moves [current] toward [target]. A zero [dt] leaves [current] unchanged. */
    fun approachInto(current: FloatArray, target: FloatArray, dt: Float) {
        if (dt <= 0f) return
        val n = current.size
        val k = (1f - kotlin.math.exp(-14f * dt)).coerceIn(0f, 1f)
        for (i in 0 until n) {
            val t = target.getOrElse(i) { 0f }
            current[i] += (t - current[i]) * k
        }
    }
}
