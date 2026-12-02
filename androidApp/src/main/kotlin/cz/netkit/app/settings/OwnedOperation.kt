package cz.netkit.app.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async

/**
 * Runs the whole [block] in [owner] (the ViewModel scope) and lets the caller only await the result.
 * Settings actions start from a composition scope that is cancelled when the user leaves the screen
 * or rotates the phone: the block then still finishes, including the state change after a store write
 * and the cancellation of running work (zadání 46, revize kolo 1). Cancelling [owner] cancels the block.
 */
internal suspend fun <T> awaitInOwner(owner: CoroutineScope, block: suspend CoroutineScope.() -> T): T =
    owner.async(block = block).await()
