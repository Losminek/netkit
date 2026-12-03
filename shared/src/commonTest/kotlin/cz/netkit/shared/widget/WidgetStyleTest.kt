package cz.netkit.shared.widget

import cz.netkit.shared.cellular.CellQuality
import cz.netkit.shared.wifi.SignalQuality
import cz.netkit.shared.wol.WolDeviceKind
import cz.netkit.shared.wol.WolWidgetStatus
import cz.netkit.shared.wol.wolDeviceKind
import cz.netkit.shared.wol.wolStatusTone
import kotlin.test.Test
import kotlin.test.assertEquals

/** Zadání 55 S1: style codec, opacity steps, size classes, tones and the WoL device kind. */
class WidgetStyleTest {
    @Test fun opacityIsStepped() {
        assertEquals(listOf(0, 0, 10, 10, 50, 100, 100, 0), listOf(0, 4, 5, 14, 46, 96, 250, -5).map(::normalizedWidgetOpacity))
        assertEquals(60, WidgetStyleConfig(WidgetStyle.GLASS, 57).opacityPercent)
        assertEquals(0.3f, WidgetStyleConfig(WidgetStyle.GLASS, 30).backgroundAlpha)
        assertEquals(1f, WidgetStyleConfig(WidgetStyle.DARK, 30).backgroundAlpha, "opaque styles ignore the opacity")
    }

    @Test fun codecRoundTripAndStrictDecode() {
        for (style in WidgetStyle.entries) for (opacity in 0..100 step 10) {
            val config = WidgetStyleConfig(style, opacity)
            assertEquals(config, decodeWidgetStyle(encodeWidgetStyle(config)))
        }
        assertEquals("glass:40", encodeWidgetStyle(WidgetStyleConfig(WidgetStyle.GLASS, 40)))
        for (bad in listOf(null, "", "glass", "glass:", "glass:101", "glass:-1", "glass:4a", "neon:40", "glass:40:1", "x".repeat(40), "GLASS:40"))
            assertEquals(WidgetStyleConfig(), decodeWidgetStyle(bad), "$bad")
    }

    @Test fun sizeClasses() {
        assertEquals(WidgetSizeClass.SMALL, widgetSizeClass(110f, 40f))
        assertEquals(WidgetSizeClass.SMALL, widgetSizeClass(80f, 300f), "too narrow for anything else")
        assertEquals(WidgetSizeClass.WIDE, widgetSizeClass(250f, 60f))
        assertEquals(WidgetSizeClass.SQUARE, widgetSizeClass(130f, 130f))
        assertEquals(WidgetSizeClass.WIDE, widgetSizeClass(300f, 110f), "4×2 lower than the large minimum keeps the one-row layout")
        assertEquals(WidgetSizeClass.SQUARE, widgetSizeClass(130f, 400f), "narrow and tall stays square")
        assertEquals(WidgetSizeClass.LARGE, widgetSizeClass(300f, 140f))
        assertEquals(WidgetSizeClass.TALL, widgetSizeClass(300f, 220f))
        // Every class fits its own breakpoint.
        for ((c, wh) in WIDGET_SIZE_BREAKPOINTS) assertEquals(c, widgetSizeClass(wh.first.toFloat(), wh.second.toFloat()))
        assertEquals(listOf(0, 2, 1, 3, 4), WidgetSizeClass.entries.map(::widgetSecondaryRows))
    }

    @Test fun tones() {
        assertEquals(listOf(WidgetTone.GOOD, WidgetTone.GOOD, WidgetTone.FAIR, WidgetTone.POOR, WidgetTone.NEUTRAL), SignalQuality.entries.map(::widgetTone))
        assertEquals(listOf(WidgetTone.GOOD, WidgetTone.GOOD, WidgetTone.FAIR, WidgetTone.POOR, WidgetTone.NEUTRAL), CellQuality.entries.map(::widgetTone))
        assertEquals(WidgetTone.GOOD, wolStatusTone(WolWidgetStatus.SENT))
        assertEquals(WidgetTone.ERROR, wolStatusTone(WolWidgetStatus.NO_WIFI))
        assertEquals(WidgetTone.NEUTRAL, wolStatusTone(WolWidgetStatus.READY))
    }

    @Test fun deviceKindFromName() {
        val cases = mapOf(
            "NAS Synology" to WolDeviceKind.NAS, "nas2" to WolDeviceKind.NAS, "Proxmox server" to WolDeviceKind.SERVER,
            "srv01" to WolDeviceKind.SERVER, "Herní počítač" to WolDeviceKind.DESKTOP, "kancl-pcko" to WolDeviceKind.DESKTOP,
            "ThinkPad T14" to WolDeviceKind.LAPTOP, "Obývák TV" to WolDeviceKind.TV, "PS5" to WolDeviceKind.CONSOLE,
            "Tiskárna" to WolDeviceKind.OTHER, "" to WolDeviceKind.OTHER, "Pcmania" to WolDeviceKind.OTHER,
        )
        for ((name, kind) in cases) assertEquals(kind, wolDeviceKind(name), name)
        assertEquals(WolDeviceKind.OTHER, wolDeviceKind(null))
    }
}
