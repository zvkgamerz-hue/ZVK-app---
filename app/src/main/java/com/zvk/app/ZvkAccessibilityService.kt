package com.zvk.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ZvkAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ZvkAccessibilityService? = null

        fun isConnected(): Boolean = instance != null
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // हल्का और सुरक्षित ताकि Vivo/Android इसे "Not working" न करे
    }

    override fun onInterrupt() {
        // कुछ नहीं करना ताकि सर्विस बंद न हो
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        instance = null
        super.onDestroy()
    }

    fun runAction(action: String): Boolean = performSafeAction(action)

    fun performSafeAction(action: String): Boolean {
        return try {
            when (action) {
                "like" -> performLike()
                "next_video", "scroll_down" -> performSwipe(up = true)
                "scroll_up" -> performSwipe(up = false)
                "play_video", "pause_video" -> performCenterTap()
                "lock_screen" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                    } else {
                        false
                    }
                }
                else -> false
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun autoSearchInApp(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        handler.postDelayed({ runAutoSearchStep(clean, 0) }, 1200)
    }

    private fun runAutoSearchStep(query: String, retry: Int) {
        try {
            val root = rootInActiveWindow ?: run {
                if (retry < 4) handler.postDelayed({ runAutoSearchStep(query, retry + 1) }, 500)
                return
            }
            val box = findFirstEditable(root)
            if (box != null) {
                setNodeText(box, query)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    handler.postDelayed({
                        try {
                            box.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                        } catch (_: Throwable) {
                        }
                    }, 400)
                }
                return
            }
            val tappedSearch = findAndClickByDesc(root, listOf("search", "explore", "खोजें"))
            if (tappedSearch) {
                handler.postDelayed({
                    val r2 = try { rootInActiveWindow } catch (_: Throwable) { null }
                    val b2 = findFirstEditable(r2)
                    if (b2 != null) {
                        setNodeText(b2, query)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            handler.postDelayed({
                                try {
                                    b2.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                                } catch (_: Throwable) {
                                }
                            }, 400)
                        }
                    } else if (retry < 3) {
                        handler.postDelayed({ runAutoSearchStep(query, retry + 1) }, 600)
                    }
                }, 700)
            } else if (retry < 3) {
                handler.postDelayed({ runAutoSearchStep(query, retry + 1) }, 600)
            }
        } catch (_: Throwable) {
        }
    }

    private fun performLike(): Boolean {
        val root = try { rootInActiveWindow } catch (_: Throwable) { null }
        if (root != null) {
            val likeKeywords = listOf("like", "लाइक", "heart")
            if (findAndClickByDesc(root, likeKeywords)) return true
        }
        return performDoubleTapCenter()
    }

    private fun findAndClickByDesc(node: AccessibilityNodeInfo?, keywords: List<String>): Boolean {
        if (node == null) return false
        try {
            val desc = (node.contentDescription?.toString() ?: "").lowercase()
            val text = (node.text?.toString() ?: "").lowercase()
            val matched = keywords.any {
                desc == it ||
                    desc.contains("like button") ||
                    desc.contains("like this") ||
                    (it == "like" && desc.startsWith("like") && !desc.contains("dislike") && !desc.contains("unlike")) ||
                    (it != "like" && desc.contains(it)) ||
                    text == it
            }
            if (matched) {
                if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                var parent = node.parent
                var depth = 0
                while (parent != null && depth < 4) {
                    if (parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true
                    }
                    parent = parent.parent
                    depth++
                }
            }
            for (i in 0 until node.childCount) {
                if (findAndClickByDesc(node.getChild(i), keywords)) return true
            }
        } catch (_: Throwable) {
            return false
        }
        return false
    }

    private fun performSwipe(up: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val startY = if (up) dm.heightPixels * 0.78f else dm.heightPixels * 0.25f
        val endY = if (up) dm.heightPixels * 0.20f else dm.heightPixels * 0.80f
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 220))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun performCenterTap(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val dm = resources.displayMetrics
        val path = Path().apply {
            moveTo(dm.widthPixels * 0.5f, dm.heightPixels * 0.5f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun performDoubleTapCenter(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val y = dm.heightPixels * 0.48f
        val p1 = Path().apply { moveTo(x, y) }
        val g1 = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0, 50))
            .build()
        dispatchGesture(g1, null, null)
        handler.postDelayed({
            try {
                val p2 = Path().apply { moveTo(x, y) }
                val g2 = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(p2, 0, 50))
                    .build()
                dispatchGesture(g2, null, null)
            } catch (_: Throwable) {
            }
        }, 120)
        return true
    }

    fun sendAutoMessage(pkg: String, recipient: String, message: String, phone: String): Boolean {
        return try {
            val cleanPhone = phone.filter { it.isDigit() }
            if ((pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") && cleanPhone.length >= 10) {
                val waNum = if (cleanPhone.length == 10) "91$cleanPhone" else cleanPhone
                val url = "https://api.whatsapp.com/send?phone=$waNum&text=${Uri.encode(message)}"
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
                scheduleAutoSendClick(attempts = 8, delayMs = 900)
                return true
            }

            if (pkg == "com.google.android.apps.messaging" && cleanPhone.isNotEmpty()) {
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$cleanPhone")).apply {
                    putExtra("sms_body", message)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
                scheduleAutoSendClick(attempts = 8, delayMs = 900)
                return true
            }

            val launchIntent = packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            } ?: return false
            startActivity(launchIntent)

            handler.postDelayed({ runSearchRecipientStep(recipient, message, 0) }, 1300)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun runSearchRecipientStep(recipient: String, message: String, retry: Int) {
        try {
            val root = rootInActiveWindow ?: run {
                if (retry < 5) handler.postDelayed({ runSearchRecipientStep(recipient, message, retry + 1) }, 500)
                return
            }
            val input = findFirstEditable(root)
            if (input == null) {
                findAndClickByDesc(root, listOf("search", "खोजें", "dm", "direct", "messages", "मैसेज"))
                handler.postDelayed({
                    val r2 = try { rootInActiveWindow } catch (_: Throwable) { null }
                    val box = findFirstEditable(r2)
                    if (box != null) {
                        setNodeText(box, recipient)
                        handler.postDelayed({ clickRecipientAndSend(recipient, message, 0) }, 1100)
                    } else if (retry < 4) {
                        handler.postDelayed({ runSearchRecipientStep(recipient, message, retry + 1) }, 600)
                    }
                }, 700)
            } else {
                setNodeText(input, recipient)
                handler.postDelayed({ clickRecipientAndSend(recipient, message, 0) }, 1100)
            }
        } catch (_: Throwable) {
        }
    }

    private fun clickRecipientAndSend(recipient: String, message: String, retry: Int) {
        try {
            val root = rootInActiveWindow ?: return
            val targetLower = recipient.lowercase().trim()
            val clicked = findAndClickTextMatch(root, targetLower)
            if (clicked) {
                handler.postDelayed({ typeAndSendMessage(message, 0) }, 900)
            } else if (retry < 4) {
                handler.postDelayed({ clickRecipientAndSend(recipient, message, retry + 1) }, 600)
            }
        } catch (_: Throwable) {
        }
    }

    private fun typeAndSendMessage(message: String, retry: Int) {
        try {
            val root = rootInActiveWindow ?: return
            val msgBox = findMessageInput(root) ?: findLastEditable(root)
            if (msgBox != null) {
                setNodeText(msgBox, message)
                handler.postDelayed({ scheduleAutoSendClick(attempts = 6, delayMs = 350) }, 350)
            } else if (retry < 4) {
                handler.postDelayed({ typeAndSendMessage(message, retry + 1) }, 500)
            }
        } catch (_: Throwable) {
        }
    }

    private fun scheduleAutoSendClick(attempts: Int, delayMs: Long) {
        handler.postDelayed({
            try {
                val root = rootInActiveWindow
                val sent = root != null && findAndClickByDesc(root, listOf("send", "भेजें", "send message"))
                if (!sent && attempts > 1) {
                    scheduleAutoSendClick(attempts - 1, 500)
                }
            } catch (_: Throwable) {
                if (attempts > 1) scheduleAutoSendClick(attempts - 1, 500)
            }
        }, delayMs)
    }

    private fun setNodeText(node: AccessibilityNodeInfo, text: String) {
        try {
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (_: Throwable) {
        }
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.className?.toString()?.contains("EditText") == true) return node
        for (i in 0 until node.childCount) {
            val found = findFirstEditable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun findLastEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        var result: AccessibilityNodeInfo? = null
        if (node.isEditable && node.className?.toString()?.contains("EditText") == true) {
            result = node
        }
        for (i in 0 until node.childCount) {
            val found = findLastEditable(node.getChild(i))
            if (found != null) result = found
        }
        return result
    }

    private fun findMessageInput(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable) {
            val hint = (node.hintText?.toString() ?: "").lowercase()
            val text = (node.text?.toString() ?: "").lowercase()
            if (hint.contains("message") || hint.contains("मैसेज") || text.contains("message")) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val found = findMessageInput(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun findAndClickTextMatch(node: AccessibilityNodeInfo?, query: String): Boolean {
        if (node == null || query.isEmpty()) return false
        try {
            val text = (node.text?.toString() ?: "").lowercase()
            val desc = (node.contentDescription?.toString() ?: "").lowercase()
            if ((text.contains(query) || desc.contains(query)) && node.className?.toString()?.contains("EditText") != true) {
                if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                var parent = node.parent
                var depth = 0
                while (parent != null && depth < 4) {
                    if (parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                    parent = parent.parent
                    depth++
                }
            }
            for (i in 0 until node.childCount) {
                if (findAndClickTextMatch(node.getChild(i), query)) return true
            }
        } catch (_: Throwable) {
        }
        return false
    }
}
