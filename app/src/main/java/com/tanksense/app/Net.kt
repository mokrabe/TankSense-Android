package com.tanksense.app

import org.json.JSONObject
import java.net.Inet4Address
import java.net.HttpURLConnection
import java.net.NetworkInterface
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors

object Net {
    fun http(method: String, url: String, body: String, token: String, connectMs: Int = 3000, readMs: Int = 5000): Pair<Int, String> {
        var c: HttpURLConnection? = null
        return try {
            c = URL(url).openConnection() as HttpURLConnection
            c.requestMethod = method
            c.connectTimeout = connectMs
            c.readTimeout = readMs
            if (token.isNotEmpty()) c.setRequestProperty("X-Token", token)
            if (method == "POST") {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val st = if (code >= 400) c.errorStream else c.inputStream
            Pair(code, st?.bufferedReader()?.use { it.readText() } ?: "")
        } catch (e: Exception) {
            Pair(0, e.message ?: "")
        } finally {
            c?.disconnect()
        }
    }

    /** بادئة الشبكة المحلية للهاتف، مثل 192.168.1. */
    private fun prefix(): String? {
        val ifs = NetworkInterface.getNetworkInterfaces() ?: return null
        for (ni in ifs) {
            if (!ni.isUp || ni.isLoopback) continue
            for (a in ni.inetAddresses) {
                if (a is Inet4Address && a.isSiteLocalAddress) {
                    val p = a.hostAddress!!.split(".")
                    return "${p[0]}.${p[1]}.${p[2]}."
                }
            }
        }
        return null
    }

    /** يبحث في الشبكة /24 عن الجهاز بمعرّفه (عند تغيّر عنوان IP). */
    fun findDevice(id: String): String? {
        val pre = prefix() ?: return null
        val pool = Executors.newFixedThreadPool(48)
        try {
            val tasks = (1..254).map { i ->
                Callable<String?> {
                    val ip = pre + i
                    val (code, body) = http("GET", "http://$ip/api/info", "", "", 400, 900)
                    if (code == 200 && try { JSONObject(body).optString("id") == id } catch (e: Exception) { false }) ip else null
                }
            }
            for (f in pool.invokeAll(tasks)) {
                val r = try { f.get() } catch (e: Exception) { null }
                if (r != null) return r
            }
            return null
        } finally {
            pool.shutdownNow()
        }
    }
}
