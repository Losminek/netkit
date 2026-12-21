package cz.netkit.app.test

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner

/*
 * With continuous drawing, Compose can keep the main queue busy (D41). Wait for a bounded
 * main-thread pass or an activity lifecycle transition instead of waiting for an empty queue.
 */

/** Replaces waitForIdleSync(): one pass through the main thread runs everything queued before it (as `LandscapeMloEvidence`). */
internal fun Instrumentation.mainThreadPass() = runOnMainSync { }

/**
 * Replaces startActivityNoIdle(): starts [intent] in a new task, waits for the created activity through an ActivityMonitor
 * and then for RESUMED, each within [timeoutMs]. Like startActivitySync it returns the started activity.
 */
internal fun Instrumentation.startActivityNoIdle(intent: Intent, timeoutMs: Long = 15_000): Activity {
    val launch = Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val component = launch.component ?: launch.resolveActivity(targetContext.packageManager)
        ?: error("No activity resolves the start intent")
    val monitor = addMonitor(component.className, null, false)
    try {
        targetContext.startActivity(launch)
        val activity = waitForMonitorWithTimeout(monitor, timeoutMs) ?: error("${component.shortClassName} did not start")
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            var resumed = false
            runOnMainSync {
                resumed = (activity as? LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED)
                    ?: activity.hasWindowFocus()
            }
            if (resumed) return activity
            check(SystemClock.uptimeMillis() < deadline) { "${component.shortClassName} did not resume" }
            Thread.sleep(50)
        }
    } finally {
        removeMonitor(monitor)
    }
}

/** Compose descendants can outlive their screen in the accessibility cache. */
internal fun Instrumentation.freshRoot(): AccessibilityNodeInfo? {
    if (Build.VERSION.SDK_INT >= 34) uiAutomation.clearCache()
    val root = uiAutomation.rootInActiveWindow ?: return null
    if (!root.refresh()) return null
    if (Build.VERSION.SDK_INT < 34) {
        fun refreshChildren(node: AccessibilityNodeInfo) {
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                if (child.refresh()) refreshChildren(child)
            }
        }
        refreshChildren(root)
    }
    return root
}
