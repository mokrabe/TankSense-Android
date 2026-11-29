package com.tanksense.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import org.json.JSONArray
import org.json.JSONObject

/** خدمة تعمل في الخلفية: تستعلم من الحساس عبر الواي فاي وترسل الإشعارات. */
class MonitorService : Service() {
    private class St {
        var full = false; var low = false; var float = false
        var fail = 0; var bad = 0
        var offAlert = false; var sensorAlert = false
    }

    private val states = HashMap<String, St>()
    @Volatile private var running = false
    private var worker: Thread? = null
    private lateinit var nm: NotificationManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        channels()
        val n = ongoing("TankSense", "جارٍ المراقبة…")
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
        if (!running) {
            running = true
            worker = Thread {
                while (running) {
                    try { cycle() } catch (e: Exception) { }
                    try { Thread.sleep(15000) } catch (e: InterruptedException) { break }
                }
            }.also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        worker?.interrupt()
        super.onDestroy()
    }

    private fun channels() {
        nm.createNotificationChannel(NotificationChannel("alerts", "تنبيهات الخزان", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true); enableLights(true)
        })
        nm.createNotificationChannel(NotificationChannel("monitor", "المراقبة المستمرة", NotificationManager.IMPORTANCE_LOW))
    }

    private fun open(): PendingIntent =
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun ongoing(title: String, text: String): Notification =
        Notification.Builder(this, "monitor").setSmallIcon(R.drawable.ic_notify).setContentTitle(title)
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open()).build()

    private fun alert(key: Int, title: String, text: String) {
        val n = Notification.Builder(this, "alerts").setSmallIcon(R.drawable.ic_notify).setContentTitle(title)
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true).setCategory(Notification.CATEGORY_ALARM).setContentIntent(open()).build()
        nm.notify(key, n)
    }

    private fun cycle() {
        val sp = getSharedPreferences("tank", MODE_PRIVATE)
        val devs = JSONArray(sp.getString("devices", "[]") ?: "[]")
        val set = try { JSONObject(sp.getString("settings", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        val notif = set.optBoolean("notif", true)
        val lowT = set.optInt("low", 20)
        val highT = set.optInt("high", 95)
        val offSec = set.optInt("offMin", 3) * 60
        val lines = ArrayList<String>()
        var changed = false

        for (i in 0 until devs.length()) {
            val d = devs.getJSONObject(i)
            val id = d.optString("id")
            val name = d.optString("name", "خزان")
            val st = states.getOrPut(id) { St() }
            val key = 100 + (Math.abs(id.hashCode()) % 500) * 10

            var r = Net.http("GET", "http://${d.optString("ip")}/api/status", "", "", 2500, 3500)
            if (r.first != 200 && st.fail >= 1) {                       // ربما تغيّر عنوان IP
                val ip = Net.findDevice(id)
                if (ip != null) {
                    d.put("ip", ip); changed = true
                    r = Net.http("GET", "http://$ip/api/status", "", "", 2500, 3500)
                }
            }
            if (r.first != 200) {
                st.fail++
                lines.add("$name: غير متصل")
                if (notif && !st.offAlert && st.fail * 15 >= offSec) {
                    st.offAlert = true
                    alert(key + 5, "$name غير متصل", "انقطع الاتصال بالحساس. تحقق من الكهرباء والواي فاي.")
                }
                continue
            }
            if (st.offAlert) { st.offAlert = false; nm.cancel(key + 5) }
            st.fail = 0
            val s = JSONObject(r.second)
            val p = s.optDouble("p", 0.0)
            val ok = s.optBoolean("ok", false)
            val fl = s.optBoolean("f", false)
            lines.add("$name: ${p.toInt()}% · ${s.optDouble("l", 0.0).toInt()} L" + if (fl) " ⛔" else "")

            if (notif) {
                if (fl && !st.float) alert(key + 1, "⛔ $name: خطر فيضان", "عوامة الفيضان فعّالة — تم قطع المضخة. المستوى ${p.toInt()}%.")
                if (!fl && st.float) nm.cancel(key + 1)
                st.float = fl

                if (p >= highT && !st.full) { st.full = true; alert(key + 2, "$name ممتلئ", "وصل مستوى الماء إلى ${p.toInt()}%.") }
                else if (p < highT - 5) { st.full = false }

                if (p <= lowT && !st.low && ok) { st.low = true; alert(key + 3, "$name منخفض", "مستوى الماء ${p.toInt()}% فقط.") }
                else if (p > lowT + 5) { st.low = false; nm.cancel(key + 3) }

                if (!ok) {
                    st.bad++
                    if (st.bad >= 3 && !st.sensorAlert) { st.sensorAlert = true; alert(key + 4, "$name: خلل في الحساس", "حساس الألتراسونيك لا يستجيب. تحقق من التوصيل.") }
                } else { st.bad = 0; if (st.sensorAlert) { st.sensorAlert = false; nm.cancel(key + 4) } }
            }
        }
        if (changed) sp.edit().putString("devices", devs.toString()).apply()
        nm.notify(1, ongoing("TankSense", if (lines.isEmpty()) "لا توجد أجهزة" else lines.joinToString("\n")))
    }
}
