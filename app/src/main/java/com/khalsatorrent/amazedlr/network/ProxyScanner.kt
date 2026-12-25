package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.core.ProxyGate
import com.khalsatorrent.amazedlr.core.ProxyScanState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.min

data class ProxyTestResult(
    val candidate: ProxyCandidate,
    val success: Boolean,
    val speedMbps: Double = 0.0,
    val latencyMs: Long = 0L,
    val error: String? = null
)

/**
 * Speed-tests Proxifly and IPLocate candidates against the actual target URL
 * using a small HTTP Range request. A proxy only qualifies if it returns 206
 * Partial Content and sustains at least [minSpeedMbps] effective throughput
 * (including latency). The threshold is clamped to the [ProxyGate] floor/ceiling.
 */
class ProxyScanner(
    private val listClient: ProxyListClient = ProxyListClient()
) {
    suspend fun scan(
        testUrl: String,
        fileSize: Long,
        targetCount: Int,
        minSpeedMbps: Double,
        maxCandidates: Int,
        cached: List<ProxyCandidate> = emptyList(),
        concurrency: Int = DEFAULT_CONCURRENCY,
        shouldStop: () -> Boolean = { false },
        onState: (ProxyScanState) -> Unit
    ): List<ProxyCandidate> {
        if (targetCount <= 0) return emptyList()
        val threshold = ProxyGate.sanitize(minSpeedMbps)
        val testBytes = if (fileSize > 0L) min(TEST_BYTES, fileSize.coerceAtLeast(65_536L)) else TEST_BYTES
        val startedAt = System.currentTimeMillis()
        val found = ArrayList<ProxyCandidate>()
        val foundUrls = HashSet<String>()
        var tested = 0
        var totalCandidates = 0

        fun elapsed() = System.currentTimeMillis() - startedAt
        fun publish(active: Boolean, phase: String, message: String? = null) {
            onState(
                ProxyScanState(
                    active = active,
                    phase = phase,
                    tested = tested,
                    totalCandidates = totalCandidates,
                    found = found.sortedByDescending { it.speedMbps },
                    target = targetCount,
                    elapsedMs = elapsed(),
                    message = message,
                    finishedAt = if (active) null else System.currentTimeMillis()
                )
            )
        }

        // 1) Re-test the warm pool first. Proxies die quickly, so a cached entry is
        //    never trusted blindly — it still has to pass the speed gate for this URL.
        val now = System.currentTimeMillis()
        val cachedFresh = cached
            .filter { now - it.lastTestedAt in 0..CACHE_TTL_MS }
            .distinctBy { it.url }
            .take(MAX_CACHED_TO_TEST)
        if (cachedFresh.isNotEmpty()) {
            totalCandidates = cachedFresh.size
            publish(true, "Re-testing warm pool")
            val results = testInBatches(cachedFresh, testUrl, testBytes, threshold, concurrency, shouldStop) { done ->
                tested = done
                publish(true, "Re-testing warm pool")
            }
            for (result in results) {
                if (result.success && foundUrls.add(result.candidate.url)) {
                    found.add(result.candidate.withResult(result))
                }
            }
            if (found.size >= targetCount || shouldStop()) {
                val message = if (found.size >= targetCount) {
                    "Warm pool delivered ${found.size} fast proxies"
                } else {
                    "Proxy scan stopped"
                }
                publish(false, if (found.isEmpty()) "No fast proxies" else "Ready", message)
                return selectDiverse(found, targetCount)
            }
        }

        // 2) Fetch fresh Proxifly + IPLocate feeds and scan candidates in parallel batches.
        publish(true, "Fetching proxy feeds")
        val candidates = try {
            listClient.fetchAll(targetIsHttps = testUrl.startsWith("https://", ignoreCase = true))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            publish(false, "Feed unavailable", "Could not reach the proxy feeds: ${e.message ?: "network error"}")
            return selectDiverse(found, targetCount)
        }
        val fresh = candidates.filter { it.url !in foundUrls && cachedFresh.none { c -> c.url == it.url } }
        totalCandidates = cachedFresh.size + fresh.size
        if (fresh.isEmpty()) {
            val message = if (found.isEmpty()) "No proxies met ${Format.formatMbps(threshold)}" else "Found ${found.size} fast proxies"
            publish(false, if (found.isEmpty()) "No fast proxies" else "Ready", message)
            return selectDiverse(found, targetCount)
        }

        val queue = ArrayDeque(fresh.take(maxCandidates.coerceAtLeast(1)))
        var freshTested = 0
        while (queue.isNotEmpty() && found.size < targetCount && !shouldStop()) {
            coroutineContext.ensureActive()
            val batch = ArrayList<ProxyCandidate>(concurrency)
            while (batch.size < concurrency && queue.isNotEmpty()) batch.add(queue.removeFirst())
            val results = testBatch(batch, testUrl, testBytes, threshold)
            freshTested += results.size
            tested = cachedFresh.size + freshTested
            for (result in results) {
                if (result.success && foundUrls.add(result.candidate.url)) {
                    found.add(result.candidate.withResult(result))
                }
            }
            publish(true, "Speed-testing proxies")
        }

        val sorted = found.sortedByDescending { it.speedMbps }
        val message = when {
            shouldStop() -> "Proxy scan stopped"
            sorted.isEmpty() -> "No proxies met ${Format.formatMbps(threshold)} — direct fallback will be used"
            sorted.size < targetCount -> "Found ${sorted.size} of $targetCount proxies ≥ ${Format.formatMbps(threshold)}"
            else -> "Found ${sorted.size} proxies ≥ ${Format.formatMbps(threshold)}"
        }
        publish(false, if (sorted.isEmpty()) "No fast proxies" else "Ready", message)
        return selectDiverse(sorted, targetCount)
    }

    private suspend fun testInBatches(
        candidates: List<ProxyCandidate>,
        testUrl: String,
        testBytes: Long,
        threshold: Double,
        concurrency: Int,
        shouldStop: () -> Boolean,
        onProgress: (Int) -> Unit
    ): List<ProxyTestResult> {
        val results = ArrayList<ProxyTestResult>(candidates.size)
        var index = 0
        while (index < candidates.size && !shouldStop()) {
            coroutineContext.ensureActive()
            val batch = candidates.subList(index, min(index + concurrency, candidates.size))
            results.addAll(testBatch(batch, testUrl, testBytes, threshold))
            index += batch.size
            onProgress(index)
        }
        return results
    }

    private suspend fun testBatch(
        batch: List<ProxyCandidate>,
        testUrl: String,
        testBytes: Long,
        threshold: Double
    ): List<ProxyTestResult> = coroutineScope {
        batch.map { candidate ->
            async(Dispatchers.IO) { testCandidate(candidate, testUrl, testBytes, threshold) }
        }.awaitAll()
    }

    private fun testCandidate(
        candidate: ProxyCandidate,
        testUrl: String,
        testBytes: Long,
        thresholdMbps: Double
    ): ProxyTestResult {
        val client = NetworkClients.proxyTestClient(candidate)
        val request = Request.Builder()
            .url(testUrl)
            .header("Range", "bytes=0-${testBytes - 1}")
            .header("Accept-Encoding", "identity")
            .header("User-Agent", NetworkClients.USER_AGENT)
            .header("Accept", "*/*")
            .build()
        val started = System.nanoTime()
        return try {
            client.newCall(request).execute().use { response ->
                if (response.code != 206) {
                    return ProxyTestResult(candidate, false, error = "HTTP ${response.code}")
                }
                val rangeStart = Format.parseContentRangeStart(response.header("Content-Range"))
                if (rangeStart != null && rangeStart != 0L) {
                    return ProxyTestResult(candidate, false, error = "Unexpected range start")
                }
                val body = response.body ?: return ProxyTestResult(candidate, false, error = "Empty body")
                val input = body.byteStream()
                val buffer = ByteArray(16 * 1024)
                var readTotal = 0L
                while (readTotal < testBytes) {
                    val want = min(buffer.size.toLong(), testBytes - readTotal).toInt()
                    val read = input.read(buffer, 0, want)
                    if (read == -1) break
                    readTotal += read
                }
                val elapsedSeconds = (System.nanoTime() - started) / 1_000_000_000.0
                if (readTotal < testBytes) {
                    return ProxyTestResult(candidate, false, error = "Short body $readTotal/$testBytes")
                }
                if (elapsedSeconds <= 0.0) {
                    return ProxyTestResult(candidate, false, error = "Invalid timing")
                }
                val speedMbps = readTotal * 8.0 / elapsedSeconds / 1_000_000.0
                if (speedMbps >= thresholdMbps) {
                    ProxyTestResult(
                        candidate = candidate,
                        success = true,
                        speedMbps = speedMbps,
                        latencyMs = (elapsedSeconds * 1000.0).toLong()
                    )
                } else {
                    ProxyTestResult(
                        candidate = candidate,
                        success = false,
                        speedMbps = speedMbps,
                        latencyMs = (elapsedSeconds * 1000.0).toLong(),
                        error = "Too slow (${Format.formatMbps(speedMbps)})"
                    )
                }
            }
        } catch (e: IOException) {
            ProxyTestResult(candidate, false, error = e.message ?: "Connection failed")
        } catch (e: Exception) {
            ProxyTestResult(candidate, false, error = e.message ?: "Test failed")
        }
    }

    private fun ProxyCandidate.withResult(result: ProxyTestResult): ProxyCandidate = copy(
        speedMbps = result.speedMbps,
        latencyMs = result.latencyMs,
        lastTestedAt = System.currentTimeMillis()
    )

    companion object {
        const val DEFAULT_CONCURRENCY = 48
        const val TEST_BYTES = 262_144L
        const val CACHE_TTL_MS = 20 * 60 * 1000L
        const val MAX_CACHED_TO_TEST = 64
        const val POOL_TEST_URL = "https://proof.ovh.net/files/100Mb.dat"
        const val POOL_TEST_SIZE = 104_857_600L

        /**
         * Prefer speed, but avoid filling every lane with proxies from the same /16
         * subnet so a single network hiccup does not take down several lanes at once.
         */
        fun selectDiverse(found: List<ProxyCandidate>, count: Int): List<ProxyCandidate> {
            if (count <= 0) return emptyList()
            val sorted = found.sortedByDescending { it.speedMbps }
            val selected = ArrayList<ProxyCandidate>(count)
            val usedSubnets = HashSet<String>()
            for (candidate in sorted) {
                if (selected.size >= count) break
                if (usedSubnets.add(subnetKey(candidate.host))) selected.add(candidate)
            }
            if (selected.size < count) {
                for (candidate in sorted) {
                    if (selected.size >= count) break
                    if (selected.none { it.url == candidate.url }) selected.add(candidate)
                }
            }
            return selected
        }

        private fun subnetKey(host: String): String {
            val parts = host.split('.')
            return if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
                "${parts[0]}.${parts[1]}"
            } else {
                host.lowercase(Locale.US)
            }
        }
    }
}
