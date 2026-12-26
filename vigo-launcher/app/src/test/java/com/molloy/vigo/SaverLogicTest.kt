package com.molloy.vigo

import com.molloy.vigo.SaverLogic.Do
import com.molloy.vigo.SaverLogic.State
import org.junit.Assert.assertEquals
import org.junit.Test

class SaverLogicTest {
    private val l = SaverLogic()

    @Test fun kurzSchonerAnUndAus() {
        repeat(2) {
            assertEquals(Do.SHOW, l.key())
            assertEquals(Do.HIDE, l.key())
            assertEquals(State.NORMAL, l.state)
        }
    }
    @Test fun langAusUndAnOhneSchoner() {
        repeat(3) {
            assertEquals(Do.NOTHING, l.closed())
            assertEquals(State.OFF, l.state)
            assertEquals(Do.HIDE, l.opened(false))
            assertEquals(State.NORMAL, l.state)
        }
    }
    @Test fun langWaehrendSchoner() {
        l.key()
        assertEquals(Do.HIDE, l.closed())
        assertEquals(State.OFF, l.state)
        assertEquals(Do.HIDE, l.opened(false))
        assertEquals(State.NORMAL, l.state)
    }
    @Test fun kurzBeiBildschirmAus() {
        l.closed()
        assertEquals(Do.OPEN, l.key())
        assertEquals(Do.NOTHING, l.key())
        assertEquals(Do.SHOW, l.opened(false))
        assertEquals(false, l.opening)
        assertEquals(State.SAVER, l.state)
    }
    @Test fun rueckwaertsgangOhneSchoner() {
        l.closed(); l.key()
        assertEquals(Do.HIDE, l.opened(true))
        assertEquals(State.NORMAL, l.state)
    }
    @Test fun rueckwaertsgangBeendetSchoner() {
        l.key()
        assertEquals(Do.HIDE, l.opened(true))
        assertEquals(State.NORMAL, l.state)
    }
    @Test fun nachZuendungKeinSchoner() {
        l.closed(); l.key(); l.reset()
        assertEquals(Do.HIDE, l.opened(false))
        assertEquals(State.NORMAL, l.state)
    }
    @Test fun doppelteMeldungAendertSchonerNicht() {
        l.key()
        assertEquals(Do.NOTHING, l.opened(false))
        assertEquals(State.SAVER, l.state)
    }
    @Test fun einschaltenKamNichtAn() {
        l.closed(); l.key(); l.stuck()
        assertEquals(State.OFF, l.state)
        assertEquals(Do.OPEN, l.key())
        assertEquals(Do.SHOW, l.opened(false))
    }
}
