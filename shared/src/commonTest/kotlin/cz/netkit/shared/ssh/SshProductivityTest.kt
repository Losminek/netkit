package cz.netkit.shared.ssh

import kotlinx.serialization.json.*
import kotlin.test.*

class SshSnippetTest {
    private val profile = SshProfile("p1", "Router", "192.0.2.1", username = "admin")

    @Test fun validationRejectsControlCharactersAndLimits() {
        assertTrue(SshSnippet("s1", "Verze", "show version").valid())
        for (text in listOf("", "a\nb", "a\rb", "a\u001b[2J", "a\u0003", "x".repeat(4097), "a\u009bb"))
            assertFalse(SshSnippet("s1", "n", text).valid(), text)
        assertFalse(SshSnippet("s1", "", "x").valid())
        assertFalse(SshSnippet("s1", "n".repeat(61), "x").valid())
        assertFalse(SshSnippet("bad id", "n", "x").valid())
        assertTrue(SshSnippet("s1", "n", "x".repeat(4096)).valid())
    }

    @Test fun payloadAddsEnterOnlyWhenRequested() {
        assertEquals("uptime\r", SshSnippet("s", "n", "uptime").payload())
        assertEquals("uptime", SshSnippet("s", "n", "uptime", sendEnter = false).payload())
    }

    @Test fun scopeShowsGlobalThenProfileSnippets() {
        val data = SshData(profiles = listOf(profile, profile.copy(id = "p2", name = "Other")), snippets = listOf(
            SshSnippet("a", "own", "x", profileId = "p1"), SshSnippet("b", "global", "y"), SshSnippet("c", "foreign", "z", profileId = "p2")))
        assertEquals(listOf("b", "a"), data.snippetsFor("p1").map { it.id })
        assertEquals(listOf("b"), data.snippetsFor(null).map { it.id })
    }

    @Test fun secretHeuristicWarnsButCommonCommandsDoNot() {
        for (text in listOf("snmp-server community public RO", "set password admin", "echo $(cat secret.txt)", "API_KEY=1", "heslo 123", "wpa-psk x"))
            assertTrue(snippetLooksSecret(text), text)
        for (text in listOf("show version", "pwd", "ip a", "uptime", "/system resource print"))
            assertFalse(snippetLooksSecret(text), text)
    }

    @Test fun upsertAndProfileRemovalKeepDataValid() {
        val base = SshData(profiles = listOf(profile, profile.copy(id = "p2", name = "Jump-user", jumpProfileId = "p1")))
        val withGlobal = assertNotNull(upsertSnippet(base, SshSnippet("s1", "n", "x")))
        val withOwn = assertNotNull(upsertSnippet(withGlobal, SshSnippet("s2", "own", "y", profileId = "p1")))
        assertNull(upsertSnippet(withOwn, SshSnippet("s3", "dangling", "z", profileId = "missing")))
        assertNull(upsertSnippet(withOwn, SshSnippet("s3", "bad", "a\nb")))
        // Same name in the same scope would break the export; another scope or renaming itself is fine.
        assertTrue(snippetNameTaken(withOwn, SshSnippet("s9", "n", "other")))
        assertNull(upsertSnippet(withOwn, SshSnippet("s9", "n", "other")))
        assertNotNull(upsertSnippet(withOwn, SshSnippet("s9", "n", "other", profileId = "p1")))
        assertNotNull(upsertSnippet(withOwn, SshSnippet("s1", "n", "changed text")))
        val replaced = assertNotNull(upsertSnippet(withOwn, SshSnippet("s1", "renamed", "x")))
        assertEquals(listOf("renamed", "own"), replaced.snippets.map { it.name })
        var full = base
        repeat(SSH_MAX_SNIPPETS) { full = assertNotNull(upsertSnippet(full, SshSnippet("s$it", "n$it", "x"))) }
        assertNull(upsertSnippet(full, SshSnippet("over", "n", "x")))
        val removed = removeSshProfile(replaced, "p1")
        assertTrue(removed.valid())
        assertEquals(listOf("s1"), removed.snippets.map { it.id })
        assertNull(removed.profiles.single().jumpProfileId)
    }

