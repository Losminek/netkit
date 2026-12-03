package cz.netkit.shared.report

import cz.netkit.shared.net.InternetValidation
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.net.internetValidation
import cz.netkit.shared.speed.SpeedEngine
import cz.netkit.shared.speed.SpeedRecord
import cz.netkit.shared.wifi.WifiBand
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiagnosticReportTest {
    private val speed = SpeedRecord(timestampMs = 1_764_665_103_042, engine = SpeedEngine.LIBRESPEED, serverName = "Praha (example)",
        downloadMbps = 512.345, uploadMbps = 98.76, idleLatencyMs = 7.25, idleJitterMs = 0.84, ssid = "HomeNet", networkKind = NetKind.WIFI)
    private val iperf = SpeedRecord(timestampMs = 1_764_665_200_000, engine = SpeedEngine.IPERF3, serverName = "192.0.2.10:5201",
        downloadMbps = 940.0, retransmits = 12, networkKind = NetKind.WIFI, partial = true)

    private fun input(
        wifi: DiagnosticWifiInput? = DiagnosticWifiInput("HomeNet", "AA:BB:CC:00:11:22", -58, 866, 780, 5180, 36, WifiBand.GHZ_5, 80, "802.11ax"),
    ) = DiagnosticReportInput(
        generatedAtMs = 1_764_666_000_000, appVersion = "2.0.0", networkKind = NetKind.WIFI, metered = false, interfaceName = "wlan0",
        ipv4 = "192.168.1.50", ipv6 = "2001:DB8:0:0::50%wlan0", gateway = "192.168.1.1", dnsServers = listOf("192.168.1.1", "not-an-ip", "2001:db8::53"),
        privateDns = false, privateDnsHost = "ignored.example", dhcpServer = "192.168.1.1", mtu = 1500, wifi = wifi,
        gatewayLatency = DiagnosticLatencyInput("192.168.1.1", listOf(1.0, 2.0, null, 3.0)),
        internetLatency = DiagnosticLatencyInput("192.0.2.53", listOf(10.0, 12.0, 11.0, 13.0)),
        publicIp = DiagnosticPublicIpInput("203.0.113.7", "2001:db8:1::7", 5610, "O2 Czech\u0007 Republic"),
        lastSpeedTest = speed, lastIperf3 = iperf,
    )

    @Test fun defaultsOmitSsidBssidAndPublicIp() {
        val report = buildDiagnosticReport(input())
        assertNull(report.wifi!!.ssid)
        assertNull(report.wifi!!.bssid)
        assertNull(report.publicIp)
        val json = diagnosticReportJson(report)
        val text = diagnosticReportText(report)
        for (value in listOf("HomeNet", "aa:bb:cc", "AA:BB:CC", "203.0.113.7", "2001:db8:1::7", "5610", "O2 Czech")) {
            assertFalse(value in json, "JSON leaks $value")
            assertFalse(value in text, "text leaks $value")
        }
    }

    @Test fun optionsIncludeIdentifiersSanitized() {
        val report = buildDiagnosticReport(input(), DiagnosticReportOptions(includeSsid = true, includeBssid = true, includePublicIp = true))
        assertEquals("HomeNet", report.wifi!!.ssid)
        assertEquals("aa:bb:cc:00:11:22", report.wifi!!.bssid)
        val publicIp = assertNotNull(report.publicIp)
        assertEquals("203.0.113.7", publicIp.ipv4)
        assertEquals(5610L, publicIp.asn)
        assertEquals("O2 Czech  Republic", publicIp.provider, "control characters become spaces like the LAN export")
        val text = diagnosticReportText(report)
        assertTrue("SSID: HomeNet" in text)
        assertTrue("ASN: AS5610" in text)
    }

    @Test fun networkValuesAreValidatedAndCanonical() {
        val net = buildDiagnosticReport(input(), DiagnosticReportOptions(includePublicIp = true)).network
        assertEquals("wifi", net.type)
        assertEquals("2001:db8::50", net.ipv6)
        assertEquals(listOf("192.168.1.1", "2001:db8::53"), net.dns, "a non-numeric resolver is dropped, never shown raw")
        assertNull(net.privateDnsHost, "host only when Private DNS is active")
        assertEquals(1500, net.mtu)
        val odd = buildDiagnosticReport(input().copy(mtu = 0, dhcpServer = "0.0.0.0", privateDns = true)).network
        assertNull(odd.mtu)
        assertNull(odd.dhcpServer)
        assertNull(odd.privateDnsHost)
    }

    /** Revize kolo 1 (P1): publicly routable link addresses follow the public-IP consent. */
    @Test fun publicInterfaceAddressesNeedConsent() {
        val public = input().copy(ipv4 = "198.51.100.7", ipv6 = "2001:db8:2::7", gateway = "198.51.100.1", dhcpServer = "198.51.100.1",
            gatewayLatency = DiagnosticLatencyInput("198.51.100.1", listOf(1.0)))
        val hidden = buildDiagnosticReport(public)
        assertNull(hidden.network.ipv4)
        assertNull(hidden.network.ipv6)
        assertNull(hidden.network.gateway)
        assertNull(hidden.network.dhcpServer)
        assertNull(hidden.gatewayLatency!!.target)
        assertEquals(1, hidden.gatewayLatency!!.received, "the measurement stays, only the address goes")
        for (text in listOf(diagnosticReportText(hidden), diagnosticReportJson(hidden))) {
            assertFalse("198.51.100" in text || "2001:db8:2" in text, text)
        }
        val shown = buildDiagnosticReport(public, DiagnosticReportOptions(includePublicIp = true))
        assertEquals("198.51.100.7", shown.network.ipv4)
        assertEquals("2001:db8:2::7", shown.network.ipv6)
        assertEquals("198.51.100.1", shown.gatewayLatency!!.target)
        // Local scopes are not identifying and stay by default; resolvers are not the user's address.
        val local = buildDiagnosticReport(input().copy(ipv4 = "100.64.1.2", ipv6 = "fd00::5", gateway = "10.0.0.1",
            dnsServers = listOf("192.0.2.53")))
        assertEquals("100.64.1.2", local.network.ipv4)
        assertEquals("fd00::5", local.network.ipv6)
        assertEquals("10.0.0.1", local.network.gateway)
        assertEquals(listOf("192.0.2.53"), local.network.dns)
    }

    /** Revize kolo 1 (kontrola P2): without a public-IP lookup the consent still covers a known global address. */
    @Test fun consentSwitchAvailableWithoutLookup() {
        val noLookup = input().copy(publicIp = null, lastIperf3 = null, ipv4 = "192.168.1.50", ipv6 = "2001:db8:2::7", gateway = "192.168.1.1",
            dhcpServer = "192.168.1.1", gatewayLatency = DiagnosticLatencyInput("192.168.1.1", listOf(1.0)))
        assertTrue(hasConsentableAddresses(noLookup))
        assertEquals("2001:db8:2::7", buildDiagnosticReport(noLookup, DiagnosticReportOptions(includePublicIp = true)).network.ipv6)
        assertNull(buildDiagnosticReport(noLookup).network.ipv6)
        val privateOnly = noLookup.copy(ipv6 = "fd00::7")
        assertFalse(hasConsentableAddresses(privateOnly), "nothing to include: the switch stays disabled")
        assertTrue(hasConsentableAddresses(privateOnly.copy(publicIp = DiagnosticPublicIpInput("203.0.113.7", null, null, null))))
        assertTrue(hasConsentableAddresses(privateOnly.copy(gateway = "198.51.100.1")))
    }

    @Test fun iperfEndpointOnlyAppearsWithConsentUnlessLocal() {
        val base = input().copy(publicIp = null, ipv6 = null)
        val options = DiagnosticReportOptions(includePublicIp = true)
        for (endpoint in listOf("203.0.113.25:5217", "home.example.org:5217", "[2001:db8::25]:5217",
                "[::ffff:203.0.113.25]:5217", "192.168.1.25:bad")) {
            val record = iperf.copy(serverName = endpoint)
            val snapshot = base.copy(lastIperf3 = record)
            assertTrue(hasConsentableAddresses(snapshot), endpoint)
            val hidden = buildDiagnosticReport(snapshot)
            assertEquals("?", hidden.iperf3!!.server)
            assertEquals(940.0, hidden.iperf3!!.downloadMbps)
            for (output in listOf(diagnosticReportText(hidden), diagnosticReportJson(hidden))) {
                assertFalse(endpoint.substringBeforeLast(':') in output || "5217" in output)
            }
            assertEquals(endpoint, buildDiagnosticReport(snapshot, options).iperf3!!.server)
            assertTrue(endpoint in speedShareText(record))
        }
        for (endpoint in listOf("10.0.0.25:5217", "[fd00::25]:5217", "[::ffff:192.168.1.25]:5217")) {
            val snapshot = base.copy(lastIperf3 = iperf.copy(serverName = endpoint))
            assertFalse(hasConsentableAddresses(snapshot), endpoint)
            assertEquals(endpoint, buildDiagnosticReport(snapshot).iperf3!!.server)
        }
    }

    @Test fun privateDnsStatusIsVisibleButItsHostnameRequiresConsent() {
        val host = "account.dns.example.org"
        val snapshot = input().copy(publicIp = null, ipv6 = null, lastIperf3 = null, privateDns = true, privateDnsHost = host)
        val hidden = buildDiagnosticReport(snapshot)
        assertTrue(hidden.network.privateDns)
        assertTrue(hasConsentableAddresses(snapshot))
        assertFalse(host in diagnosticReportText(hidden) || host in diagnosticReportJson(hidden))
        val options = DiagnosticReportOptions(includePublicIp = true)
        assertEquals(host, buildDiagnosticReport(snapshot, options).network.privateDnsHost)
        val inactive = snapshot.copy(privateDns = false)
        assertFalse(hasConsentableAddresses(inactive))
        assertNull(buildDiagnosticReport(inactive, options).network.privateDnsHost)
        assertFalse(hasConsentableAddresses(snapshot.copy(privateDnsHost = " ")))
    }

    @Test fun latencyIsLastMinuteStatistics() {
        val report = buildDiagnosticReport(input())
        val gateway = assertNotNull(report.gatewayLatency)
        assertEquals(4, gateway.sent)
        assertEquals(3, gateway.received)
        assertEquals(25.0, gateway.lossPercent)
        assertEquals(1.0, gateway.minMs)
        assertEquals(2.0, gateway.avgMs)
        assertEquals(3.0, gateway.maxMs)
        assertEquals(1.0, gateway.jitterMs, "jitter counts adjacent replies only")
        assertEquals(DIAGNOSTIC_LATENCY_WINDOW_S, report.latencyWindowSeconds)
        val text = diagnosticReportText(report)
        assertTrue("Gateway: 192.168.1.1: 1/2/3 ms, loss 25 % (3/4)" in text, text)
        val empty = buildDiagnosticReport(input().copy(gatewayLatency = DiagnosticLatencyInput("192.168.1.1", emptyList()), internetLatency = null))
        assertNull(empty.gatewayLatency)
        assertTrue("Internet: no data" in diagnosticReportText(empty))
    }

    @Test fun speedAndIperfComeFromTheirEngines() {
        val report = buildDiagnosticReport(input())
        assertEquals("librespeed", report.speedTest!!.engine)
        assertEquals(512.3, report.speedTest!!.downloadMbps)
        assertEquals("2025-12-02T08:45:03.042Z", report.speedTest!!.time)
        assertEquals("iperf3", report.iperf3!!.engine)
        assertEquals(12L, report.iperf3!!.retransmits)
        // A record of the wrong engine in a slot is ignored rather than mislabelled.
        val swapped = buildDiagnosticReport(input().copy(lastSpeedTest = iperf, lastIperf3 = speed))
        assertNull(swapped.speedTest)
        assertNull(swapped.iperf3)
        assertFalse("HomeNet" in diagnosticReportJson(report), "the speed record's SSID never enters the report")
    }

    @Test fun cellularWithoutWifiSectionAndJsonRoundTrip() {
        val report = buildDiagnosticReport(input(wifi = null).copy(networkKind = NetKind.CELLULAR, gatewayLatency = null, metered = true))
        assertNull(report.wifi)
        val text = diagnosticReportText(report)
        assertFalse("== Wi-Fi ==" in text)
        assertFalse("Gateway: no data" in text, "no gateway row without Wi-Fi")
        assertTrue("Network type: Mobile data" in text)
        assertEquals(report, Json.decodeFromString(DiagnosticReport.serializer(), diagnosticReportJson(report)))
    }

    /**
     * D31 / zadání 53: cell identity (cell ID, TAC/LAC, PCI, EARFCN, operator codes) is location
     * data and stays on the phone; SSH and SecureOn secrets never leave their stores. The report
     * model has no field that could carry them: checked on the serial descriptor (every nested
     * class) and on the keys of a fully populated JSON report.
     */
    @Test fun reportModelHasNoCellOrSecretFields() {
        val names = descriptorNames(DiagnosticReport.serializer().descriptor)
        val keys = jsonKeys(Json.parseToJsonElement(diagnosticReportJson(buildDiagnosticReport(input(),
            DiagnosticReportOptions(includeSsid = true, includeBssid = true, includePublicIp = true)))))
        assertTrue(keys.isNotEmpty() && names.containsAll(keys))
        val exact = setOf("ci", "eci", "nci", "cid", "tac", "lac", "pci", "psc", "bsic", "mcc", "mnc", "enb", "gnb", "arfcn", "earfcn",
            "nrarfcn", "uarfcn", "imsi", "imei", "iccid", "lat", "lon", "latitude", "longitude")
        val parts = listOf("cell", "sim", "operator", "carrier", "rsrp", "rsrq", "sinr", "secureon", "password", "passphrase", "secret",
            "privatekey", "key", "token", "credential", "snippet", "ssh", "location")
        for (name in names) {
            val lower = name.lowercase()
            assertFalse(lower in exact, "report field '$name' could carry cell identity")
            parts.forEach { part -> assertFalse(part in lower, "report field '$name' matches forbidden '$part'") }
        }
    }

    @Test fun speedShareTextOmitsSsidByDefault() {
        val text = speedShareText(speed)
        assertTrue(text.startsWith("NetKit speed test\nTime: 2025-12-02T08:45:03.042Z\nNetwork type: Wi-Fi\nServer: Praha (example)\n"), text)
        assertTrue("Download: 512.3 Mb/s" in text)
        assertTrue("Latency: 7.3 ms" in text || "Latency: 7.2 ms" in text)
        assertTrue("Jitter: 0.8 ms" in text)
        assertFalse("HomeNet" in text)
        assertTrue("SSID: HomeNet" in speedShareText(speed, includeSsid = true))
        val iperfText = speedShareText(iperf)
        assertTrue("Engine: iperf3" in iperfText && "Retransmits: 12" in iperfText && "incomplete result: yes" in iperfText, iperfText)
    }

    @Test fun internetValidationIsReportedWhenKnown() {
        assertNull(buildDiagnosticReport(input()).network.internet)
        val unknown = diagnosticReportText(buildDiagnosticReport(input()))
        assertFalse("validated" in unknown || "captive portal" in unknown, unknown)
        val cases = mapOf(
            InternetValidation.VALIDATED to ("validated" to "Internet: validated by the system"),
            InternetValidation.CAPTIVE_PORTAL to ("captive_portal" to "Internet: captive portal (sign-in required)"),
            InternetValidation.NOT_VALIDATED to ("not_validated" to "Internet: not validated"),
        )
        for ((value, expected) in cases) {
            val report = buildDiagnosticReport(input().copy(internet = value))
            assertEquals(expected.first, report.network.internet)
            assertTrue("\"internet\": \"${expected.first}\"" in diagnosticReportJson(report))
            assertTrue(expected.second in diagnosticReportText(report), diagnosticReportText(report))
        }
        assertEquals(InternetValidation.CAPTIVE_PORTAL, internetValidation(validated = true, captivePortal = true))
        assertEquals(InternetValidation.VALIDATED, internetValidation(validated = true, captivePortal = false))
        assertEquals(InternetValidation.NOT_VALIDATED, internetValidation(validated = false, captivePortal = false))
    }

    @Test fun localizedLabelsAreUsed() {
        val labels = ReportLabels { key -> if (key == ReportLabel.TITLE) "Diagnostický report" else ReportLabels.english.label(key) }
        assertTrue(diagnosticReportText(buildDiagnosticReport(input()), labels).startsWith("Diagnostický report\n"))
    }

    @Test fun numberFormatting() {
        assertEquals("12.3", num(12.34))
        assertEquals("0", num(0.0))
        assertEquals("1500", num(1500.0))
        assertEquals("–", num(null))
        assertEquals("–", num(Double.NaN))
        assertEquals("-0.5", num(-0.5))
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun descriptorNames(descriptor: SerialDescriptor, seen: MutableSet<String> = mutableSetOf()): Set<String> {
        if (!seen.add(descriptor.serialName)) return emptySet()
        return buildSet {
            for (i in 0 until descriptor.elementsCount) {
                if (descriptor.kind == StructureKind.CLASS) add(descriptor.getElementName(i))
                addAll(descriptorNames(descriptor.getElementDescriptor(i), seen))
            }
        }
    }

    private fun jsonKeys(element: JsonElement): Set<String> = when (element) {
        is JsonObject -> element.keys + element.values.flatMap { jsonKeys(it) }
        is JsonArray -> element.flatMap { jsonKeys(it) }.toSet()
        else -> emptySet()
    }
}
