package cz.netkit.app.lan

import cz.netkit.shared.lan.matchesIcmpEchoReply
import kotlin.test.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class PingOptionsTest {
    @Test fun countAndSpacingUseVirtualTime() = runTest {
        val starts = mutableListOf<Long>()
        val options = PingFields(count = "3", seconds = "0,2").options(false)!!
        runPingSeries(options, { testScheduler.currentTime }) {
            starts += testScheduler.currentTime
            delay(60)
        }
        assertEquals(listOf(0L, 200L, 400L), starts)
        assertEquals(460L, testScheduler.currentTime)
    }

    @Test fun defaultsAndBounds() {
        assertEquals(PingOptions(null, 1000, 16, false), PingFields().options(true))
        assertEquals(PingOptions(1000, 10000, 1472, true), PingFields("1000", "10", "1472", true).options(true))
        assertFalse(PingFields(df = true).options(false)!!.df)
        for (fields in listOf(PingFields(count = "0"), PingFields(count = "1001"), PingFields(seconds = "0.19"),
            PingFields(seconds = "10.1"), PingFields(seconds = "NaN"), PingFields(payload = "-1"), PingFields(payload = "1473")))
            assertNull(fields.options(true))
    }

    @Test fun socketRequestAndReplyIncludeExactlyTheChosenPayload() {
        for (size in listOf(0, 1, 16, 548, 1472)) {
            val request = echoRequest(size)
            assertEquals(size + 8, request.size)
            val echo = request.copyOf().apply { this[0] = 0 }
            assertTrue(matchesIcmpEchoReply(request, echo, echo.size, size == 0))
            echo[7] = echo[7].inc()
            assertFalse(matchesIcmpEchoReply(request, echo, echo.size, size == 0))
        }
    }

    @Test fun socketRequiresDfOnRequestAndOnlyDisablesItForLargerPayloads() {
        val calls = mutableListOf<Pair<Int, Int>>()
        for (size in listOf(0, 16, 17)) {
            configureDf(false, size) { option, value -> calls += option to value }
            assertEquals(if (size > 16) listOf(10 to 0) else emptyList(), calls)
            calls.clear()
            configureDf(true, size) { option, value -> calls += option to value }
            assertEquals(listOf(10 to 2), calls)
            calls.clear()
        }
    }

    @Test fun unsupportedOptionIsToleratedOnlyWithDfOff() {
        val denied: (Int, Int) -> Unit = { _, _ -> throw SecurityException() }
        configureDf(false, 1472, denied)
        assertFailsWith<SecurityException> { configureDf(true, 1472, denied) }
    }

    @Test fun terminalSocketErrorsOnlyReportTooLargeWithDf() {
        // Framework constants in the local JVM android.jar are stubs.
        val errnos = IcmpErrnos(messageTooLarge = 90, unreachable = setOf(101, 111, 113))
        assertEquals(IcmpError.TOO_LARGE, errnos.classify(90, df = true))
        assertEquals(IcmpError.NO_REPLY, errnos.classify(90, df = false))
        for (df in listOf(true, false)) {
            for (errno in listOf(101, 111, 113)) assertEquals(IcmpError.NO_REPLY, errnos.classify(errno, df))
            assertEquals(IcmpError.UNAVAILABLE, errnos.classify(9, df))
        }
    }

    @Test fun sweepSeparatesSizeLimitFromLoss() = runTest {
        for (limit in listOf(547, 548, 1464, 1472)) {
            val sizes = mutableListOf<Int>()
            val result = findMtuPayload { size ->
                sizes += size
                if (size <= limit) DfProbe.REPLY else DfProbe.TOO_LARGE
            }
            assertEquals(SweepResult(limit.takeIf { it >= 548 }, SweepLimit.SIZE_OR_MAXIMUM), result)
            assertTrue(sizes.all { it in 548..1472 } && sizes.size <= 11)
        }
        val attempts = mutableListOf<Int>()
        assertEquals(SweepResult(null, SweepLimit.NO_BASELINE), findMtuPayload {
            attempts += it
            DfProbe.NO_REPLY
        })
        assertEquals(listOf(548, 548), attempts)
    }

    @Test fun sweepRecoversFromOneLostEchoAtEachSize() = runTest {
        val seen = mutableSetOf<Int>()
        assertEquals(SweepResult(1464, SweepLimit.SIZE_OR_MAXIMUM), findMtuPayload {
            when {
                seen.add(it) -> DfProbe.NO_REPLY
                it <= 1464 -> DfProbe.REPLY
                else -> DfProbe.TOO_LARGE
            }
        })
    }

    @Test fun repeatedTimeoutSetsSoftUpperBoundAboveConfirmedPayload() = runTest {
        val attempts = mutableMapOf<Int, Int>()
        val result = findMtuPayload {
            attempts[it] = attempts.getOrElse(it) { 0 } + 1
            if (it <= 900) DfProbe.REPLY else DfProbe.NO_REPLY
        }
        assertEquals(SweepResult(900, SweepLimit.SOFT_TIMEOUT), result)
        assertEquals(2, attempts[901])
        assertTrue(attempts.filterKeys { it > 900 }.values.all { it == 2 })
    }

    @Test fun sweepIsInconclusiveWhenLastConfirmedSizeStopsReplying() = runTest {
        val attempts = mutableListOf<Int>()
        val result = findMtuPayload { size ->
            attempts += size
            if (attempts.size <= 2) DfProbe.REPLY else DfProbe.NO_REPLY
        }
        assertEquals(listOf(548, 1010, 1241, 1241, 1010), attempts)
        assertEquals(SweepResult(null, SweepLimit.NO_BASELINE), result)
    }

    @Test fun closerSizeErrorSupersedesEarlierSoftBound() = runTest {
        assertEquals(SweepResult(899, SweepLimit.SIZE_OR_MAXIMUM), findMtuPayload {
            when {
                it > 1000 -> DfProbe.NO_REPLY
                it >= 900 -> DfProbe.TOO_LARGE
                else -> DfProbe.REPLY
            }
        })
    }
}