    @Test fun serializedStoreWithoutNewFieldsStillDecodes() {
        val old = """{"schema":1,"profiles":[{"id":"p1","name":"Router","host":"192.0.2.1","username":"admin"}]}"""
        val data = Json.decodeFromString<SshData>(old)
        assertTrue(data.valid())
        assertEquals(emptyList(), data.snippets)
        assertEquals(null, data.profiles.single().jumpProfileId)
        assertEquals(emptyList(), data.profiles.single().localForwards)
    }
}

class SshForwardingTest {
    private fun p(id: String, jump: String? = null) = SshProfile(id, "name-$id", "192.0.2.10", username = "u", jumpProfileId = jump)

    @Test fun forwardsValidateLoopbackPortsTargetsAndUniqueness() {
        assertTrue(validSshForwards(listOf(SshLocalForward(8080, "10.0.0.1", 80)), 1080))
        assertFalse(validSshForwards(listOf(SshLocalForward(80, "10.0.0.1", 80)), null))
        assertFalse(validSshForwards(listOf(SshLocalForward(8080, "10.0.0.1", 0)), null))
        assertFalse(validSshForwards(listOf(SshLocalForward(8080, "bad host", 80)), null))
        assertFalse(validSshForwards(listOf(SshLocalForward(8080, "a@b", 80)), null))
        assertFalse(validSshForwards(listOf(SshLocalForward(8080, "a", 80), SshLocalForward(8080, "b", 80)), null))
        assertFalse(validSshForwards(listOf(SshLocalForward(1080, "a", 80)), 1080))
        assertFalse(validSshForwards(emptyList(), 1023))
        assertFalse(validSshForwards((0..SSH_MAX_LOCAL_FORWARDS).map { SshLocalForward(9000 + it, "a", 80) }, null))
        assertEquals("[2001:db8::1]:443", SshLocalForward(8443, "2001:db8::1", 443).target)
        assertEquals("127.0.0.1:8080", SshForwardStatus(SshForwardKind.LOCAL, 8080, "a:80", SshForwardState.ACTIVE).localAddress)
        assertFalse(SshProfile("p", "n", "h", username = "u", localForwards = listOf(SshLocalForward(80, "a", 1))).valid())
        assertFalse(p("self", jump = "self").valid())
    }

    @Test fun chainResolvesInConnectionOrder() {
        val a = p("a"); val b = p("b", "a"); val c = p("c", "b")
        assertEquals(SshJumpResolution.Chain(emptyList()), resolveSshJumpChain(listOf(a), a))
        assertEquals(SshJumpResolution.Chain(listOf(a, b)), resolveSshJumpChain(listOf(a, b, c), c))
    }

    @Test fun chainOfThreeAllowedFourRejected() {
        val list = listOf(p("a"), p("b", "a"), p("c", "b"), p("d", "c"), p("e", "d"))
        assertEquals(3, (resolveSshJumpChain(list, list[3]) as SshJumpResolution.Chain).hops.size)
        assertEquals(SshJumpResolution.TooLong, resolveSshJumpChain(list, list[4]))
    }

    @Test fun cyclesAndMissingFailClosed() {
        val a = p("a", "c"); val b = p("b", "a"); val c = p("c", "b")
        assertEquals(SshJumpResolution.Cycle, resolveSshJumpChain(listOf(a, b, c), c))
        assertEquals(SshJumpResolution.Cycle, resolveSshJumpChain(listOf(p("x", "y"), p("y", "x")), p("z", "x")))
        assertEquals(SshJumpResolution.Missing("gone"), resolveSshJumpChain(listOf(p("a", "gone")), p("t", "a")))
    }

    @Test fun candidatesExcludeSelfAndCycles() {
        val a = p("a"); val b = p("b", "a"); val c = p("c", "b")
        val data = SshData(profiles = listOf(a, b, c))
        assertEquals(emptyList(), data.jumpCandidates(a).map { it.id }) // b and c already route through a.
        assertEquals(listOf("a", "b"), data.jumpCandidates(c).map { it.id })
        assertEquals(listOf("a", "b", "c"), data.jumpCandidates(p("new")).map { it.id })
    }
}

