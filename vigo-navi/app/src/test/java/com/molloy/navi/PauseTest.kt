package com.molloy.navi

import org.junit.Assert.*
import org.junit.Test

class PauseTest {
    @Test fun beruehrungLesen() {
        assertEquals(98000L, Pause.lastTouch("  mLastUserActivityTime=95000 (5000 ms ago)\n  lastUserActivityTime=98000 (2000 ms ago)\n  lastUserActivityTimeNoChangeLights=12 (now)"))
        assertEquals(77L, Pause.lastTouch("mLastUserActivityTime(excludingAttention)=77 (1 ms ago)"))
        assertNull(Pause.lastTouch("mWakefulness=Awake"))
    }
    @Test fun radioAus() {
        assertFalse(Pause.byHand(100_000, 60_000, 0)); assertFalse(Pause.byHand(100_000, null, 50_000))
        assertTrue(14_000 < Pause.window(false))
    }
    @Test fun vonHand() {
        assertTrue(Pause.byHand(100_000, 99_500, 0)); assertTrue(Pause.byHand(100_000, 100_700, 0))
        assertTrue(Pause.byHand(100_000, 1, 99_900)); assertTrue(9_000 > Pause.window(true))
    }
}
