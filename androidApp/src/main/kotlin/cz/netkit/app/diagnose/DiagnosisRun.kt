package cz.netkit.app.diagnose

import cz.netkit.shared.diagnose.ConnectionFacts
import cz.netkit.shared.diagnose.Diagnosis
import cz.netkit.shared.diagnose.diagnose
import cz.netkit.shared.net.NetKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface RunState {
    data object Idle : RunState
    data object Running : RunState
    data object Changed : RunState
    data class Finished(val result: Diagnosis) : RunState
}

/** Called on one dispatcher (Android main). Invalidate the ticket before cancelling old work. */
internal class DiagnosisRun(
    private val scope: CoroutineScope,
    private val registerChanges: (onChanged: () -> Unit) -> (() -> Unit),
) {
    private val mutable = MutableStateFlow<RunState>(RunState.Idle)
    val state = mutable.asStateFlow()
    private var ticket = 0L
    private var job: Job? = null
    private var deadline: Job? = null

    private var unregister: (() -> Unit)? = null

    fun watchNetwork() {
        if (unregister == null) unregister = registerChanges { stop(RunState.Changed) }
    }

    private fun unwatch() {
        unregister?.invoke()
        unregister = null
    }

    fun resume(stillCurrent: () -> Boolean) {
        if (state.value !is RunState.Finished) return
        val current = try {
            // Register first so a switch after the snapshot is still reported.
            watchNetwork()
            stillCurrent()
        } catch (_: RuntimeException) {
            false
        }
        if (!current) stop(RunState.Changed)
    }

    fun pause(changingConfigurations: Boolean) {
        if (changingConfigurations) return
        if (state.value == RunState.Running) stop() else unwatch()
    }

    fun stop(next: RunState = RunState.Idle) {
        ticket++
        deadline?.cancel()
        deadline = null
        job?.cancel()
        job = null
        unwatch()
        mutable.value = next
    }

    fun start(stillCurrent: () -> Boolean, measure: suspend () -> ConnectionFacts) {
        stop(RunState.Running)
        val mine = ticket
        fun publish(facts: ConnectionFacts?) {
            if (ticket != mine) return
            if (stillCurrent()) mutable.value = RunState.Finished(diagnose(facts ?: ConnectionFacts()))
            else stop(RunState.Changed)
        }
        // A slow platform read may still be unwinding on IO. Its cleanup must not hold the UI open.
        deadline = scope.launch {
            delay(15_000)
            publish(null)
            ticket++
            job?.cancel()
        }
        job = scope.launch {
            val facts = try {
                measure()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (ticket == mine) {
                deadline?.cancel()
                publish(facts)
            }
        }
    }
}

internal suspend fun probeConnection(
    facts: ConnectionFacts, echoGateway: suspend () -> Boolean?, resolve: suspend () -> Boolean?, echoTarget: suspend () -> Boolean?,
): ConnectionFacts = coroutineScope {
    suspend fun limited(block: suspend () -> Boolean?): Boolean? = try {
        withTimeoutOrNull(4_000) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
    if (facts.kind == null) return@coroutineScope facts
    val gateway = async { if (facts.kind == NetKind.WIFI && facts.gateway != null) limited(echoGateway) else null }
    val dns = async { limited(resolve) }
    val ip = async { limited(echoTarget) }
    facts.copy(gatewayReply = gateway.await(), dnsReply = dns.await(), ipReply = ip.await())
}