class Socks5Test {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test fun greetingRequiresVersionAndNoAuthMethod() {
        assertEquals(Socks5Parse.Done(Unit, 3), Socks5.parseGreeting(bytes(5, 1, 0)))
        assertEquals(Socks5Parse.Done(Unit, 4), Socks5.parseGreeting(bytes(5, 2, 2, 0, 9), 5))
        assertEquals(Socks5Parse.NeedMore, Socks5.parseGreeting(bytes()))
        assertEquals(Socks5Parse.NeedMore, Socks5.parseGreeting(bytes(5)))
        assertEquals(Socks5Parse.NeedMore, Socks5.parseGreeting(bytes(5, 3, 0)))
        assertEquals(Socks5Parse.Invalid(Socks5Reply.PROTOCOL), Socks5.parseGreeting(bytes(4, 1, 0)))
        assertEquals(Socks5Parse.Invalid(Socks5Reply.PROTOCOL), Socks5.parseGreeting(bytes(5, 0)))
        assertEquals(Socks5Parse.Invalid(Socks5Reply.NO_ACCEPTABLE_METHOD), Socks5.parseGreeting(bytes(5, 1, 2)))
    }

    @Test fun connectIpv4Ipv6AndDomain() {
        assertEquals(Socks5Parse.Done(Socks5Request("192.0.2.7", 443, 1), 10),
            Socks5.parseRequest(bytes(5, 1, 0, 1, 192, 0, 2, 7, 1, 187)))
        val v6 = bytes(5, 1, 0, 4, 0x20, 0x01, 0x0d, 0xb8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 22)
        assertEquals(Socks5Parse.Done(Socks5Request("2001:db8:0:0:0:0:0:1", 22, 4), 22), Socks5.parseRequest(v6))
        val name = "router.example.test".encodeToByteArray()
        val domain = bytes(5, 1, 0, 3, name.size) + name + bytes(0x1f, 0x90)
        assertEquals(Socks5Parse.Done(Socks5Request("router.example.test", 8080, 3), domain.size), Socks5.parseRequest(domain + bytes(1, 2, 3)))
    }

    @Test fun truncatedRequestsNeedMoreAtEveryLength() {
        val name = "example.test".encodeToByteArray()
        val full = bytes(5, 1, 0, 3, name.size) + name + bytes(0, 80)
        for (length in 0 until full.size) assertEquals(Socks5Parse.NeedMore, Socks5.parseRequest(full, length), "length $length")
        val v4 = bytes(5, 1, 0, 1, 127, 0, 0, 1, 0, 7)
        for (length in 0 until v4.size) assertEquals(Socks5Parse.NeedMore, Socks5.parseRequest(v4.copyOf(length)), "v4 $length")
    }

    @Test fun unsupportedCommandsAndAddressTypesAreTyped() {
        assertEquals(Socks5Parse.Invalid(Socks5Reply.COMMAND_NOT_SUPPORTED), Socks5.parseRequest(bytes(5, 2, 0, 1, 127, 0, 0, 1, 0, 7))) // BIND
        assertEquals(Socks5Parse.Invalid(Socks5Reply.COMMAND_NOT_SUPPORTED), Socks5.parseRequest(bytes(5, 3, 0, 1, 127, 0, 0, 1, 0, 7))) // UDP
        assertEquals(Socks5Parse.Invalid(Socks5Reply.ADDRESS_TYPE_NOT_SUPPORTED), Socks5.parseRequest(bytes(5, 1, 0, 2, 0, 0)))
        assertEquals(Socks5Parse.Invalid(Socks5Reply.PROTOCOL), Socks5.parseRequest(bytes(4, 1, 0, 1)))
        assertEquals(Socks5Parse.Invalid(Socks5Reply.GENERAL_FAILURE), Socks5.parseRequest(bytes(5, 1, 1, 1, 127, 0, 0, 1, 0, 7)))
        assertEquals(Socks5Parse.Invalid(Socks5Reply.GENERAL_FAILURE), Socks5.parseRequest(bytes(5, 1, 0, 1, 127, 0, 0, 1, 0, 0)))
    }

