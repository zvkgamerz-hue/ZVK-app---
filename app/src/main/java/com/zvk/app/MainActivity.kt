package com.zvk.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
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

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private val zvkUrl = "https://ais-pre-3ojxnp3eivkqx7ju4dvefy-936275000782.asia-east1.run.app"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNeededPermissions()

        webView = WebView(this)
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

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            moveTaskToBack(true)
        }
    }

    inner class ZvkBridge {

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

                // 1. Search directly inside installed app (YouTube, Instagram, etc.)
                if (query.isNotBlank() && installedPkg != null && webUrl.startsWith("http")) {
                    try {
                        val i = Intent(Intent.ACTION_VIEW, Uri.parse(webUrl))
                        i.setPackage(installedPkg)
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(i)
                        return@runOnUiThread
                    } catch (_: Exception) {}
                }

                // 2. Real system app intent (Album / Gallery, Camera, Settings)
                if (intentUri.startsWith("intent:") && query.isBlank()) {
                    try {
                        val i = Intent.parseUri(intentUri, Intent.URI_INTENT_SCHEME)
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (i.resolveActivity(pm) != null) {
                            startActivity(i)
                            return@runOnUiThread
                        }
                    } catch (_: Exception) {}
                }

                // 3. Installed app launch (including Vivo/Miui/Oppo/Samsung Gallery)
                if (installedPkg != null) {
                    pm.getLaunchIntentForPackage(installedPkg)?.let {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(it)
                        return@runOnUiThread
                    }
                }

                // 4. App not installed -> Open Google Play Store download page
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
                    val fallback = if (playStoreUrl.startsWith("http")) playStoreUrl else webUrl
                    if (fallback.isNotBlank()) {
                        startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(fallback))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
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
                } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun setFlashlight(enable: Boolean) {
            runOnUiThread {
                try {
                    val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
                    val camId = cm.cameraIdList.firstOrNull() ?: return@runOnUiThread
                    cm.setTorchMode(camId, enable)
                } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun lockScreen() {
            ZvkAccessibilityService.instance?.runAction("lock_screen")
        }

        @JavascriptInterface
        fun bringToFront() {
            runOnUiThread {
                val i = Intent(this@MainActivity, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(i)
            }
        }

        @JavascriptInterface
        fun setBackgroundMic(enabled: Boolean) {
            val svcIntent = Intent(this@MainActivity, ZvkMicService::class.java)
            if (enabled) {
                val hasMic = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (hasMic) {
                    ContextCompat.startForegroundService(this@MainActivity, svcIntent)
                }
            } else {
                stopService(svcIntent)
            }
        }
    }
}
