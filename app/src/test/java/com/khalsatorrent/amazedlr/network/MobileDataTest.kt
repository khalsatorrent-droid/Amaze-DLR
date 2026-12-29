package com.khalsatorrent.amazedlr.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MobileDataTest {
    @Test
    fun batterySaverPausesBoostUnlessTheUserAllowsIt() {
        assertNull(MobileData.pausedBySaver(batterySaver = false, allowed = false, dataSaver = false))
        assertEquals(BoostState.BATTERY_SAVER, MobileData.pausedBySaver(batterySaver = true, allowed = false, dataSaver = false))
        assertNull(MobileData.pausedBySaver(batterySaver = true, allowed = true, dataSaver = false))
    }

    @Test
    fun dataSaverAlwaysPausesBoost() {
        assertEquals(BoostState.DATA_SAVER, MobileData.pausedBySaver(batterySaver = false, allowed = true, dataSaver = true))
        assertEquals(BoostState.DATA_SAVER, MobileData.pausedBySaver(batterySaver = true, allowed = true, dataSaver = true))
    }
}