    @Test fun domainLengthAndCharactersAreBounded() {
        fun request(name: ByteArray) = bytes(5, 1, 0, 3, name.size) + name + bytes(0, 80)
        val longest = ("a".repeat(63) + ".").repeat(3) + "a".repeat(61)
        assertEquals(253, longest.length)
        assertIs<Socks5Parse.Done<Socks5Request>>(Socks5.parseRequest(request(longest.encodeToByteArray())))
        assertEquals(Socks5Parse.Invalid(Socks5Reply.GENERAL_FAILURE), Socks5.parseRequest(request(("b" + longest).encodeToByteArray())))
        assertEquals(Socks5Parse.Invalid(Socks5Reply.GENERAL_FAILURE), Socks5.parseRequest(request("a".repeat(255).encodeToByteArray())))
        assertEquals(Socks5Parse.Invalid(Socks5Reply.GENERAL_FAILURE), Socks5.parseRequest(bytes(5, 1, 0, 3, 0, 0, 80)))
        for (bad in listOf("a b", "a@b", "a%25", "-x", ".x", "a\u0000", "ř.test"))
            assertEquals(Socks5Parse.Invalid(Socks5Reply.GENERAL_FAILURE), Socks5.parseRequest(request(bad.encodeToByteArray())), bad)
    }

    @Test fun usernamePasswordMethodAndSubnegotiation() {
        assertEquals(Socks5Parse.Done(Unit, 3), Socks5.parseGreeting(bytes(5, 1, 2), method = Socks5.METHOD_USERNAME_PASSWORD))
        assertEquals(Socks5Parse.Invalid(Socks5Reply.NO_ACCEPTABLE_METHOD), Socks5.parseGreeting(bytes(5, 1, 0), method = Socks5.METHOD_USERNAME_PASSWORD))
        val login = bytes(1, 2) + "nk".encodeToByteArray() + bytes(3) + "abc".encodeToByteArray()
        val done = assertIs<Socks5Parse.Done<Socks5Credentials>>(Socks5.parseUserPass(login + bytes(5, 1)))
        assertEquals(login.size, done.consumed)
        assertEquals("nk", done.value.username.decodeToString()); assertEquals("abc", done.value.password.decodeToString())
        for (length in 0 until login.size) assertEquals(Socks5Parse.NeedMore, Socks5.parseUserPass(login, length), "length $length")
        assertEquals(Socks5Parse.Invalid(Socks5Reply.PROTOCOL), Socks5.parseUserPass(bytes(5, 1, 0)))
        assertEquals(Socks5Parse.Invalid(Socks5Reply.PROTOCOL), Socks5.parseUserPass(bytes(1, 0, 1, 0)))
        assertEquals(Socks5Parse.Invalid(Socks5Reply.PROTOCOL), Socks5.parseUserPass(bytes(1, 1, 65, 0)))
        assertTrue(Socks5.constantTimeEquals("abc".encodeToByteArray(), "abc".encodeToByteArray()))
        assertFalse(Socks5.constantTimeEquals("abc".encodeToByteArray(), "abd".encodeToByteArray()))
        assertFalse(Socks5.constantTimeEquals("abc".encodeToByteArray(), "abcd".encodeToByteArray()))
        assertFalse(Socks5.constantTimeEquals(ByteArray(0), "a".encodeToByteArray()))
    }

    @Test fun generatedCredentialsAreLongRandomAndRedacted() {
        var next = 0
        val credentials = SshSocksCredentials.generate { bound -> (next++ * 7) % bound }
        assertEquals("netkit", credentials.username)
        assertEquals(20, credentials.password.length)
        assertTrue(credentials.password.all { it.isLetterOrDigit() && it.code < 128 })
        assertFalse(credentials.password in credentials.toString())
    }

