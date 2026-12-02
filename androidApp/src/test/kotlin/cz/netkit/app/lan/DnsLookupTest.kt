package cz.netkit.app.lan

import android.net.DnsResolver
import cz.netkit.app.R
import java.io.File
import java.io.IOException
import java.net.InetAddress
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.*

class DnsLookupTest {
    @Test fun callbackSeparatesEmptyAnswerRcodesAndResolverFailure() {
        val errors = mutableListOf<DnsFailure>()
        val callback = LookupCallback { errors += it.exceptionOrNull() as DnsFailure }
        callback.onAnswer(emptyList(), 0)
        callback.onAnswer(emptyList(), 3)
        callback.onAnswer(emptyList(), 2)
        callback.onError(DnsResolver.DnsException(DnsResolver.ERROR_SYSTEM, IOException()))
        assertEquals(listOf(R.string.lan_dns_no_record, R.string.lan_dns_nxdomain, R.string.lan_dns_rcode,
            R.string.lan_dns_resolver), errors.map { it.resource })
        assertEquals(listOf(null, null, 2, null), errors.map { it.rcode })
    }

    @Test fun dnsDiagnosticsHaveCzechAndEnglishResources() {
        val expected = setOf("lan_dns_nxdomain", "lan_dns_no_record", "lan_dns_rcode", "lan_dns_unknown",
            "lan_dns_resolver", "lan_dns_timeout")
        for (folder in listOf("values", "values-en")) {
            val xml = File("src/main/res/$folder/strings_lan.xml")
            val strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml).getElementsByTagName("string")
            val keys = (0 until strings.length).map { strings.item(it) }.filter { it.textContent.isNotBlank() }
                .map { it.attributes.getNamedItem("name").nodeValue }.filter { it.startsWith("lan_dns_") }.toSet()
            assertEquals(expected, keys, folder)
        }
    }

    @Test fun successfulLookupKeepsAddresses() {
        val addresses = listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        LookupCallback { assertEquals(addresses, it.getOrThrow()) }.onAnswer(addresses, 0)
    }
}
