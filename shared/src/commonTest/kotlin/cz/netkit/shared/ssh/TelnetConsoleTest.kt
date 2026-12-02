package cz.netkit.shared.ssh

import kotlin.test.*
import kotlinx.serialization.json.Json

class TelnetConsoleTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun TelnetCodec.reply(vararg data: Int) = receive(bytes(*data)).reply

    @Test fun optionsAreDirectionalAndRepeatedOffersDoNotLoop() {
        val c = TelnetCodec()
        assertContentEquals(bytes(255,253,1, 255,253,3, 255,251,3), c.reply(255,251,1, 255,251,3, 255,253,3))
        assertContentEquals(bytes(), c.reply(255,251,1, 255,253,3))
        assertContentEquals(bytes(255,254,1, 255,252,3), c.reply(255,252,1, 255,254,3))
        assertContentEquals(bytes(255,252,1, 255,254,31, 255,252,99, 255,254,99), c.reply(255,253,1, 255,251,31, 255,253,99, 255,251,99))
        assertContentEquals(bytes(), c.reply(255,252,99, 255,254,99))
    }

    @Test fun nawsIsNegotiatedUpdatedEscapedAndDisabled() {
        val c = TelnetCodec()
        assertContentEquals(bytes(), c.resize(255, 511))
        assertContentEquals(bytes(255,251,31, 255,250,31,0,255,255,1,255,255,255,240), c.reply(255,253,31))
        assertContentEquals(bytes(), c.reply(255,253,31))
        assertContentEquals(bytes(255,250,31,0,80,0,24,255,240), c.resize(80,24))
        assertContentEquals(bytes(), c.resize(80,24))
        assertContentEquals(bytes(255,252,31), c.reply(255,254,31))
        assertContentEquals(bytes(), c.resize(100,30))
    }

    @Test fun fragmentedTerminalTypeAndUntrustedSubnegotiation() {
        val c = TelnetCodec()
        val send = bytes(255,250,24,1,255,240)
        assertContentEquals(bytes(), c.receive(send).reply)
        assertContentEquals(bytes(255,251,24), c.reply(255,253,24))
        val response = send.flatMap { c.receive(byteArrayOf(it)).reply.asList() }.toByteArray()
        assertContentEquals(bytes(255,250,24,0) + "xterm-256color".encodeToByteArray() + bytes(255,240), response)
        val malformed = bytes(255,250,24) + ByteArray(100000) { 1 } + bytes(255,255,255,240,65)
        val result = c.receive(malformed)
        assertContentEquals(bytes(65), result.data)
        assertContentEquals(bytes(), result.reply)
        c.reply(255,254,24)
        assertContentEquals(bytes(), c.receive(send).reply)
    }

    @Test fun nvtAndIacAcrossEverySplit() {
        val wire = bytes(65,13,255,241,0,66,255,255,13,10,67)
        for (split in 0..wire.size) {
            val c = TelnetCodec()
            assertContentEquals(bytes(65,13,66,255,13,10,67), c.receive(wire.copyOfRange(0,split)).data +
                c.receive(wire.copyOfRange(split,wire.size)).data)
        }
        assertContentEquals(bytes(255,255,13,0,65,13,10,13,10), TelnetCodec.encode(bytes(255,13,65,10,13,10)))
    }

    @Test fun oldProfilesAndConsoleMetadataRoundTripWithoutChangingSshExport() {
        val old = Json.decodeFromString<SshData>("""{"schema":1,"profiles":[{"id":"s","name":"SSH","host":"example.test","username":"lab"}]}""")
        assertTrue(old.valid())
        assertTrue(old.consoles.isEmpty())
        val profile = ConsoleProfile("t","Console",ConsoleKind.TELNET,"example.test", skipTelnetWarning = true)
        val mixed = old.copy(consoles = listOf(profile, ConsoleProfile("u","USB",ConsoleKind.SERIAL)))
        assertTrue(mixed.valid())
        assertEquals(mixed, Json.decodeFromString<SshData>(Json.encodeToString(mixed)))
        assertContentEquals(encodeSshProfileExport(old, source = "test"), encodeSshProfileExport(mixed, source = "test"))
    }

    @Test fun serialDefaultsBoundsAndTelnetProfile() {
        assertEquals(SerialSettings(9600,8,SerialParity.NONE,SerialStopBits.ONE,false), SerialSettings.enterprise)
        assertEquals(SerialSettings.enterprise.copy(baud = 115200), SerialSettings.mikrotik)
        for (baud in listOf(1200, 9600, 115200, 921600)) assertTrue(SerialSettings(baud = baud).valid())
        for (baud in listOf(1199, 921601)) assertFalse(SerialSettings(baud = baud).valid())
        for (bits in listOf(4,9)) assertFalse(SerialSettings(dataBits = bits).valid())
        val p = ConsoleProfile("id","Lab",ConsoleKind.TELNET,"example.test")
        assertTrue(p.valid())
        assertEquals(23,p.port)
        assertFalse(p.copy(host = "user@example.test").valid())
        assertFalse(p.copy(kind = ConsoleKind.SERIAL).valid())
        assertTrue(p.copy(kind = ConsoleKind.SERIAL,host = "").valid())
    }
}
