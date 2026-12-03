package cz.netkit.app.widget

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Review of S3: snapshot writes created in one order but reaching the file lock in another keep the newest value. */
class OrderedWritesTest {
    @Test fun olderSequenceIsRejectedAfterANewerOne() {
        val order = OrderedWrites()
        val first = order.next()
        val second = order.next()
        assertTrue(order.claim(second))
        assertFalse(order.claim(first), "an older write after a newer one")
        assertFalse(order.claim(second), "the same write twice")
        assertTrue(order.claim(order.next()))
    }

    @Test fun writesReachingTheFileLockOutOfOrderKeepTheNewestState() = runBlocking {
        val dir = Files.createTempDirectory("ordered-writes").toFile()
        try {
            val file = WidgetSnapshotFile(File(dir, "snapshot.txt"), 1024, { it }, { it })
            val order = OrderedWrites()
            val older = order.next() to "LTE"
            val newer = order.next() to "NR_NSA"
            val newerDone = CompletableDeferred<Unit>()
            // The newer state (5G NSA) is written first, the older one (LTE) only afterwards: as two launched writes may race.
            val late = async(Dispatchers.Default) {
                newerDone.await()
                file.update { previous -> if (order.claim(older.first)) older.second else previous }
            }
            file.update { previous -> if (order.claim(newer.first)) newer.second else previous }
            newerDone.complete(Unit)
            assertEquals("NR_NSA", late.await())
            assertEquals("NR_NSA", file.data.value)
            assertEquals("NR_NSA", File(dir, "snapshot.txt").readText())
        } finally {
            dir.deleteRecursively()
        }
    }
}
