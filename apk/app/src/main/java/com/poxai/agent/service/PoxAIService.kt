package com.poxai.agent.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.gson.JsonObject
import com.poxai.agent.PoxAIApp
import com.poxai.agent.R
import com.poxai.agent.config.Config
import com.poxai.agent.ui.MainActivity

class PoxAIService : Service(), WebSocketClient.WebSocketListener {

    companion object {
        private const val TAG = "PoxAI-Service"

        fun start(context: Context) {
            val intent = Intent(context, PoxAIService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, PoxAIService::class.java)
            context.stopService(intent)
        }
    }

    private var wsClient: WebSocketClient? = null
    private var taskExecutor: TaskExecutor? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var statusCallback: ((Boolean, String) -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "🚀 Servicio PoxAI creado")
        DeviceInfo.init(this)
        acquireWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "▶️ Servicio iniciado")
        startForeground(Config.NOTIFICATION_ID, createNotification("Conectando..."))
        connectToServer()
        return START_STICKY  // Android reinicia el servicio si lo mata
    }

    private fun connectToServer() {
        val prefs = getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE)
        val serverUrl = prefs.getString(Config.KEY_SERVER_URL, "") ?: ""
        val apiKey = prefs.getString(Config.KEY_API_KEY, "") ?: ""
        val deviceId = prefs.getInt(Config.KEY_DEVICE_ID, -1)

        if (serverUrl.isEmpty() || apiKey.isEmpty() || deviceId == -1) {
            Log.e(TAG, "❌ No configurado. Server=$serverUrl, API Key=${apiKey.take(8)}..., Device=$deviceId")
            updateNotification("No configurado")
            return
        }

        wsClient?.disconnect()
        wsClient = WebSocketClient(serverUrl, apiKey, deviceId, this)
        taskExecutor = TaskExecutor(this, wsClient!!)
        wsClient?.connect()
    }

    // === WebSocket Callbacks ===

    override fun onConnected() {
        Log.d(TAG, "✅ Conectado al servidor")
        updateNotification("Conectado ✅")
        statusCallback?.invoke(true, "Conectado")
    }

    override fun onDisconnected() {
        Log.d(TAG, "❌ Desconectado")
        updateNotification("Desconectado - Reconectando...")
        statusCallback?.invoke(false, "Desconectado")
    }

    override fun onTaskReceived(task: JsonObject) {
        Log.d(TAG, "📋 Tarea recibida: ${task}")
        taskExecutor?.executeTask(task)
    }

    override fun onError(error: String) {
        Log.e(TAG, "❌ Error: $error")
        updateNotification("Error: $error")
        statusCallback?.invoke(false, "Error: $error")
    }

    override fun onLog(message: String) {
        Log.d(TAG, "📝 $message")
    }

    // === Notificaciones ===

    private fun createNotification(status: String): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, PoxAIApp.CHANNEL_ID)
            .setContentTitle("PoxAI Agent")
            .setContentText(status)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(status: String) {
        try {
            val notification = createNotification(status)
            val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            manager.notify(Config.NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.e(TAG, "Error actualizando notificación: ${e.message}")
        }
    }

    // === WakeLock para mantener el dispositivo activo ===

    private fun acquireWakeLock() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "PoxAI::ServiceWakeLock"
        ).apply {
            acquire(10 * 60 * 60 * 1000L)  // 10 horas max
        }
    }

    // === Lifecycle ===

    fun setStatusCallback(callback: (Boolean, String) -> Unit) {
        statusCallback = callback
    }

    fun isConnected(): Boolean = wsClient?.isConnected() ?: false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Log.d(TAG, "⏹ Servicio destruido")
        wsClient?.disconnect()
        taskExecutor?.destroy()
        wakeLock?.let {
            if (it.isHeld) it.release()
        }
        super.onDestroy()
    }
}
