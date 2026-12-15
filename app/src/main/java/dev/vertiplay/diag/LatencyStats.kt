package dev.vertiplay.diag

/**
 * Гистограмма программной задержки (от возврата read() до конца injectInputEvent).
 * record() — без аллокаций: шаг 10 мкс, 0..9990 мкс + корзина переполнения.
 */
class LatencyStats {
    private val hist = IntArray(BUCKETS + 1)
    @Volatile private var total = 0L
    @Volatile var maxUs = 0L
    private var lastUs = 0L
    private var jitterSum = 0L

    fun record(us: Long) {
        var b = (us / STEP).toInt()
        if (b < 0) b = 0
        if (b > BUCKETS) b = BUCKETS
        hist[b]++
        total++
        if (us > maxUs) maxUs = us
        val d = if (us > lastUs) us - lastUs else lastUs - us
        jitterSum += d
        lastUs = us
    }

    class Snapshot(val p50: Long, val p95: Long, val p99: Long, val max: Long, val count: Long, val jitter: Long)

    fun snapshot(): Snapshot {
        val n = total
        if (n == 0L) return Snapshot(0, 0, 0, 0, 0, 0)
        return Snapshot(pct(n, 0.50), pct(n, 0.95), pct(n, 0.99), maxUs, n, jitterSum / n)
    }

    private fun pct(n: Long, p: Double): Long {
        val target = (n * p).toLong().coerceAtLeast(1L)
        var acc = 0L
        for (i in 0..BUCKETS) {
            acc += hist[i]
            if (acc >= target) return i * STEP.toLong()
        }
        return maxUs
    }

    /** Гистограмма для графика в диагностике (сжатая до bins корзин). */
    fun compact(bins: Int): IntArray {
        val out = IntArray(bins)
        val per = (BUCKETS + 1) / bins
        for (i in 0..BUCKETS) {
            val k = i / per
            out[if (k >= bins) bins - 1 else k] += hist[i]
        }
        return out
    }

    fun reset() {
        java.util.Arrays.fill(hist, 0)
        total = 0; maxUs = 0; lastUs = 0; jitterSum = 0
    }

    companion object {
        const val STEP = 10
        const val BUCKETS = 1000
    }
}
