package com.molloy.vigo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Player auf dem Schoner nur bei Ton aus den Autolautsprechern. */
class TonzielTest {
    private val bt = "com.jancar.bluetooth"
    @Test fun handy() {
        assertTrue(onCarSpeakers(true, "handy", "auto"))
        assertFalse(onCarSpeakers(true, "handy", "kopf"))
        assertFalse(onCarSpeakers(true, "handy", "?"))
    }
    @Test fun bluetoothAppDesRadios() {
        assertTrue(onCarSpeakers(false, bt, "auto"))
        assertFalse(onCarSpeakers(false, bt, "kopf"))
        assertFalse(onCarSpeakers(false, bt, "?"))
        assertFalse(onCarSpeakers(false, "", "?"))
    }
    @Test fun usbAmRadio() = assertTrue(onCarSpeakers(false, "com.jancar.media", "kopf"))
}
