package com.khalsatorrent.amazedlr.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ProxyGateTest {

    @Test
    fun rule_defaultsToOneMbpsWithFiveHundredKbpsFloor() {
        assertEquals(1.0, ProxyGate.DEFAULT_MBPS, 0.0)
        assertEquals(0.5, ProxyGate.MIN_MBPS, 0.0)
        assertEquals(10.0, ProxyGate.MAX_MBPS, 0.0)
        assertEquals(2.0, ProxyGate.LEGACY_DEFAULT_MBPS, 0.0)

        assertEquals(1.0, AppSettings().minProxySpeedMbps, 0.0)
        val item = DownloadItem(id = "item", url = "https://example.com/file.bin")
        assertEquals(1.0, item.minProxySpeedMbps, 0.0)

        assertEquals("1.0 Mbps", Format.formatMbps(ProxyGate.DEFAULT_MBPS))
        assertEquals("500 Kbps", Format.formatMbps(ProxyGate.MIN_MBPS))
    }

    @Test
    fun sanitize_clampsToFloorAndCeilingAndSnapsToHalfSteps() {
        assertEquals(0.5, ProxyGate.sanitize(0.1), 0.0)
        assertEquals(0.5, ProxyGate.sanitize(-8.0), 0.0)
        assertEquals(0.5, ProxyGate.sanitize(0.4), 0.0)
        assertEquals(1.0, ProxyGate.sanitize(0.8), 0.0)
        assertEquals(1.5, ProxyGate.sanitize(1.4), 0.0)
        assertEquals(2.5, ProxyGate.sanitize(2.3), 0.0)
        assertEquals(10.0, ProxyGate.sanitize(99.0), 0.0)
        assertEquals(1.0, ProxyGate.sanitize(Double.NaN), 0.0)
        assertEquals(1.0, ProxyGate.sanitize(Double.POSITIVE_INFINITY), 0.0)
    }

    @Test
    fun sanitize_acceptsEverySliderStepFromHalfToTenMbps() {
        var steps = 0
        var value = ProxyGate.MIN_MBPS
        while (value <= ProxyGate.MAX_MBPS + 1e-9) {
            assertEquals(value, ProxyGate.sanitize(value), 1e-9)
            steps++
            value += ProxyGate.STEP_MBPS
        }
        assertEquals(20, steps)
    }

    @Test
    fun migrateLegacy_upgradesOldDefaultToNewRuleButKeepsOtherChoices() {
        val legacy = AppSettings(minProxySpeedMbps = ProxyGate.LEGACY_DEFAULT_MBPS)
        assertEquals(1.0, ProxyGate.migrateLegacy(legacy, 1).minProxySpeedMbps, 0.0)
        assertEquals(1.0, ProxyGate.migrateLegacy(legacy, 0).minProxySpeedMbps, 0.0)

        val explicitSlow = AppSettings(minProxySpeedMbps = 0.5)
        assertEquals(0.5, ProxyGate.migrateLegacy(explicitSlow, 1).minProxySpeedMbps, 0.0)

        val explicitHigh = AppSettings(minProxySpeedMbps = 3.5)
        assertEquals(3.5, ProxyGate.migrateLegacy(explicitHigh, 1).minProxySpeedMbps, 0.0)

        // Saves from schema 2 onwards carry an explicit choice, including 2.0 Mbps.
        for (schema in 2..ProxyGate.SETTINGS_SCHEMA) {
            assertEquals(2.0, ProxyGate.migrateLegacy(legacy, schema).minProxySpeedMbps, 0.0)
        }
    }

    @Test
    fun migrateLegacy_raisesOnlyTheOldDefaultScanDepth() {
        val old = AppSettings(scanLimit = ProxyGate.LEGACY_SCAN_LIMIT)
        assertEquals(ProxyGate.DEFAULT_SCAN_LIMIT, ProxyGate.migrateLegacy(old, 2).scanLimit)
        assertEquals(ProxyGate.LEGACY_SCAN_LIMIT, ProxyGate.migrateLegacy(old, ProxyGate.SETTINGS_SCHEMA).scanLimit)
        assertEquals(900, ProxyGate.migrateLegacy(AppSettings(scanLimit = 900), 2).scanLimit)
    }

    @Test
    fun deliveredSpeed_chargesTheWaitOncePerPart() {
        // 2 MB at 4 Mbps takes 4 s; waiting 1 s first makes it 3.2 Mbps.
        assertEquals(3.2, ProxyGate.deliveredMbps(4.0, firstByteMs = 1000, partBytes = 2_000_000), 1e-9)
        assertEquals(4.0, ProxyGate.deliveredMbps(4.0, firstByteMs = 0, partBytes = 2_000_000), 1e-9)
        assertEquals(0.0, ProxyGate.deliveredMbps(0.0, firstByteMs = 10, partBytes = 2_000_000), 0.0)
    }
}
