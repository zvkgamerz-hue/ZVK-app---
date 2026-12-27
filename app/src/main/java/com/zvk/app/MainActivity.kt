package com.zvk.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.AlarmClock
import android.provider.Settings
import android.util.Base64
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private val zvkUrl = "https://ais-pre-3ojxnp3eivkqx7ju4dvefy-936275000782.asia-east1.run.app"
    private var nativePlayer: MediaPlayer? = null

    @Volatile
    private var isAppVisible: Boolean = true

    @Volatile
    private var keepAliveInBackground: Boolean = true

    private inner class KeepAliveWebView(context: Context) : WebView(context) {
        override fun onWindowVisibilityChanged(visibility: Int) {
            if (keepAliveInBackground) {
                super.onWindowVisibilityChanged(View.VISIBLE)
            } else {
                super.onWindowVisibilityChanged(visibility)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNeededPermissions()
        requestBatteryOptimizationExemption()

        webView = KeepAliveWebView(this)
        setContentView(webView)

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.javaScriptCanOpenWindowsAutomatically = true

        webView.addJavascriptInterface(ZvkBridge(), "Android")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                runOnUiThread {
                    request?.grant(request.resources)
                }
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    if (url.contains("ais-pre-") || url.contains("ais-dev-")) {
                        return false
                    }
                    return openExternalUri(url)
                }
                return openExternalUri(url)
            }
        }

        webView.loadUrl(zvkUrl)
    }

    private fun notifyNativeAudioDone() {
        runOnUiThread {
            try {
                webView.evaluateJavascript(
                    "window.__alfredOnNativeAudioDone && window.__alfredOnNativeAudioDone()",
                    null
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun openExternalUri(url: String): Boolean {
        return try {
            val intent = if (url.startsWith("intent:")) {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        } catch (_: Exception) {
            true
        }
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 200)
        }
    }

    private fun requestBatteryOptimizationExemption() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
                if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                }
            } catch (_: Exception) {
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isAppVisible = true
        try {
            webView.onResume()
            webView.resumeTimers()
            webView.evaluateJavascript(
                "window.__alfredOnAppResume && window.__alfredOnAppResume()",
                null
            )
        } catch (_: Exception) {
        }
    }

    override fun onPause() {
        isAppVisible = false
        super.onPause()
        if (keepAliveInBackground) {
            try {
                webView.onResume()
                webView.resumeTimers()
            } catch (_: Exception) {
            }
        }
    }

    override fun onStop() {
        isAppVisible = false
        super.onStop()
        if (keepAliveInBackground) {
            try {
                webView.onResume()
                webView.resumeTimers()
            } catch (_: Exception) {
            }
        }
    }

    override fun onDestroy() {
        try {
            nativePlayer?.release()
            nativePlayer = null
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            moveTaskToBack(true)
        }
    }

    inner class ZvkBridge {

        @JavascriptInterface
        fun isAppInForeground(): Boolean {
            return isAppVisible
        }

        @JavascriptInterface
        fun playBase64Wav(base64Wav: String): Boolean {
            return try {
                val bytes = Base64.decode(base64Wav, Base64.DEFAULT)
                if (bytes.isEmpty()) return false
                runOnUiThread {
                    var tempFile: File? = null
                    try {
                        nativePlayer?.release()
                        nativePlayer = null
                        val outFile = File(cacheDir, "alfred_reply_${System.currentTimeMillis()}.wav")
                        tempFile = outFile
                        outFile.writeBytes(bytes)
                        nativePlayer = MediaPlayer().apply {
                            setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build()
                            )
                            setDataSource(outFile.absolutePath)
                            setOnCompletionListener { mp ->
                                try { mp.release() } catch (_: Exception) {}
                                try { outFile.delete() } catch (_: Exception) {}
                                if (nativePlayer === mp) nativePlayer = null
                                notifyNativeAudioDone()
                            }
                            setOnErrorListener { mp, _, _ ->
                                try { mp.release() } catch (_: Exception) {}
                                try { outFile.delete() } catch (_: Exception) {}
                                if (nativePlayer === mp) nativePlayer = null
                                notifyNativeAudioDone()
                                true
                            }
                            prepare()
                            start()
                        }
                    } catch (_: Exception) {
                        try { tempFile?.delete() } catch (_: Exception) {}
                        notifyNativeAudioDone()
                    }
                }
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun openAppSmart(
            appName: String,
            webUrl: String,
            packagesCsv: String,
            query: String,
            playStoreUrl: String,
            intentUri: String
        ) {
            runOnUiThread {
                val pm = packageManager
                val pkgs = packagesCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val installedPkg = pkgs.firstOrNull { pkg ->
                    pm.getLaunchIntentForPackage(pkg) != null
                }

                // Instagram auto-search via Accessibility Service
                if (query.isNotBlank() && installedPkg == "com.instagram.android") {
                    pm.getLaunchIntentForPackage(installedPkg)?.let {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(it)
                        ZvkAccessibilityService.instance?.autoSearchInApp(query)
                        return@runOnUiThread
                    }
                }

                // Direct search inside YouTube / other apps supporting ACTION_VIEW search
                if (query.isNotBlank() && installedPkg != null && webUrl.startsWith("http")) {
                    try {
                        val i = Intent(Intent.ACTION_VIEW, Uri.parse(webUrl))
                        i.setPackage(installedPkg)
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(i)
                        return@runOnUiThread
                    } catch (_: Exception) {
                    }
                }

                // Native system app intent (real Album / Gallery, Camera, Settings)
                if (intentUri.startsWith("intent:") && query.isBlank()) {
                    try {
                        val i = Intent.parseUri(intentUri, Intent.URI_INTENT_SCHEME)
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (i.resolveActivity(pm) != null) {
                            startActivity(i)
                            return@runOnUiThread
                        }
                    } catch (_: Exception) {
                    }
                }

                // Installed app launch (including OEM Gallery packages)
                if (installedPkg != null) {
                    pm.getLaunchIntentForPackage(installedPkg)?.let {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(it)
                        return@runOnUiThread
                    }
                }

                // App not installed -> Google Play Store download page
                val firstPkg = pkgs.firstOrNull()
                val marketUri = when {
                    !firstPkg.isNullOrBlank() -> "market://details?id=$firstPkg"
                    playStoreUrl.startsWith("http") -> playStoreUrl
                    else -> "market://search?q=${Uri.encode(appName)}"
                }
                try {
                    val psIntent = Intent(Intent.ACTION_VIEW, Uri.parse(marketUri))
                    psIntent.setPackage("com.android.vending")
                    psIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(psIntent)
                } catch (_: Exception) {
                    try {
                        val fallback = if (playStoreUrl.startsWith("http")) playStoreUrl else webUrl
                        if (fallback.isNotBlank()) {
                            startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(fallback))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }

        @JavascriptInterface
        fun openApp(appName: String, webUrl: String, packageName: String) {
            openAppSmart(appName, webUrl, packageName, "", "", "")
        }

        @JavascriptInterface
        fun performAction(action: String, value: String): Boolean {
            return ZvkAccessibilityService.instance?.runAction(action) ?: false
        }

        @JavascriptInterface
        fun sendMessage(pkg: String, recipient: String, message: String, phone: String): Boolean {
            val svc = ZvkAccessibilityService.instance ?: return false
            return svc.sendAutoMessage(pkg, recipient, message, phone)
        }

        @JavascriptInterface
        fun isAccessibilityEnabled(): Boolean {
            return ZvkAccessibilityService.isConnected()
        }

        @JavascriptInterface
        fun openAccessibilitySettings() {
            runOnUiThread {
                try {
                    startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun setAlarm(hour: Int, minute: Int, message: String) {
            runOnUiThread {
                try {
                    val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
                        putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
                        putExtra(AlarmClock.EXTRA_MESSAGE, message.ifBlank { "ALFRED Alarm" })
                        putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(intent)
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun makeCall(phone: String, name: String) {
            runOnUiThread {
                val clean = phone.trim()
                if (clean.isEmpty()) return@runOnUiThread
                val hasCallPerm = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.CALL_PHONE
                ) == PackageManager.PERMISSION_GRANTED
                val intent = Intent(
                    if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL,
                    Uri.parse("tel:$clean")
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                try {
                    startActivity(intent)
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun setFlashlight(enable: Boolean) {
            runOnUiThread {
                try {
                    val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
                    val camId = cm.cameraIdList.firstOrNull() ?: return@runOnUiThread
                    cm.setTorchMode(camId, enable)
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun lockScreen() {
            ZvkAccessibilityService.instance?.runAction("lock_screen")
        }

        @JavascriptInterface
        fun bringToFront() {
            runOnUiThread {
                try {
                    val i = Intent(this@MainActivity, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(i)
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun setBackgroundMic(enabled: Boolean) {
            keepAliveInBackground = enabled
            val svcIntent = Intent(this@MainActivity, ZvkMicService::class.java)
            if (enabled) {
                svcIntent.action = "com.zvk.app.START_MIC"
                val hasMic = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (hasMic) {
                    try {
                        ContextCompat.startForegroundService(this@MainActivity, svcIntent)
                    } catch (_: Exception) {
                    }
                }
            } else {
                svcIntent.action = "com.zvk.app.STOP_MIC"
                try {
                    stopService(svcIntent)
                } catch (_: Exception) {
                }
            }
        }
    }
}
