package cz.netkit.app.ssh

import cz.netkit.shared.ssh.*
import kotlin.test.*

class ConsoleEditorTest {
    private val serial = ConsoleProfile("usb", "Rack", ConsoleKind.SERIAL, group = "Lab")
    private val telnet = ConsoleProfile("tel", "", ConsoleKind.TELNET, "192.0.2.4")

    @Test fun untouchedProfileClosesDirectly() {
        assertFalse(consoleHasEdits(serial, serial.copy()))
        assertFalse(consoleHasEdits(telnet, telnet.copy()))
        assertFalse(consoleHasEdits(serial, serial.copy(group = " Lab ")))
        assertFalse(consoleHasEdits(telnet, telnet.copy(group = "  ")))
    }

    @Test fun everyEditableFieldAsksAndRevertingItDoesNot() {
        val edits = listOf<ConsoleProfile.() -> ConsoleProfile>(
            { copy(name = "Rack 2") }, { copy(group = null) }, { copy(host = "192.0.2.5") }, { copy(port = 0) },
            { copy(serial = SerialSettings.mikrotik) }, { copy(serial = serial.copy(dataBits = 7)) },
            { copy(serial = serial.copy(parity = SerialParity.EVEN)) }, { copy(serial = serial.copy(stopBits = SerialStopBits.TWO)) },
            { copy(serial = serial.copy(rtsCts = true)) }, { copy(lineEnding = ConsoleLineEnding.LF) }, { copy(localEcho = true) },
        )
        edits.forEachIndexed { index, edit -> assertTrue(consoleHasEdits(serial, serial.edit()), "edit $index") }
        assertFalse(consoleHasEdits(serial, serial.copy(localEcho = true).copy(localEcho = false)))
    }
}
