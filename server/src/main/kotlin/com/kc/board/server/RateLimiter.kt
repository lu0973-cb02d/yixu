package com.kc.board.server

import io.ktor.http.HttpStatusCode

/** In-memory token buckets keyed by string. Thread safe. */
class RateLimiter(private val clock: () -> Long = System::currentTimeMillis) {
    private class Bucket(var tokens: Double, var last: Long, val capacity: Int, val refillPerMs: Double)

    private val buckets = HashMap<String, Bucket>()
    private var lastPurge = clock()

    /** Takes one token from bucket [key]; false when the bucket is empty. */
    @Synchronized
    fun tryAcquire(key: String, capacity: Int, refillPerSecond: Double): Boolean {
        val now = clock()
        purgeIfNeeded(now)
        val b = buckets.getOrPut(key) { Bucket(capacity.toDouble(), now, capacity, refillPerSecond / 1000.0) }
        b.tokens = minOf(b.capacity.toDouble(), b.tokens + (now - b.last) * b.refillPerMs)
        b.last = now
        if (b.tokens < 1.0) return false
        b.tokens -= 1.0
        return true
    }

    /** Puts back a token taken from bucket [key]. */
    @Synchronized
    fun giveBack(key: String) {
        buckets[key]?.let { it.tokens = minOf(it.capacity.toDouble(), it.tokens + 1.0) }
    }

    private fun purgeIfNeeded(now: Long) {
        if (buckets.size < 1000 || now - lastPurge < 60_000) return
        lastPurge = now
        buckets.values.removeIf { it.tokens + (now - it.last) * it.refillPerMs >= it.capacity }
        // Hard cap against floods from many addresses: forget everything rather than grow forever.
        if (buckets.size > 100_000) buckets.clear()
    }
}

/**
 * Room and ledger codes have only four digits, so an account that keeps naming codes nobody uses has to wait.
 * It is then refused everything, codes that exist included, or guessing would go on unhindered.
 */
class CodeGuard(private val limiter: RateLimiter) {
    /**
     * Looks up a code that account [userId] named; null: nobody uses it. The try is charged before the answer is known
     * and given back for a code that exists: charged afterwards, guesses sent all at once would every one get an answer.
     */
    suspend fun <T : Any> find(userId: Long, look: suspend () -> T?): T? {
        val key = "wrong-code:$userId"
        if (!limiter.tryAcquire(key, MISSES, 1.0 / SECONDS_PER_MISS))
            throw ApiException(HttpStatusCode.TooManyRequests, "rate_limited", "输错的次数太多，请过几分钟再试")
        return look()?.also { limiter.giveBack(key) }
    }

    companion object {
        const val MISSES = 20
        const val SECONDS_PER_MISS = 60
    }
}
