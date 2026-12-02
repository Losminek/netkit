package cz.netkit.shared.lan

import cz.netkit.shared.wol.TargetMode
import cz.netkit.shared.wol.WolDevice
import cz.netkit.shared.wol.WolDeviceDraft
import cz.netkit.shared.wol.validateDevice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Probudit" vs "Přidat do WoL" on the LAN device card (zadání 36 AC-005); documentation IPs, test MACs. */
class LanWolTest {
    private fun lan(address: String, vararg names: LanDeviceName, mac: String? = null, self: Boolean = false) =
        LanDevice(address, names = names.toList(), firstSeenElapsedMs = 0, lastSeenElapsedMs = 0, method = LanAliveMethod.ICMP,
            isSelf = self, netBiosMac = mac)
    private fun wol(id: String, probeHost: String?) =
        WolDevice(id, "PC $id", "02:00:5E:10:00:01", TargetMode.AUTO_BROADCAST, probeHost = probeHost, createdAt = 1, updatedAt = 1)

    private fun wake(vararg ids: String) = LanWolAction.Wake(ids.map { LanWolCandidate(it, "PC $it") })

    @Test fun matchingProbeHostOffersWake() {
        val saved = listOf(wol("a", "192.0.2.9"), wol("b", "192.0.2.10"))
        assertEquals(wake("b"), lanWolAction(lan("192.0.2.10"), saved))
        // By name only when no device has the exact address: NetBIOS/mDNS/PTR, case and ".local" insensitive.
        val named = lan("192.0.2.20", LanDeviceName(LanNameSource.NETBIOS, "PRACOVNA"), LanDeviceName(LanNameSource.MDNS, "nas"))
        assertEquals(wake("n"), lanWolAction(named, listOf(wol("n", "pracovna"))))
        assertEquals(wake("m"), lanWolAction(named, listOf(wol("m", "NAS.local"))))
        assertEquals(wake("t"), lanWolAction(named, listOf(wol("t", " nas. "))))
    }

    @Test fun exactAddressOutranksAnUntrustedName() {
        // Host B announces the name of profile A; profile B has B's exact IP → only B is offered.
        val hostB = lan("192.0.2.11", LanDeviceName(LanNameSource.NETBIOS, "PC-A"))
        assertEquals(wake("b"), lanWolAction(hostB, listOf(wol("a", "pc-a"), wol("b", "192.0.2.11"))))
        // Only names match, but two saved devices: both offered, the user picks by the named button.
        assertEquals(wake("a", "c"), lanWolAction(hostB, listOf(wol("a", "pc-a"), wol("c", "PC-A.local"), wol("x", "192.0.2.99"))))
        // Two devices with the same exact address: both offered.
        assertEquals(wake("p", "q"), lanWolAction(lan("192.0.2.12"), listOf(wol("p", "192.0.2.12"), wol("q", "192.0.2.12"))))
        // A name equal to some other address does not count as that address.
        assertEquals(wake("r"), lanWolAction(lan("192.0.2.13", LanDeviceName(LanNameSource.PTR, "192.0.2.14")),
            listOf(wol("r", "192.0.2.13"), wol("s", "192.0.2.14"))))
    }

    @Test fun exactMatchIsAParsedAddressNotANormalizedName() {
        // A profile whose hostname only looks like the address after dropping ".local" is not an exact match.
        val host = lan("192.0.2.11")
        assertEquals(wake("ip"), lanWolAction(host, listOf(wol("fake", "192.0.2.11.local"), wol("ip", "192.0.2.11"))))
        assertIs<LanWolAction.Add>(lanWolAction(host, listOf(wol("fake", "192.0.2.11.local"))))
        // Nor does it match a host that announces the address as its name.
        val named = lan("192.0.2.12", LanDeviceName(LanNameSource.PTR, "192.0.2.11"))
        assertIs<LanWolAction.Add>(lanWolAction(named, listOf(wol("fake", "192.0.2.11.local"), wol("x", "192.0.2.11"))))
        // Leading zeros or spaces in a saved IPv4 still compare as the same address.
        assertEquals(wake("sp"), lanWolAction(host, listOf(wol("sp", " 192.0.2.11 "))))
    }

    @Test fun otherwiseAddPrefillsAddressNameAndNetBiosMac() {
        val windows = lan("192.0.2.30", LanDeviceName(LanNameSource.NETBIOS, "HERNI-PC"), mac = "02:00:5e:10:ab:cd")
        val add = assertIs<LanWolAction.Add>(lanWolAction(windows, listOf(wol("x", "192.0.2.31"), wol("y", null))))
        assertEquals(WolDeviceDraft(name = "HERNI-PC", mac = "02:00:5E:10:AB:CD", probeHost = "192.0.2.30"), add.draft)
        // The prefilled draft is a valid device once the user saves it.
        assertTrue(validateDevice(add.draft).isValid)
        // No name and no NetBIOS MAC: the IP as name, MAC left for the user (Android 10+ has no ARP access).
        val bare = assertIs<LanWolAction.Add>(lanWolAction(lan("192.0.2.40"), emptyList()))
        assertEquals(WolDeviceDraft(name = "192.0.2.40", mac = "", probeHost = "192.0.2.40"), bare.draft)
    }

    @Test fun thePhoneItselfHasNoWolAction() {
        assertNull(lanWolAction(lan("192.0.2.2", self = true), listOf(wol("p", "192.0.2.2"))))
    }

    @Test fun netBiosMacIsStoredOnlyWhenValid() {
        val base = listOf(lan("192.0.2.50"))
        assertEquals("02:00:5E:10:AB:CD", updateLanDeviceNames(base, "192.0.2.50", emptyList(), netBiosMac = "02-00-5E-10-AB-CD").single().netBiosMac)
        assertNull(updateLanDeviceNames(base, "192.0.2.50", emptyList(), netBiosMac = "not a mac").single().netBiosMac)
        // A later reply without MAC keeps the earlier one.
        val kept = updateLanDeviceNames(updateLanDeviceNames(base, "192.0.2.50", emptyList(), netBiosMac = "02:00:5E:10:AB:CD"), "192.0.2.50", emptyList())
        assertEquals("02:00:5E:10:AB:CD", kept.single().netBiosMac)
    }
}
