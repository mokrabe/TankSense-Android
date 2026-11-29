package com.tanksense.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val devs = try { JSONArray(ctx.getSharedPreferences("tank", Context.MODE_PRIVATE).getString("devices", "[]")) } catch (e: Exception) { JSONArray() }
        if (devs.length() > 0) {
            try { ctx.startForegroundService(Intent(ctx, MonitorService::class.java)) } catch (e: Exception) { }
        }
    }
}
