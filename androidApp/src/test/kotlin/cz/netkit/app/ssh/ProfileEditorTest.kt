package cz.netkit.app.ssh

import cz.netkit.shared.ssh.SshAuthentication
import cz.netkit.shared.ssh.SshProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProfileEditorTest {
    private val empty = SshProfile("new", "", "", username = "")
    private val saved = SshProfile("lab", "Lab", "switch.example.org", username = "operator",
        secretRef = "ref", group = "Core")

    @Test fun untouchedNewAndExistingProfilesCloseDirectly() {
        assertFalse(profileHasEdits(empty, empty.copy(), false, false))
        assertFalse(profileHasEdits(saved, saved.copy(), false, true))
        val legacy = saved.copy(group = " Core ", keyRef = "unused", dynamicForwardNoAuth = true)
        assertFalse(profileHasEdits(legacy, saved, false, true))
    }

    @Test fun effectiveChangesPromptAndRevertingThemClearsThePrompt() {
        val edited = saved.copy(group = "Lab")
        assertTrue(profileHasEdits(saved, edited, false, true))
        assertFalse(profileHasEdits(saved, edited.copy(group = "Core"), false, true))
        assertTrue(profileHasEdits(saved, saved.copy(port = 0), false, true))
        assertTrue(profileHasEdits(saved, saved.copy(jumpProfileId = "gateway"), false, true))
        assertTrue(profileHasEdits(saved, saved.copy(authentication = SshAuthentication.KEY, keyRef = "key"), false, true))
    }

    @Test fun passwordAndRememberChoiceCountIndependentlyOfProfileChanges() {
        assertTrue(profileHasEdits(empty, empty, true, false))
        assertTrue(profileHasEdits(empty, empty, false, true))
        assertTrue(profileHasEdits(saved, saved, false, false))
    }

    @Test fun endpointsIncludeThePortAndBracketOnlyIpv6() {
        assertEquals("switch.example.org:22", hostPort("switch.example.org", 22))
        assertEquals("192.0.2.1:2222", hostPort("192.0.2.1", 2222))
        assertEquals("[2001:db8::1]:23", hostPort("2001:db8::1", 23))
    }
}
