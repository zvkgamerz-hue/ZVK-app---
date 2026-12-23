package com.zvk.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ZvkAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ZvkAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun runAction(action: String): Boolean {
        return when (action) {
            "like" -> likeCurrentVideo()
            "play_video" -> clickByHints(listOf("play video", "play", "resume", "चलाएं")) || sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            "pause_video" -> clickByHints(listOf("pause video", "pause", "रोकें")) || sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
            "next_video" -> clickByHints(listOf("next video", "next", "अगला")) || swipe(up = true)
            "scroll_down" -> swipe(up = true)
            "scroll_up" -> swipe(up = false)
            "lock_screen" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                } else {
                    false
                }
            }
            else -> false
        }
    }

    private fun likeCurrentVideo(): Boolean {
        val clicked = clickLikeNode(rootInActiveWindow)
        if (clicked) return true
        // Reels/Shorts fallback: double-tap screen center to like
        return doubleTapCenter()
    }

    private fun clickLikeNode(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        val desc = (node.contentDescription?.toString() ?: "").lowercase()
        val text = (node.text?.toString() ?: "").lowercase()
        val id = (node.viewIdResourceName ?: "").lowercase()

        val alreadyLiked = desc.contains("unlike") ||
            desc.contains("remove like") ||
            desc.contains("liked") ||
            text.contains("unlike")

        val isLikeTarget = !alreadyLiked && (
            desc.contains("like this") ||
                desc == "like" ||
                desc.contains("double tap to like") ||
                desc.contains("पसंद") ||
                text == "like" ||
                id.contains("like_button") ||
                id.contains("button_like") ||
                id.contains("reel_like") ||
                id.contains("like_container")
            )

        if (isLikeTarget && clickClosestClickable(node)) return true

        for (i in 0 until node.childCount) {
            if (clickLikeNode(node.getChild(i))) return true
        }
        return false
    }

    private fun clickByHints(hints: List<String>): Boolean {
        return clickByHintsNode(rootInActiveWindow, hints)
    }

    private fun clickByHintsNode(node: AccessibilityNodeInfo?, hints: List<String>): Boolean {
        if (node == null) return false
        val desc = (node.contentDescription?.toString() ?: "").lowercase()
        val text = (node.text?.toString() ?: "").lowercase()
        if (hints.any { desc.contains(it) || text.contains(it) }) {
            if (clickClosestClickable(node)) return true
        }
        for (i in 0 until node.childCount) {
            if (clickByHintsNode(node.getChild(i), hints)) return true
        }
        return false
    }

    private fun clickClosestClickable(node: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = node
        var depth = 0
        while (target != null && depth < 5) {
            if (target.isClickable) {
                return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            target = target.parent
            depth++
        }
        return false
    }

    private fun doubleTapCenter(): Boolean {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val y = dm.heightPixels * 0.45f
        val tap1 = singleTapGesture(x, y)
        val ok = dispatchGesture(tap1, null, null)
        Handler(Looper.getMainLooper()).postDelayed({
            dispatchGesture(singleTapGesture(x, y), null, null)
        }, 120)
        return ok
    }

    private fun singleTapGesture(x: Float, y: Float): GestureDescription {
        val path = Path().apply { moveTo(x, y) }
        return GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
            .build()
    }

    private fun swipe(up: Boolean): Boolean {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val startY = if (up) dm.heightPixels * 0.78f else dm.heightPixels * 0.25f
        val endY = if (up) dm.heightPixels * 0.22f else dm.heightPixels * 0.78f
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 220))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun sendMediaKey(keyCode: Int): Boolean {
        return try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            true
        } catch (_: Exception) {
            false
        }
    }
}
