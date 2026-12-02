package com.example.pidkeychecker.core

import kotlin.math.ceil
import kotlin.math.floor

data class RateQuota(
    val perMinute: Int,
    val burst: Int,
) {
    fun intervalNs(): Long = (60_000_000_000.0 / perMinute.coerceAtLeast(1).toDouble()).toLong()
    fun toleranceNs(): Long = intervalNs() * (burst.coerceAtLeast(1) - 1).toLong()
}

data class RateDecision(
    val allowed: Boolean,
    val limit: Int,
    val remaining: Int,
    val resetSecs: Long,
    val retryAfterSecs: Long,
)

/**
 * Per-client GCRA rate limiter (exact port of `src/ratelimit.rs`).
 */
class RateLimiter {
    private val state = HashMap<String, Long>()
    private var lastSweepNs: Long = System.nanoTime()

    @Synchronized
    fun check(client: String, quota: RateQuota, nowNs: Long = System.nanoTime()): RateDecision {
        sweep(nowNs)
        val t = quota.intervalNs().coerceAtLeast(1L)
        val tau = quota.toleranceNs()
        val existing = state[client]
        val tat = if (existing != null && existing > nowNs) existing else nowNs
        val ahead = tat - nowNs
        if (ahead > tau) {
            val retryNs = ahead - tau
            return RateDecision(
                allowed = false,
                limit = quota.burst.coerceAtLeast(1),
                remaining = 0,
                resetSecs = ceil(ahead / 1_000_000_000.0).toLong(),
                retryAfterSecs = ceil(retryNs / 1_000_000_000.0).toLong().coerceAtLeast(1L),
            )
        }
        val newTat = tat + t
        state[client] = newTat
        val used = (newTat - nowNs).toDouble() / t.toDouble()
        val burst = quota.burst.coerceAtLeast(1)
        return RateDecision(
            allowed = true,
            limit = burst,
            remaining = floor(burst.toDouble() - used).toInt().coerceAtLeast(0),
            resetSecs = ceil((newTat - nowNs) / 1_000_000_000.0).toLong(),
            retryAfterSecs = 0L,
        )
    }

    private fun sweep(nowNs: Long) {
        if (nowNs - lastSweepNs < 60_000_000_000L) return
        lastSweepNs = nowNs
        state.entries.removeIf { (_, tat) -> tat <= nowNs }
    }
}
