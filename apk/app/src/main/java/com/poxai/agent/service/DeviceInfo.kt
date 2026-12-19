package com.poxai.agent.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import java.net.Inet4Address
import java.net.NetworkInterface

object DeviceInfo {

    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun getDeviceName(): String {
        return "${Build.MANUFACTURER} ${Build.MODEL}".trim()
    }

    fun getDeviceModel(): String = Build.MODEL

    fun getAndroidVersion(): String = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"

    fun getAndroidId(): String {
        return appContext?.let {
            Settings.Secure.getString(it.contentResolver, Settings.Secure.ANDROID_ID)
        } ?: "unknown"
    }

    fun getBatteryLevel(): Int {
        val ctx = appContext ?: return -1
        return try {
            val batteryManager = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        } catch (e: Exception) {
            val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) (level * 100 / scale) else -1
        }
    }

    fun isCharging(): Boolean {
        val ctx = appContext ?: return false
        val batteryManager = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return batteryManager.isCharging
    }

    fun getLocalIp(): String {
        try {
            // Primero intentar por WiFi
            val ctx = appContext
            if (ctx != null) {
                val wifiManager = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val ip = wifiManager?.connectionInfo?.ipAddress ?: 0
                if (ip != 0) {
                    return "${ip and 0xFF}.${ip shr 8 and 0xFF}.${ip shr 16 and 0xFF}.${ip shr 24 and 0xFF}"
                }
            }

            // Fallback: recorrer interfaces de red
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (iface.isLoopback || !iface.isUp) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress ?: "0.0.0.0"
                    }
                }
            }
        } catch (e: Exception) {
            // Ignorar
        }
        return "0.0.0.0"
    }

    fun getDeviceInfo(): Map<String, String> {
        return mapOf(
            "name" to getDeviceName(),
            "model" to getDeviceModel(),
            "android" to getAndroidVersion(),
            "android_id" to getAndroidId(),
            "battery" to "${getBatteryLevel()}%",
            "charging" to "${isCharging()}",
            "ip" to getLocalIp(),
            "manufacturer" to Build.MANUFACTURER,
            "brand" to Build.BRAND,
            "hardware" to Build.HARDWARE
        )
    }
}
