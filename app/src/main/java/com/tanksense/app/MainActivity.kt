package com.tanksense.app

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var ble: Ble
    private val io = Executors.newCachedThreadPool()
    private val prefs by lazy { getSharedPreferences("tank", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.setBackgroundColor(0xFF050A14.toInt())
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        setContentView(web)
        ble = Ble(this) { t, s -> emit(t, s) }
        web.addJavascriptInterface(Bridge(), "Android")
        web.loadUrl("file:///android_asset/index.html")
    }

    fun emit(type: String, payload: String) {
        runOnUiThread {
            web.evaluateJavascript("window.onNative&&window.onNative(${JSONObject.quote(type)},${JSONObject.quote(payload)})", null)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("(window.onBack?window.onBack():false)") { r ->
            if (r != "true") moveTaskToBack(true)
        }
    }

    private fun perms(kind: String): Array<String> = when (kind) {
        "ble" -> if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
                 else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        "notif" -> if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
        else -> emptyArray()
    }

    private fun has(kind: String) = perms(kind).all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val kind = if (requestCode == 1) "ble" else "notif"
        emit("perm", JSONObject().put("kind", kind).put("ok", has(kind)).toString())
    }

    inner class Bridge {
        @JavascriptInterface
        fun http(id: Int, method: String, url: String, body: String, token: String) {
            io.execute {
                val (code, text) = Net.http(method, url, body, token)
                emit("http", JSONObject().put("id", id).put("status", code).put("body", text).toString())
            }
        }
        @JavascriptInterface fun store(k: String, v: String) { prefs.edit().putString(k, v).apply() }
        @JavascriptInterface fun load(k: String): String = prefs.getString(k, "") ?: ""
        @JavascriptInterface fun hasPerm(kind: String): Boolean = has(kind)
        @JavascriptInterface fun askPerm(kind: String) {
            runOnUiThread { requestPermissions(perms(kind), if (kind == "ble") 1 else 2) }
        }
        @JavascriptInterface fun btEnable() {
            runOnUiThread { try { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } catch (e: Exception) { } }
        }
        @JavascriptInterface fun bleScan() { runOnUiThread { ble.scan() } }
        @JavascriptInterface fun bleConnect(addr: String) { runOnUiThread { ble.connect(addr) } }
        @JavascriptInterface fun bleSend(json: String) { ble.send(json) }
        @JavascriptInterface fun bleClose() { runOnUiThread { ble.close() } }
        @JavascriptInterface
        fun findIp(id: String) {
            io.execute {
                val ip = Net.findDevice(id)
                emit("ip", JSONObject().put("id", id).put("ip", ip ?: "").toString())
            }
        }
        @JavascriptInterface
        fun startMonitor() {
            runOnUiThread { try { startForegroundService(Intent(this@MainActivity, MonitorService::class.java)) } catch (e: Exception) { } }
        }
        @JavascriptInterface
        fun stopMonitor() { runOnUiThread { stopService(Intent(this@MainActivity, MonitorService::class.java)) } }
        @JavascriptInterface
        fun batteryExempt() {
            runOnUiThread {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                    try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } catch (e: Exception) { }
                }
            }
        }
    }
}
