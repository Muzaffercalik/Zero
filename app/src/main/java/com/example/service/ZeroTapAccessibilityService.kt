package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.util.Log

class ZeroTapAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d(TAG, "ZeroTap Accessibility Service Connected")
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Track screen updates or layout shifts
        event?.let {
            // Keep track of active window context if needed
        }
    }

    override fun onInterrupt() {
        Log.d(TAG, "Accessibility service interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "ZeroTap Accessibility Service Destroyed")
        instance = null
    }

    /**
     * Execute a tap gesture on a specific 2D coordinate on the screen.
     */
    fun tap(x: Float, y: Float, callback: (Boolean) -> Unit = {}) {
        Log.d(TAG, "Dispatching tap gesture at ($x, $y)")
        val stroke = GestureDescription.StrokeDescription(
            Path().apply { moveTo(x, y) },
            0,
            100
        )
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                super.onCompleted(gestureDescription)
                Log.d(TAG, "Tap gesture successfully executed")
                callback(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                super.onCancelled(gestureDescription)
                Log.w(TAG, "Tap gesture cancelled")
                callback(false)
            }
        }, null)
    }

    /**
     * Execute a swipe/scroll gesture.
     */
    fun swipe(startX: Float, startY: Float, endX: Float, endY: Float, duration: Long = 300, callback: (Boolean) -> Unit = {}) {
        Log.d(TAG, "Dispatching swipe gesture from ($startX, $startY) to ($endX, $endY)")
        val stroke = GestureDescription.StrokeDescription(
            Path().apply {
                moveTo(startX, startY)
                lineTo(endX, endY)
            },
            0,
            duration
        )
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                super.onCompleted(gestureDescription)
                Log.d(TAG, "Swipe gesture successfully completed")
                callback(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                super.onCancelled(gestureDescription)
                Log.w(TAG, "Swipe gesture cancelled")
                callback(false)
            }
        }, null)
    }

    /**
     * Scroll the screen down or up.
     */
    fun scrollScreen(direction: String, callback: (Boolean) -> Unit = {}) {
        // Use standard device dimensions for gesture layout
        val displayMetrics = resources.displayMetrics
        val width = displayMetrics.widthPixels
        val height = displayMetrics.heightPixels

        val centerX = width / 2.0f
        val startY = height * 0.7f
        val endY = height * 0.3f

        if (direction.uppercase() == "DOWN") {
            swipe(centerX, startY, centerX, endY, 400, callback)
        } else if (direction.uppercase() == "UP") {
            swipe(centerX, endY, centerX, startY, 400, callback)
        } else {
            callback(false)
        }
    }

    /**
     * Parse and extract all readable interactive text nodes from the current screen hierarchy.
     */
    fun extractScreenNodes(): List<ScreenNode> {
        val rootNode = rootInActiveWindow ?: return emptyList()
        val list = mutableListOf<ScreenNode>()
        traverseAndExtract(rootNode, list)
        return list
    }

    private fun traverseAndExtract(node: AccessibilityNodeInfo, list: MutableList<ScreenNode>) {
        val text = node.text?.toString() ?: node.contentDescription?.toString()
        val isClickable = node.isClickable
        val rect = Rect()
        node.getBoundsInScreen(rect)

        if (!text.isNullOrBlank() || isClickable) {
            list.add(
                ScreenNode(
                    text = text ?: "",
                    className = node.className?.toString() ?: "",
                    isClickable = isClickable,
                    bounds = rect,
                    viewId = node.viewIdResourceName ?: "",
                    nodeRef = node
                )
            )
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                traverseAndExtract(child, list)
            }
        }
    }

    /**
     * Search for a node containing specific text and perform a click on it if possible.
     */
    fun clickText(targetText: String, callback: (Boolean) -> Unit) {
        val nodes = extractScreenNodes()
        val match = nodes.find { 
            it.text.contains(targetText, ignoreCase = true) || 
            it.viewId.contains(targetText, ignoreCase = true) 
        }

        if (match != null) {
            if (match.isClickable) {
                val success = match.nodeRef.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (success) {
                    callback(true)
                    return
                }
            }
            // If click action or standard click fails, perform coordinate click at element center
            val bounds = match.bounds
            tap(bounds.centerX().toFloat(), bounds.centerY().toFloat(), callback)
        } else {
            Log.w(TAG, "Search for text '$targetText' failed to find a valid node")
            callback(false)
        }
    }

    /**
     * Input text inside an active focused node of type EditText.
     */
    fun inputText(text: String, callback: (Boolean) -> Unit) {
        val rootNode = rootInActiveWindow
        if (rootNode == null) {
            callback(false)
            return
        }

        val editTexts = mutableListOf<AccessibilityNodeInfo>()
        findEditTextNodes(rootNode, editTexts)

        // Prefer focused EditText, fallback to first EditText
        val target = editTexts.find { it.isFocused } ?: editTexts.firstOrNull()
        if (target != null) {
            val arguments = Bundle()
            arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            val success = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
            callback(success)
        } else {
            Log.w(TAG, "No editable EditText node could be found to enter text")
            callback(false)
        }
    }

    private fun findEditTextNodes(node: AccessibilityNodeInfo, list: MutableList<AccessibilityNodeInfo>) {
        if (node.className?.toString()?.contains("EditText", ignoreCase = true) == true) {
            list.add(node)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                findEditTextNodes(child, list)
            }
        }
    }

    companion object {
        private const val TAG = "ZeroTapAccessibility"

        @Volatile
        var instance: ZeroTapAccessibilityService? = null
            private set

        fun isServiceEnabled(): Boolean = instance != null
    }
}

/**
 * Clean data wrapper representation of light hierarchy node details.
 */
data class ScreenNode(
    val text: String,
    val className: String,
    val isClickable: Boolean,
    val bounds: Rect,
    val viewId: String,
    val nodeRef: AccessibilityNodeInfo
)
