package cz.netkit.shared.wol

import cz.netkit.shared.backup.*
import cz.netkit.shared.lan.MaskInterpretation
import cz.netkit.shared.settings.AppLanguage
import cz.netkit.shared.settings.ThemeMode
import cz.netkit.shared.ssh.SshData
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class WolVpnTest {
    private val pc = WolDevice("pc", "PC", "02:00:5E:10:00:01", TargetMode.CUSTOM, "192.0.2.9", createdAt = 1, updatedAt = 1)
    private val wifi = WifiNetworkInfo(object : WifiNetworkHandle {}, "192.0.2.130", 25)
    private class Vpn(val routed: Boolean = true) : WolVpnHandle {
        override fun covers(address: Ipv4Address) = routed
    }
    private class Platform(val wifi: WifiNetworkInfo?, var vpn: Vpn?, val answer: String) :
        NetworkInfoProvider, WolVpnRouting, PacketSender {
        override val vpnRouting get() = this
        var vpnReads = 0
        val lookups = mutableListOf<WifiNetworkHandle>()
        val writes = mutableListOf<Pair<WifiNetworkHandle, String>>()
        var afterWrite: () -> Unit = {}
        override suspend fun currentWifi() = wifi
        override suspend fun activeVpn(): WolVpnHandle? { vpnReads++; return vpn }
        override suspend fun resolveIpv4(network: WifiNetworkHandle, host: String): Ipv4Address {
            lookups += network
            return requireNotNull(parseIpv4(answer))
        }
        override suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray) {
            if (network !== wifi?.handle && network !== vpn) throw PacketSendException(SendFailure.NETWORK_LOST)
            writes += network to host
            afterWrite()
        }
    }

    @Test fun packetAndDnsRouteMatrix() = runTest {
        val targets = mapOf("192.0.2.129" to true, "192.0.2.255" to true, "192.0.2.127" to false)
        val states = listOf(false, true)
        for (allow in states) for (local in listOf(null, wifi)) for (vpn in listOf(null, Vpn(), Vpn(false))) {
            for ((ip, onLink) in targets) for (byName in states) {
                val host = if (byName) "pc.home.arpa" else ip
                val platform = Platform(local, vpn, ip)
                val result = sendWolWake(pc.copy(customTarget = host, allowVpn = allow), platform, platform, repeatCount = 1)
                val context = "allow=$allow wifi=${local != null} vpn=${vpn?.routed} target=$host address=$ip"
                val expectedFailure = when {
                    !allow && local == null -> SendFailure.NO_WIFI
                    !allow || (local != null && onLink) -> null
                    vpn == null -> SendFailure.NO_VPN
                    !vpn.routed -> SendFailure.NO_VPN_ROUTE
                    else -> null
                }
                val resolver = vpn ?: local?.handle
                assertEquals(if (allow && byName) listOfNotNull(resolver) else emptyList(), platform.lookups, context)
                assertEquals(if (allow) 1 else 0, platform.vpnReads, context)
                if (expectedFailure != null) {
                    assertEquals(WolWakeResult.Failed(expectedFailure), result, context)
                    assertTrue(platform.writes.isEmpty(), context)
                } else {
                    val network = if (!allow || (local != null && onLink)) requireNotNull(local).handle else requireNotNull(vpn)
                    assertSame(network, assertIs<WolWakeResult.Sent>(result).network.handle, context)
                    assertEquals(listOf(network to if (allow) ip else host), platform.writes, context)
                }
            }
        }
    }

    @Test fun vpnReplacementDuringSeriesStopsBeforeSecondPacket() = runTest {
        val original = Vpn()
        val platform = Platform(wifi, original, "198.51.100.4")
        platform.afterWrite = { platform.vpn = Vpn() }
        val result = sendWolWake(pc.copy(customTarget = "pc.home.arpa", allowVpn = true), platform, platform)
        assertEquals(WolWakeResult.Failed(SendFailure.NETWORK_LOST), result)
        assertEquals(original to platform.answer, platform.writes.single())
        assertSame(original, platform.lookups.single())
        assertEquals(1, platform.vpnReads)
    }

    @Test fun probesAndPacketsUseSameNetworkAndPinnedAddress() = runTest {
        for (answer in listOf("192.0.2.200", "198.51.100.8")) {
            val vpn = Vpn()
            val platform = Platform(wifi, vpn, answer)
            val device = pc.copy(allowVpn = true, customTarget = "pc.home.arpa", probeHost = "PC.home.arpa", probeEnabled = true)
            val probes = mutableListOf<Pair<WifiNetworkHandle, String>>()
            val store = object : WolDeviceStore {
                override suspend fun load() = listOf(device)
                override suspend fun save(devices: List<WolDevice>) = error("Unexpected save")
            }
            val controller = WolController(store, platform, platform, this, { testScheduler.currentTime }, { "unused" },
                prober = object : WakeProber {
                    override suspend fun probe(network: WifiNetworkHandle, host: String, port: Int?): WakeProbeStatus {
                        probes += network to host
                        return if (platform.writes.isEmpty()) WakeProbeStatus.NO_RESPONSE else WakeProbeStatus.RESPONDS
                    }
                }, monotonicMillis = { testScheduler.currentTime })
            advanceUntilIdle()
            controller.wake(pc.id)
            advanceUntilIdle()
            val expected = (if (answer == "192.0.2.200") wifi.handle else vpn) to answer
            assertEquals(List(3) { expected }, platform.writes)
            assertEquals(List(2) { expected }, probes)
            assertSame(vpn, platform.lookups.single())
            assertEquals(WakeProbeStatus.RESPONDS, controller.state.value.probes[pc.id])
            assertEquals(expected.first === vpn, controller.state.value.outcomes.getValue(pc.id).viaVpn)
        }
    }

    @Test fun widgetFingerprintsStatusesAndSecureOnBinding() = runTest {
        val enabled = pc.copy(allowVpn = true)
        assertEquals("b1651e9e8e47e02b", wolDeviceKey(pc))
        assertEquals("0128247b6b58cc9a", wolDeviceBindingKey(pc))
        assertEquals(wolDeviceKey(pc), wolDeviceKey(enabled))
        assertNotEquals(wolDeviceBindingKey(pc), wolDeviceBindingKey(enabled))
        assertEquals(secureOnBinding(pc), secureOnBinding(enabled))
        val platform = Platform(null, Vpn(), "")
        val protected = enabled.copy(secureOnRequired = true)
        assertEquals(WolWakeResult.Failed(SendFailure.SECURE_ON_UNAVAILABLE),
            sendWolWake(protected, platform, platform, secureOn = { secureOnPasswordForSend(protected, null) }))
        assertTrue(platform.writes.isEmpty())
        assertEquals(WolWidgetStatus.SENT_VPN, wolWidgetStatus(sendWolWake(enabled, platform, platform)))
        for ((reason, status) in mapOf(SendFailure.NO_VPN to WolWidgetStatus.NO_VPN,
            SendFailure.NO_VPN_ROUTE to WolWidgetStatus.NO_VPN_ROUTE, SendFailure.NETWORK_LOST to WolWidgetStatus.NETWORK_LOST)) {
            assertEquals(status, wolWidgetStatus(WolWakeResult.Failed(reason)))
            assertTrue(wolWidgetView(configuredWolWidgetState(pc).copy(status = status), 0).error)
        }
    }

    @Test fun jsonBackupAndCsvCompatibility() {
        val enabled = pc.copy(allowVpn = true)
        val oldJson = """{"schema":1,"devices":[{"id":"pc","name":"PC","mac":"02:00:5E:10:00:01","targetMode":"CUSTOM","customTarget":"192.0.2.9","createdAt":1,"updatedAt":1}]}"""
        assertEquals(pc, decodeWolImport(oldJson.encodeToByteArray()).single())
        assertFalse("allowVpn" in encodeWolExport(listOf(pc)).decodeToString())
        val exported = encodeWolExport(listOf(enabled))
        assertTrue(""""allowVpn":true""" in exported.decodeToString())
        assertEquals(enabled, decodeWolImport(exported).single())
        val invalid = exported.decodeToString().replace("CUSTOM", "AUTO_BROADCAST")
        assertEquals(WolImportFailure.INVALID_DEVICE, assertFailsWith<WolImportException> { decodeWolImport(invalid.encodeToByteArray()) }.reason)
        val backup = configurationBackup(SshData(), listOf(enabled), BackupTools("", "1", "16", true,
            "192.0.2.0/24", "22", MaskInterpretation.NETMASK), emptyList(), BackupServers(null, "", 5201),
            BackupSettings(ThemeMode.SYSTEM, AppLanguage.SYSTEM, true))
        assertEquals(enabled, decodeBackup(encodeBackup(backup)).devices.single())
        val csv = encodeWolCsvExport(listOf(enabled), { null }, "Group")
        assertFalse(decodeWolCsvImport(csv, 1) { it }.devices.single().allowVpn)
    }
}
