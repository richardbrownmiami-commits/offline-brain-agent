package com.cue.offlinebrain.notifications

import org.junit.Assert.assertEquals
import org.junit.Test

class ListenerModePolicyTest {
    @Test fun defaultIsAlwaysConnected() {
        assertEquals(ListenerMode.ALWAYS_CONNECTED, ListenerMode.parse(null))
        assertEquals(ListenerMode.ALWAYS_CONNECTED, ListenerModePolicy.effective(ListenerMode.ALWAYS_CONNECTED, 80, false).mode)
    }

    @Test fun userCanChooseOnDemand() {
        assertEquals(ListenerMode.ON_DEMAND, ListenerModePolicy.effective(ListenerMode.ON_DEMAND, 90, false).mode)
    }

    @Test fun batteryBelowFifteenPercentFallsBackToOnDemand() {
        assertEquals(ListenerMode.ON_DEMAND, ListenerModePolicy.effective(ListenerMode.ALWAYS_CONNECTED, 14, false).mode)
        assertEquals(ListenerMode.ALWAYS_CONNECTED, ListenerModePolicy.effective(ListenerMode.ALWAYS_CONNECTED, 15, false).mode)
        assertEquals(ListenerMode.ALWAYS_CONNECTED, ListenerModePolicy.effective(ListenerMode.ALWAYS_CONNECTED, null, false).mode)
    }

    @Test fun batterySaverSwitchFallsBackToOnDemand() {
        val e = ListenerModePolicy.effective(ListenerMode.ALWAYS_CONNECTED, 100, true)
        assertEquals(ListenerMode.ON_DEMAND, e.mode)
        assertEquals("battery-saver switch", e.reason)
    }

    @Test fun durationsAreHumanReadable() {
        assertEquals("45s", ListenerModePolicy.formatDuration(45_000))
        assertEquals("2h 13m", ListenerModePolicy.formatDuration((2 * 3600 + 13 * 60) * 1000L))
        assertEquals("1d 3h", ListenerModePolicy.formatDuration((27 * 3600) * 1000L))
    }

    @Test fun onDemandIdleReasonIsThirtySeconds() {
        assertEquals("IDLE_30_SECONDS", NotificationBindingMachine.UnbindReason.IDLE_30_SECONDS.name)
    }
}
