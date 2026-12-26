package com.molloy.vigo

import com.molloy.vigo.SaverLogic.Do
import com.molloy.vigo.SaverLogic.State
import org.junit.Assert.assertEquals
import org.junit.Test

class SaverLogicTest {
    private val l = SaverLogic()

    @Test fun dreimalDruecken() {
        repeat(2) {
            assertEquals(Do.NOTHING, l.closed())            // 1. aus
            assertEquals(Do.SHOW, l.opened(false))          // 2. Schoner
            assertEquals(Do.HIDE_AND_OPEN, l.closed())      // 3. Radio schaltet aus, wir wieder an
            assertEquals(Do.HIDE, l.opened(false))
            assertEquals(State.NORMAL, l.state)
        }
    }
    @Test fun rueckwaertsgangOhneSchoner() {
        l.closed()
        assertEquals(Do.HIDE, l.opened(true))
        assertEquals(State.NORMAL, l.state)
    }
    @Test fun rueckwaertsgangBeendetSchoner() {
        l.closed(); l.opened(false)
        assertEquals(Do.HIDE, l.opened(true))
        assertEquals(State.NORMAL, l.state)
    }
    @Test fun nachZuendungKeinSchoner() {
        l.closed(); l.reset()                               // aus, dann schläft das Radio
        assertEquals(Do.HIDE, l.opened(false))
        assertEquals(State.NORMAL, l.state)
    }
    @Test fun antippenZeigtNormal() {
        l.closed(); l.opened(false)
        assertEquals(Do.HIDE, l.reset())
        assertEquals(Do.NOTHING, l.closed())
        assertEquals(State.OFF, l.state)
    }
    @Test fun doppelteMeldungen() {
        l.closed(); l.closed()
        assertEquals(Do.SHOW, l.opened(false))
        assertEquals(Do.NOTHING, l.opened(false))
        assertEquals(State.SAVER, l.state)
    }
    @Test fun einschaltenKamNichtAn() {
        l.closed(); l.opened(false); l.closed(); l.stuck()
        assertEquals(Do.SHOW, l.opened(false))
    }
}
