package cz.netkit.shared.diagnose

import cz.netkit.shared.lan.ipv4Number
import cz.netkit.shared.net.InternetValidation.*
import cz.netkit.shared.net.NetKind
import kotlin.test.*

class ConnectionDiagnosisTest {
    private val wifi = ConnectionFacts(kind = NetKind.WIFI, rssi = -55, ipv4 = "192.168.1.2",
        gateway = "192.168.1.1", ipTarget = "203.0.113.1", validation = VALIDATED, gatewayReply = true, dnsReply = true, ipReply = true)

    @Test fun orderAndSilentGateway() {
        val result = diagnose(wifi.copy(gatewayReply = false))
        assertEquals(DiagnosisStep.entries.toList(), result.steps.keys.toList())
        assertEquals(StepStatus.NOTE, result.steps[DiagnosisStep.GATEWAY])
        assertEquals(Conclusion.PASSED, result.conclusion)
        assertEquals(StepStatus.WARNING, diagnose(wifi.copy(rssi = -90)).steps[DiagnosisStep.CONNECTION])
    }

    @Test fun silentGatewayNeedsIndependentEvidenceOfInternet() {
        val silent = wifi.copy(validation = NOT_VALIDATED, gatewayReply = false)
        assertEquals(StepStatus.NOTE, diagnose(silent).steps[DiagnosisStep.GATEWAY])
        assertEquals(StepStatus.NOTE, diagnose(silent.copy(validation = VALIDATED, ipReply = false)).steps[DiagnosisStep.GATEWAY])
        for (f in listOf(silent.copy(ipReply = false), silent.copy(ipTarget = "10.0.0.1"))) {
            assertEquals(StepStatus.WARNING, diagnose(f).steps[DiagnosisStep.GATEWAY])
        }
    }

    @Test fun validatedInternetAndWorkingDnsWithNoEcho() {
        val ipv6Only = wifi.copy(ipv4 = null, ipv6 = "fd00::7", gateway = "fe80::1")
        for (network in listOf(wifi, ipv6Only, wifi.copy(ipTarget = "10.0.0.1"))) {
            for (reply in listOf(false, null)) {
                val facts = network.copy(ipReply = reply)
                val result = diagnose(facts)
                assertEquals(Conclusion.VALIDATED_WITHOUT_ECHO, result.conclusion)
                assertEquals(StepStatus.OK, result.steps[DiagnosisStep.INTERNET])
                assertEquals(Conclusion.INCONCLUSIVE, diagnose(facts.copy(validation = NOT_VALIDATED)).conclusion)
                assertEquals(Conclusion.INCONCLUSIVE, diagnose(facts.copy(dnsReply = null)).conclusion)
                assertEquals(Conclusion.PORTAL, diagnose(facts.copy(validation = CAPTIVE_PORTAL)).conclusion)
                assertEquals(Conclusion.DNS, diagnose(facts.copy(dnsReply = false)).conclusion)
            }
        }
    }

    @Test fun distinguishDnsFromUpstreamAndPortal() {
        val dns = wifi.copy(validation = NOT_VALIDATED, dnsReply = false)
        val upstream = dns.copy(ipReply = false)
        assertEquals(Conclusion.DNS, diagnose(dns).conclusion)
        assertEquals(Conclusion.PRIVATE_DNS, diagnose(dns.copy(privateDns = PrivateDnsMode.CUSTOM)).conclusion)
        assertEquals(Conclusion.DNS, diagnose(dns.copy(privateDns = PrivateDnsMode.AUTOMATIC)).conclusion)
        assertEquals(Conclusion.UPSTREAM, diagnose(upstream).conclusion)
        assertEquals(Conclusion.INCONCLUSIVE, diagnose(upstream.copy(gatewayReply = null)).conclusion)
        assertEquals(Conclusion.INCONCLUSIVE, diagnose(dns.copy(ipTarget = "10.0.0.1")).conclusion)
        assertEquals(Conclusion.INCONCLUSIVE, diagnose(dns.copy(ipTarget = null)).conclusion)
        for (f in listOf(dns, upstream)) assertEquals(Conclusion.PORTAL, diagnose(f.copy(validation = CAPTIVE_PORTAL)).conclusion)
    }

