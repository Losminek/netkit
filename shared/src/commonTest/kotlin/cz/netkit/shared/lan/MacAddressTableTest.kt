package cz.netkit.shared.lan

import cz.netkit.shared.wifi.OuiDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Synthetic outputs; MACs from the RFC 7042 documentation block 00-00-5E-00-53-xx unless a flag is tested. */
class MacAddressTableTest {
    private val oui = OuiDatabase.parse("00005E\t24\tICANN, IANA Department\n0050C2\t24\tIEEE Registration Authority\n")

    @Test fun singleAddressInEveryAcceptedFormat() {
        for (input in listOf("0000.5e00.5301", "0000-5E00-5301", "00:00:5e:00:53:01", "00-00-5E-00-53-01", "  00:00:5E:00:53:01\n")) {
            val found = extractMacAddresses(input).macs.single()
            assertEquals("00:00:5E:00:53:01", found.text, input)
            assertEquals(0x00005E005301L, found.value)
        }
    }

    @Test fun ciscoMacAddressTable() {
        val output = """
            |          Mac Address Table
            |-------------------------------------------
            |
            |Vlan    Mac Address       Type        Ports
            |----    -----------       --------    -----
            | All    0100.0ccc.cccc    STATIC      CPU
            |  10    0000.5e00.5301    DYNAMIC     Gi1/0/1
            |  10    0000.5e00.5302    DYNAMIC     Gi1/0/2
            |  20    0000.5e00.5301    DYNAMIC     Po1
            |Total Mac Addresses for this criterion: 4
        """.trimMargin()
        val macs = extractMacAddresses(output).macs
        assertEquals(listOf("01:00:0C:CC:CC:CC", "00:00:5E:00:53:01", "00:00:5E:00:53:02"), macs.map { it.text })
        assertEquals(listOf(1, 2, 1), macs.map { it.occurrences })
        assertTrue(macs[0].multicast)
    }

    @Test fun huaweiDisplayMacAddress() {
        val output = """
            |MAC address table of slot 0:
            |-------------------------------------------------------------------------------
            |MAC Address    VLAN/       PEVLAN CEVLAN Port            Type      LSP/LSR-ID
            |               VSI/SI                                              MAC-Tunnel
            |-------------------------------------------------------------------------------
            |0000-5e00-5303 10          -      -      GE0/0/1         dynamic   0/-
            |0200-5e00-5304 10          -      -      GE0/0/2         dynamic   0/-
            |-------------------------------------------------------------------------------
            |Total matching items on slot 0 displayed = 2
        """.trimMargin()
        val macs = extractMacAddresses(output).macs
        assertEquals(listOf("00:00:5E:00:53:03", "02:00:5E:00:53:04"), macs.map { it.text })
        assertTrue(macs[1].locallyAdministered && !macs[1].multicast)
    }

    @Test fun mikrotikBridgeHostPrint() {
        val output = """
            |Flags: X - disabled, I - invalid, D - dynamic, L - local, E - external
            | #    MAC-ADDRESS        VID ON-INTERFACE BRIDGE  AGE
            | 0  D 00:00:5E:00:53:05      ether2       bridge1 2s
            | 1 DL 00:00:5E:00:53:06      bridge1      bridge1
            | 2  D 33:33:00:00:00:01      ether3       bridge1 1m
        """.trimMargin()
        val macs = extractMacAddresses(output).macs
        assertEquals(listOf("00:00:5E:00:53:05", "00:00:5E:00:53:06", "33:33:00:00:00:01"), macs.map { it.text })
        assertTrue(macs[2].multicast && macs[2].locallyAdministered)
    }

    @Test fun lookalikesAreNotMacs() {
        val text = listOf(
            "aa:bb:cc:dd:ee:ff:11",          // seven groups
            "2001:db8:0:1:2:3",              // IPv6-like, groups not two digits
            "fe80::200:5eff:fe00:5301",      // IPv6 with an embedded MAC
            "deadbeef0000.5e00.5301",        // glued to hex
            "0000.5e00.5301.0001",           // a longer dotted run
            "00:00:5e:00:53-01",             // mixed separators
            "00005e005301",                  // bare hex is not accepted
            "0000.5e00.53g1",                // not hex
            "::00:00:5e:00:53:01",           // compressed IPv6 ending in six two-digit groups
            "fe80::00:00:5e:00:53:01",       // the same after a prefix
            "00:00:5e:00:53:01::",           // compressed IPv6 starting with them
            "00:00:5e:00:53:01::1",
            "--00-00-5e-00-53-01",           // dash runs on either side
            "0000.5e00.5301..",
        ).joinToString("\n")
        assertEquals(emptyList(), extractMacAddresses(text).macs)
        // Ordinary punctuation after an address is fine.
        assertEquals(listOf("00:00:5E:00:53:07"), extractMacAddresses("MAC 00:00:5e:00:53:07, port 3.").macs.map { it.text })
        // A single separator followed by a space or the line end is punctuation, not more address.
        assertEquals(listOf("00:00:5E:00:53:08", "00:00:5E:00:53:09"),
            extractMacAddresses("(00:00:5e:00:53:08: up)\n0000.5e00.5309.").macs.map { it.text })
    }

    @Test fun inputLimits() {
        val atLimit = "0000.5e00.5301\n".repeat(MAC_INPUT_MAX_LINES)
        assertEquals(null, extractMacAddresses(atLimit).error)
        assertEquals(MacInputError.TOO_MANY_LINES, extractMacAddresses(atLimit + "x").error)
        assertEquals(MacInputError.TOO_LARGE, extractMacAddresses("a".repeat(MAC_INPUT_MAX_BYTES + 1)).error)
        // Bytes, not chars: 32 769 two-byte chars are 64 KiB + 2 B.
        assertEquals(MacInputError.TOO_LARGE, extractMacAddresses("é".repeat(MAC_INPUT_MAX_BYTES / 2 + 1)).error)
        assertEquals(emptyList(), extractMacAddresses("a".repeat(MAC_INPUT_MAX_BYTES + 1)).macs)
    }

    @Test fun vendorRowsAndExport() {
        val macs = extractMacAddresses("0000.5e00.5301 0200.5e00.5302 0100.5e00.0001 0050.c200.0001 0000.5e00.5301 ac00.0000.0001").macs
        val rows = macVendorRows(macs, oui)
        assertEquals(listOf("ICANN, IANA Department", null, null, "IEEE Registration Authority", null), rows.map { it.vendor })
        val export = macExportRows(rows)
        assertEquals("count=2", export[0].detail)
        assertEquals("locally-administered", export[1].detail)
        assertEquals("multicast", export[2].detail)
        assertEquals("", export[4].detail)
        val csv = exportLan(export, LanExport.CSV)
        assertTrue("\"00:00:5E:00:53:01\",\"ICANN, IANA Department\",\"OUI\"" in csv, csv)
    }
}
