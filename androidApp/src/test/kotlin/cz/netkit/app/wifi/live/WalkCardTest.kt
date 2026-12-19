package cz.netkit.app.wifi.live

import kotlin.test.Test
import kotlin.test.assertEquals

class WalkCardTest {
    @Test fun onlyNonzeroLossHasColor() {
        assertEquals(cz.netkit.app.ui.Tone.NEUTRAL, lossTone(null))
        assertEquals(cz.netkit.app.ui.Tone.NEUTRAL, lossTone(0.0))
        assertEquals(cz.netkit.app.ui.Tone.WARN, lossTone(2.0))
        assertEquals(cz.netkit.app.ui.Tone.ERR, lossTone(2.1))
    }

    @Test fun durationIsMinutesSecondsOrHoursMinutesSeconds() {
        assertEquals("0:00", walkDurationText(0))
        assertEquals("0:00", walkDurationText(-5_000))
        assertEquals("0:59", walkDurationText(59_999))
        assertEquals("5:09", walkDurationText(309_000))
        assertEquals("1:05:09", walkDurationText(3_909_000))
        assertEquals("2:00:00", walkDurationText(7_200_000))
    }
}