    @Test fun noWifiMeasurementsOnOtherTransports() {
        for (kind in listOf(NetKind.VPN, NetKind.CELLULAR, NetKind.ETHERNET)) {
            val result = diagnose(wifi.copy(kind = kind, rssi = -99))
            assertEquals(kind, result.facts.kind)
            assertEquals(StepStatus.OK, result.steps[DiagnosisStep.CONNECTION])
            assertEquals(StepStatus.SKIPPED, result.steps[DiagnosisStep.GATEWAY])
        }
    }

    @Test fun linkLocalIsEvidenceAboutIpv4Only() {
        val first = ipv4Number("169.254.0.0")!!
        val last = ipv4Number("169.254.255.255")!!
        assertFalse(isLinkLocalIpv4(first - 1))
        assertTrue(isLinkLocalIpv4(first))
        assertTrue(isLinkLocalIpv4(last))
        assertFalse(isLinkLocalIpv4(last + 1))
        val f = wifi.copy(ipv4 = "169.254.9.4", ipReply = false, validation = NOT_VALIDATED)
        assertEquals(Conclusion.DHCP, diagnose(f).conclusion)
        assertEquals(Conclusion.DHCP, diagnose(f.copy(ipv6 = "fe80::a")).conclusion)
        assertEquals(StepStatus.WARNING, diagnose(f).steps[DiagnosisStep.ADDRESS])
        assertEquals(Conclusion.INCONCLUSIVE, diagnose(f.copy(ipv6 = "fd00::7")).conclusion)
        assertEquals(Conclusion.INCONCLUSIVE, diagnose(f.copy(ipv4 = "10.254.9.4")).conclusion)
        assertEquals(Conclusion.PORTAL, diagnose(f.copy(validation = CAPTIVE_PORTAL)).conclusion)
    }

    @Test fun missingEvidenceIsNotAFailure() {
        val empty = diagnose(ConnectionFacts())
        assertTrue(empty.steps.values.all { it == StepStatus.UNKNOWN })
        assertEquals(Conclusion.INCONCLUSIVE, empty.conclusion)
        val offline = diagnose(ConnectionFacts(offline = true))
        assertEquals(Conclusion.OFFLINE, offline.conclusion)
        assertEquals(5, offline.steps.values.count { it == StepStatus.SKIPPED })
        val partial = diagnose(ConnectionFacts(NetKind.WIFI))
        assertEquals(5, partial.steps.values.count { it == StepStatus.UNKNOWN })
        assertEquals(Conclusion.INCONCLUSIVE, partial.conclusion)
        assertEquals(Conclusion.INCONCLUSIVE, diagnose(wifi.copy(ipReply = false, validation = null)).conclusion)
    }

    @Test fun shareOnlyCanonicalLocalLiteralsEvenWithIdentifiersInInputs() {
        fun share(f: ConnectionFacts) = diagnosisShareText(diagnose(f), { it.name }, { it.name }, { it.name })
        val ssid = "FixtureWiFi"
        val bssid = "02:00:00:ab:cd:ef"
        val public4 = "203.0.113.34"
        val public6 = "2001:db8::1111"
        val text = share(wifi.copy(ipv4 = public4, ipv6 = public6, gateway = ssid, dnsName = ssid, ipTarget = public4)) +
            share(wifi.copy(ipv4 = bssid, ipv6 = "fd00::2%$ssid"))
        for (hidden in listOf(ssid, bssid, public4, public6)) assertFalse(hidden in text)
        assertTrue("fd00::2" in text)
        assertTrue("192.168.1.1" in text)
    }
}