    @Test fun repliesHaveFixedShape() {
        assertContentEquals(bytes(5, 0, 0, 1, 0, 0, 0, 0, 0, 0), Socks5.reply(Socks5Reply.SUCCEEDED))
        assertContentEquals(bytes(5, 7, 0, 1, 0, 0, 0, 0, 0, 0), Socks5.reply(Socks5Reply.COMMAND_NOT_SUPPORTED))
        assertContentEquals(bytes(5, 0xFF), Socks5.NO_ACCEPTABLE_METHOD_REPLY)
    }

    @Test fun arbitraryBytesNeverThrow() {
        var seed = 12345
        repeat(5000) {
            seed = seed * 1103515245 + 12345
            val size = (seed ushr 16) % 300
            val data = ByteArray(size) { index -> ((seed ushr (index % 24)) + index * 31).toByte() }
            if (data.isNotEmpty()) data[0] = 5
            Socks5.parseGreeting(data); Socks5.parseRequest(data)
        }
    }
}

class TerminalLogTest {
    private fun filter(vararg chunks: String): String {
        val f = TerminalLogFilter()
        return chunks.joinToString("") { f.feed(it) } + f.flush()
    }

    @Test fun removesColorsOscAndCharsetSequences() {
        assertEquals("NETKIT_FIXTURE_READY\nfixture>\n", filter("\u001b[1;32mNETKIT_FIXTURE_READY\u001b[0m\r\nfixture> "))
        assertEquals("title gone\n", filter("\u001b]0;user@host: ~\u0007title gone\n"))
        assertEquals("st form\n", filter("\u001b]8;;http://x\u001b\\st form\n"))
        assertEquals("box\n", filter("\u001b(0\u001b(Bbox\n"))
        assertEquals("dcs\n", filter("\u001bPq#0;2;0;0;0\u001b\\dcs\n"))
        assertEquals("c1\n", filter("\u009b31mc1\u009b0m\n"))
        assertEquals("private\n", filter("\u001b[?2004hprivate\u001b[?25l\n"))
    }

    @Test fun sequencesSplitAcrossChunks() {
        assertEquals("ab\n", filter("a\u001b", "[3", "1m", "b\u001b]0;t", "itle\u0007\n"))
        assertEquals("ok\n", filter("o", "k\r", "\n"))
    }

    @Test fun lineEditingAppliesCarriageReturnBackspaceAndErase() {
        assertEquals("ac\n", filter("ab\b \bc\r\n"))
        assertEquals("100%\n", filter(" 10%\r 50%\r100%\n"))
        assertEquals("prompt$ ls\n", filter("prompt$ lx\u001b[D\u001b[Ks\r\n"))
        assertEquals("abc\n", filter("abcdef\u001b[3D\u001b[K\n"))
        assertEquals("new\n", filter("old text\r\u001b[2Knew\n"))
        assertEquals("a\tb\n", filter("a\tb\u0007\n"))
    }

    @Test fun bareCarriageReturnBeforeNewlineIsOneLineBreak() {
        assertEquals("one\ntwo\n", filter("one\r\ntwo\r\n"))
        assertEquals("", filter(""))
    }

    @Test fun overlongLinesAreSplitAndUnterminatedSequencesDropped() {
        val f = TerminalLogFilter(maxLine = 10)
        assertEquals("0123456789\n", f.feed("0123456789abc"))
        assertEquals("abc\n", f.flush())
        assertEquals("x\n", filter("\u001b[" + "1".repeat(100) + "mx\n"))
    }

    @Test fun budgetCutsAtUtf8BoundaryAndStops() {
        val budget = SessionLogBudget(10)
        assertEquals("abcd", budget.take("abcd"))
        assertEquals("ěšč", budget.take("ěščř")) // 2 bytes each: 4 + 6 = 10
        assertTrue(budget.exhausted)
        assertEquals("", budget.take("x"))
        assertEquals(10, budget.written)
        val emoji = SessionLogBudget(4)
        assertEquals("a", emoji.take("a😀b")) // 4-byte pair is never split.
        assertEquals(SSH_SESSION_LOG_LIMIT_BYTES, 50L * 1024 * 1024)
        val exact = SessionLogBudget(3)
        assertEquals("abc", exact.take("abc"))
        assertFalse(exact.exhausted)
    }
}
