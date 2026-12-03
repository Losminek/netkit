package cz.netkit.app.widget

/**
 * Order of snapshot writes that are prepared in one order but may reach the file lock in another (review of S3: two
 * quick monitor callbacks launched as separate coroutines). [next] numbers a value when it is created; [claim] runs
 * under the file lock ([WidgetSnapshotFile.update]) and lets only a value newer than the last applied one through, so
 * an older state never replaces a newer one (e.g. 5G NSA → LTE).
 */
internal class OrderedWrites {
    private var issued = 0L
    private var applied = 0L

    @Synchronized fun next(): Long = ++issued

    /** True when [sequence] is newer than every write applied so far; it then becomes the last applied one. */
    @Synchronized fun claim(sequence: Long): Boolean {
        if (sequence <= applied) return false
        applied = sequence
        return true
    }
}
