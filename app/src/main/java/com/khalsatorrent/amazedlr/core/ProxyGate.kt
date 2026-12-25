package com.khalsatorrent.amazedlr.core

import kotlin.math.round

/**
 * The single source of truth for the proxy speed gate.
 *
 * The rule is **1 Mbps by default**, with **500 Kbps (0.5 Mbps) as the hard
 * floor** for cases where 1 Mbps yields too few working free proxies. 500 Kbps
 * is an explicit opt-in only: the app never silently downgrades a 1 Mbps gate.
 * The gate can be raised up to 10 Mbps in 0.5 Mbps steps.
 */
object ProxyGate {
    /** Default rule for new downloads. */
    const val DEFAULT_MBPS = 1.0

    /** Hard floor; shown in the UI as 500 Kbps. */
    const val MIN_MBPS = 0.5

    const val MAX_MBPS = 10.0
    const val STEP_MBPS = 0.5

    /** Gate default persisted by v1.0.0 before the 1 Mbps rule. */
    const val LEGACY_DEFAULT_MBPS = 2.0

    /** Schema 2 introduced the 1 Mbps default; schema 1 (or absent) is v1.0.0. */
    private const val GATE_SCHEMA = 2

    /** Schema 3 raised the default number of candidates per scan. */
    const val SETTINGS_SCHEMA = 3

    /** Default candidates per scan saved by versions before schema 3. */
    const val LEGACY_SCAN_LIMIT = 600
    const val DEFAULT_SCAN_LIMIT = 1500
    const val MIN_SCAN_LIMIT = 100
    const val MAX_SCAN_LIMIT = 3000

    /** Snaps to the nearest 0.5 Mbps step and clamps to [MIN_MBPS]..[MAX_MBPS]. */
    fun sanitize(value: Double): Double {
        if (!value.isFinite()) return DEFAULT_MBPS
        val snapped = round(value / STEP_MBPS) * STEP_MBPS
        return snapped.coerceIn(MIN_MBPS, MAX_MBPS)
    }

    /**
     * The speed a real download part would see through a proxy.
     *
     * The gate judges what a lane delivers, so the wait before the first byte is
     * charged once per part, exactly as it is during a download. The one-off cost
     * of opening the connection is not charged: a lane keeps its connection open
     * and pays that only once.
     */
    fun deliveredMbps(rateMbps: Double, firstByteMs: Long, partBytes: Long): Double {
        if (rateMbps <= 0.0 || partBytes <= 0L) return 0.0
        val megabits = partBytes * 8.0 / 1_000_000.0
        val seconds = firstByteMs.coerceAtLeast(0L) / 1000.0 + megabits / rateMbps
        return megabits / seconds
    }

    /**
     * v1.0.0 persisted 2.0 Mbps whenever any setting changed. On the first load
     * after upgrading, treat that legacy default as the 1.0 Mbps rule while
     * leaving any other explicit choice untouched. Once settings are saved again
     * they carry a newer schema, so deliberately choosing 2.0 Mbps persists. The
     * old scan-depth default is upgraded the same way.
     */
    fun migrateLegacy(settings: AppSettings, schema: Int): AppSettings {
        var result = settings
        if (schema < GATE_SCHEMA && result.minProxySpeedMbps == LEGACY_DEFAULT_MBPS) {
            result = result.copy(minProxySpeedMbps = DEFAULT_MBPS)
        }
        if (schema < SETTINGS_SCHEMA && result.scanLimit == LEGACY_SCAN_LIMIT) {
            result = result.copy(scanLimit = DEFAULT_SCAN_LIMIT)
        }
        return result
    }
}
