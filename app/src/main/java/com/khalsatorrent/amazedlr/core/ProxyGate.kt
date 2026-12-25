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

    /** Settings schema 2 carries the 1 Mbps default; schema 1 (or absent) is v1.0.0. */
    const val SETTINGS_SCHEMA = 2

    /** Snaps to the nearest 0.5 Mbps step and clamps to [MIN_MBPS]..[MAX_MBPS]. */
    fun sanitize(value: Double): Double {
        if (!value.isFinite()) return DEFAULT_MBPS
        val snapped = round(value / STEP_MBPS) * STEP_MBPS
        return snapped.coerceIn(MIN_MBPS, MAX_MBPS)
    }

    /**
     * v1.0.0 persisted 2.0 Mbps whenever any setting changed. On the first load
     * after upgrading, treat that legacy default as the 1.0 Mbps rule while
     * leaving any other explicit choice untouched. Once settings are saved again
     * they carry schema 2, so deliberately choosing 2.0 Mbps persists.
     */
    fun migrateLegacy(settings: AppSettings, schema: Int): AppSettings =
        if (schema < SETTINGS_SCHEMA && settings.minProxySpeedMbps == LEGACY_DEFAULT_MBPS) {
            settings.copy(minProxySpeedMbps = DEFAULT_MBPS)
        } else {
            settings
        }
}
