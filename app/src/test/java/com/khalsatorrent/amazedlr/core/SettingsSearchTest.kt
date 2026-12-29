package com.khalsatorrent.amazedlr.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    @Test
    fun emptyQueryShowsEveryCardThatApplies() {
        val proxiesOn = SettingsSearch.visibleSections("", useProxies = true)
        assertEquals(SettingsSection.entries.toSet(), proxiesOn)
        val proxiesOff = SettingsSearch.visibleSections("   ", useProxies = false)
        assertFalse(SettingsSection.SPEED_GATE in proxiesOff)
        assertFalse(SettingsSection.SCAN_DEPTH in proxiesOff)
        assertFalse(SettingsSection.LANE_BEHAVIOR in proxiesOff)
        assertTrue(SettingsSection.CONNECTIONS in proxiesOff)
        assertTrue(SettingsSection.BOOST in proxiesOff)
    }

    @Test
    fun unlimitedFindsBoost() {
        val shown = SettingsSearch.visibleSections("unlimited", useProxies = false)
        assertEquals(setOf(SettingsSection.BOOST), shown)
    }

    @Test
    fun privacyFindsEveryCardInThePrivacyGroup() {
        val shown = SettingsSearch.visibleSections("privacy", useProxies = true)
        assertEquals(
            setOf(
                SettingsSection.HIDDEN_DOWNLOADS,
                SettingsSection.BACKUP,
                SettingsSection.LOG
            ),
            shown
        )
    }

    @Test
    fun powerSavingFindsBoost() {
        for (query in listOf("power saving", "battery saver")) {
            assertEquals(setOf(SettingsSection.BOOST), SettingsSearch.visibleSections(query, useProxies = true))
        }
    }

    @Test
    fun networkFindsBoostAndDownloadHours() {
        val shown = SettingsSearch.visibleSections("network", useProxies = false)
        assertEquals(setOf(SettingsSection.BOOST, SettingsSection.DOWNLOAD_HOURS), shown)
    }

    @Test
    fun proxyFindsEveryProxyCardOnlyWhileProxiesAreOn() {
        val on = SettingsSearch.visibleSections("proxy", useProxies = true)
        assertEquals(
            setOf(
                SettingsSection.CONNECTIONS,
                SettingsSection.SPEED_GATE,
                SettingsSection.SCAN_DEPTH,
                SettingsSection.LANE_BEHAVIOR
            ),
            on
        )
        val off = SettingsSearch.visibleSections("proxy", useProxies = false)
        assertEquals(setOf(SettingsSection.CONNECTIONS), off)
    }

    @Test
    fun everyWordMustMatch() {
        val shown = SettingsSearch.visibleSections("speed gate", useProxies = true)
        assertEquals(setOf(SettingsSection.SPEED_GATE), shown)
        assertTrue(SettingsSearch.visibleSections("proxy unicorn", useProxies = true).isEmpty())
    }

    @Test
    fun themeFindsAppearanceAndVersionFindsAbout() {
        assertEquals(setOf(SettingsSection.APPEARANCE), SettingsSearch.visibleSections("theme", useProxies = true))
        assertEquals(setOf(SettingsSection.ABOUT), SettingsSearch.visibleSections("version", useProxies = true))
    }
}
