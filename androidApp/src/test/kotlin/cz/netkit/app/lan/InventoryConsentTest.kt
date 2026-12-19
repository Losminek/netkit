package cz.netkit.app.lan

import android.content.SharedPreferences
import cz.netkit.shared.lan.*
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*

class InventoryConsentTest {
    /** Exercise the production preferences keys and editor calls on a plain JVM. */
    private fun preferences(): SharedPreferences {
        val values = mutableMapOf<String, String>()
        fun editor(): SharedPreferences.Editor {
            val writes = mutableMapOf<String, String?>()
            val type = SharedPreferences.Editor::class.java
            return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
                when (method.name) {
                    "putString" -> proxy.also { writes[args[0] as String] = args[1] as String }
                    "remove" -> proxy.also { writes[args[0] as String] = null }
                    "clear" -> proxy.also { for (key in values.keys) writes[key] = null }
                    "commit" -> true.also { writes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value } }
                    else -> error(method.name)
                }
            } as SharedPreferences.Editor
        }
        val type = SharedPreferences::class.java
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "getAll" -> values.toMap()
                "getString" -> values[args[0]] ?: args[1]
                "edit" -> editor()
                else -> error(method.name)
            }
        } as SharedPreferences
    }

    @Test fun revokingWithSsidOrGatewayMissingAlsoUpdatesTheFullKey() {
        val prefs = preferences()
        val store = LanDeviceConsentStore(prefs)
        val full = LanNetworkIdentity("Office", "192.0.2.1", Ipv4Subnet.parse("192.0.2.0/24")!!)
        val key = store.key(full)
        for (partial in listOf(full.copy(ssid = null), full.copy(gateway = null))) {
            for (answer in listOf(DiscoveryConsent.DENIED, DiscoveryConsent.UNKNOWN)) {
                assertTrue(store.setConsent(key, DiscoveryConsent.ALLOWED, true, 1))
                val partialKey = store.key(partial)
                assertNotEquals(key, partialKey)
                assertTrue(store.setConsent(partialKey, answer, lanConsentIsPersistable(answer, partial), 1, full))
                val reopened = LanDeviceConsentStore(prefs)
                assertEquals(answer, reopened.consent(key, 1))
                assertEquals(answer, reopened.consent(partialKey, 1))
            }
        }
    }

    @Test fun forgettingConsentPreservesBindingAndDeletingInventoryPreservesConsent() {
        val prefs = preferences()
        val consent = LanDeviceConsentStore(prefs)
        val identity = LanNetworkIdentity("Lab", "192.0.2.1", Ipv4Subnet.parse("192.0.2.0/24")!!)
        val key = consent.key(identity)
        val network = InventoryNetwork(UUID.randomUUID().toString(), "Lab")
        val dir = Files.createTempDirectory("separate-stores").toFile()
        try {
            val store = LanInventoryStore(dir.resolve("inventory.json"))
            store.update { LanInventory(1, listOf(network), mapOf(network.id to InventoryBinding(key, true, true))) }
            assertTrue(consent.setConsent(key, DiscoveryConsent.ALLOWED, true, 1))
            assertTrue(consent.forgetAllConsents())
            val reopened = LanDeviceConsentStore(prefs)
            assertEquals(DiscoveryConsent.UNKNOWN, reopened.consent(key, 1))
            assertEquals(network, store.read().bound(reopened.key(identity)))
            assertTrue(reopened.setConsent(key, DiscoveryConsent.DENIED, true, 1))
            store.update { it.remove(network.id) }
            assertEquals(DiscoveryConsent.DENIED, reopened.consent(key, 1))
        } finally { dir.deleteRecursively() }
    }
}
