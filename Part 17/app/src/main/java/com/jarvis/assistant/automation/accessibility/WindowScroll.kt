package com.jarvis.assistant.automation.accessibility

import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction as Action
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex

internal fun Node.privateField(): Boolean {
    if (isPassword) return true
    if (PhoneUiPolicy.secret(viewIdResourceName) || PhoneUiPolicy.secret(hintText?.toString()) ||
        PhoneUiPolicy.secret(contentDescription?.toString())) return true
    return (isEditable || className?.toString()?.contains("EditText") == true) &&
        PhoneUiPolicy.secret(text?.toString())
}

internal fun Node.sameWindowAs(other: Node?): Boolean = other != null &&
    PhoneUiPolicy.sameWindow(packageName?.toString(), windowId, other.packageName?.toString(), other.windowId)

internal enum class ScrollResult { REJECTED, REQUESTED, MOVED }

/** Keep only scroll evidence, never the event, node text or screenshot. */
internal class WindowScroll(private val service: JarvisAccessibilityService) {
    private data class Motion(val pkg: String, val window: Int, val at: Long, val dx: Int, val dy: Int)
    private val motion = MutableStateFlow<Motion?>(null)
    private val lock = Mutex()

    fun note(e: AccessibilityEvent) {
        if (Build.VERSION.SDK_INT >= 28 && e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            motion.value = Motion(e.packageName?.toString().orEmpty(), e.windowId, e.eventTime,
                e.scrollDeltaX, e.scrollDeltaY)
        }
    }

    private fun region(root: Node, viewport: Rect, action: Int): Pair<Node?, Rect> {
        val queue = java.util.ArrayDeque<Node>()
        queue.add(root)
        var best: Node? = null
        var area = viewport
        var score = 0L
        var budget = 96
        while (queue.isNotEmpty() && budget-- > 0) {
            val n = queue.removeFirst()
            if (n.isPassword) continue
            if (n.isVisibleToUser && n.isEnabled && n.isScrollable) {
                val bounds = Rect().also { n.getBoundsInScreen(it) }
                if (bounds.intersect(viewport) && bounds.width() >= 48 && bounds.height() >= 48) {
                    val exact = n.actionList.any { it.id == action }
                    val weight = bounds.width().toLong() * bounds.height() * (if (exact) 4 else 1)
                    if (weight > score) { best = n; area = bounds; score = weight }
                }
            }
            for (i in 0 until minOf(n.childCount, budget - queue.size)) n.getChild(i)?.let { queue.add(it) }
        }
        return best to area
    }

    suspend fun run(direction: String, distance: String, current: () -> Boolean): ScrollResult =
        withContext(Dispatchers.IO) {
            if (!lock.tryLock()) return@withContext ScrollResult.REJECTED
            try {
                perform(direction.lowercase().trim(), distance, current)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: IllegalStateException) { ScrollResult.REJECTED }
            catch (_: SecurityException) { ScrollResult.REJECTED }
            finally { lock.unlock() }
        }

    private suspend fun perform(dir: String, distance: String, current: () -> Boolean): ScrollResult {
        val action = when (dir) {
            "down" -> Action.ACTION_SCROLL_DOWN
            "up" -> Action.ACTION_SCROLL_UP
            "left" -> Action.ACTION_SCROLL_LEFT
            "right" -> Action.ACTION_SCROLL_RIGHT
            else -> return ScrollResult.REJECTED
        }
        val root = service.getActiveRootNode() ?: return ScrollResult.REJECTED
        val dm = service.resources.displayMetrics
        val viewport = Rect().also { root.getBoundsInScreen(it) }
        if (!viewport.intersect(0, 0, dm.widthPixels, dm.heightPixels) ||
            viewport.width() < 48 || viewport.height() < 48) return ScrollResult.REJECTED
        val (node, box) = region(root, viewport, action.id)
        fun valid() = current() && root.sameWindowAs(service.getActiveRootNode())
        currentCoroutineContext().ensureActive()
        if (!valid()) return ScrollResult.REJECTED
        val started = SystemClock.uptimeMillis()
        val native = node != null && node.actionList.any { it.id == action.id } &&
            node.performAction(action.id)
        if (!native) {
            // Only fall back on explicit refusal. Never retry an accepted or timed-out gesture.
            if (!valid()) return ScrollResult.REJECTED
            val span = when (distance.lowercase()) { "large" -> .46f; "medium" -> .30f; else -> .18f }
            val dx = when(dir) { "left" -> 1; "right" -> -1; else -> 0 }
            val dy = when(dir) { "up" -> 1; "down" -> -1; else -> 0 }
            fun x(sign: Int) = ((box.exactCenterX() + sign * dx * box.width() * span / 2) * 1000 / dm.widthPixels).toInt()
            fun y(sign: Int) = ((box.exactCenterY() + sign * dy * box.height() * span / 2) * 1000 / dm.heightPixels).toInt()
            currentCoroutineContext().ensureActive()
            if (!service.gesture(x(-1), y(-1), x(1), y(1), 430L)) return ScrollResult.REJECTED
        }
        val moved = withTimeoutOrNull(650L) {
            motion.first { m -> m != null && m.at > started &&
                PhoneUiPolicy.sameWindow(root.packageName?.toString(), root.windowId, m.pkg, m.window) &&
                PhoneUiPolicy.moved(dir, m.dx, m.dy) }
        }
        return if (moved != null && valid()) ScrollResult.MOVED else ScrollResult.REQUESTED
    }
}
