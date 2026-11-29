package com.tanksense.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID

/** عميل BLE: يبحث عن حساس في وضع الاقتران ويتبادل معه أسطر JSON. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class Ble(private val ctx: Context, private val emit: (String, String) -> Unit) {
    companion object {
        val SVC: UUID = UUID.fromString("7d0a0001-5a7e-4c1e-9a6f-7a6e6b000001")
        val RX: UUID = UUID.fromString("7d0a0002-5a7e-4c1e-9a6f-7a6e6b000001")
        val TX: UUID = UUID.fromString("7d0a0003-5a7e-4c1e-9a6f-7a6e6b000001")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val mgr = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val main = Handler(Looper.getMainLooper())
    private var scanner: BluetoothLeScanner? = null
    private var gatt: BluetoothGatt? = null
    private var rx: BluetoothGattCharacteristic? = null
    private var payload = 20
    private val queue = ArrayDeque<ByteArray>()
    private var writing = false
    private val buf = ByteArrayOutputStream()
    private val seen = HashSet<String>()
    private var scanning = false

    private val scanCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, r: ScanResult) {
            val a = r.device.address
            if (!seen.add(a)) return
            val name = r.scanRecord?.deviceName ?: r.device.name ?: "TankSense"
            emit("found", JSONObject().put("addr", a).put("name", name).put("rssi", r.rssi).toString())
        }
        override fun onScanFailed(errorCode: Int) { emit("scanfail", errorCode.toString()) }
    }

    fun scan() {
        stopScan()
        seen.clear()
        val ad = mgr.adapter
        if (ad == null || !ad.isEnabled) { emit("btoff", ""); return }
        scanner = ad.bluetoothLeScanner
        val filters = listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(SVC)).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanning = true
        scanner?.startScan(filters, settings, scanCb)
        main.postDelayed({ if (scanning) { stopScan(); emit("scandone", "") } }, 15000)
    }

    fun stopScan() {
        if (scanning) { try { scanner?.stopScan(scanCb) } catch (e: Exception) {} }
        scanning = false
    }

    fun connect(addr: String) {
        stopScan()
        close()
        buf.reset(); queue.clear(); writing = false; payload = 20
        val d: BluetoothDevice = mgr.adapter.getRemoteDevice(addr)
        gatt = d.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
    }

    fun close() {
        try { gatt?.disconnect() } catch (e: Exception) {}
        try { gatt?.close() } catch (e: Exception) {}
        gatt = null; rx = null
    }

    fun send(json: String) {
        val bytes = (json + "\n").toByteArray(Charsets.UTF_8)
        synchronized(queue) {
            var i = 0
            while (i < bytes.size) {
                val e = minOf(bytes.size, i + payload)
                queue.addLast(bytes.copyOfRange(i, e)); i = e
            }
        }
        pump()
    }

    private fun pump() {
        val c = rx ?: return
        val g = gatt ?: return
        val chunk: ByteArray
        synchronized(queue) {
            if (writing || queue.isEmpty()) return
            chunk = queue.removeFirst()
            writing = true
        }
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        c.value = chunk
        if (!g.writeCharacteristic(c)) { writing = false; emit("err", "write") }
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (!g.requestMtu(247)) g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                try { g.close() } catch (e: Exception) {}
                if (gatt === g) gatt = null
                emit("disc", status.toString())
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            payload = if (status == 0) minOf(mtu - 3, 180) else 20
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(SVC)
            if (status != 0 || svc == null) { emit("err", "nosvc"); return }
            rx = svc.getCharacteristic(RX)
            val tx = svc.getCharacteristic(TX)
            g.setCharacteristicNotification(tx, true)
            val d = tx.getDescriptor(CCCD)
            d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            g.writeDescriptor(d)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            emit(if (status == 0) "ready" else "err", "cccd")
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            writing = false
            if (status != 0) emit("err", "write$status") else pump()
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            for (b in c.value) {
                if (b.toInt() == '\n'.code) {
                    val line = String(buf.toByteArray(), Charsets.UTF_8)
                    buf.reset()
                    if (line.isNotBlank()) emit("msg", line)
                } else buf.write(b.toInt())
            }
        }
    }
}
