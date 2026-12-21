package com.poxai.agent.service

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.poxai.agent.config.Config
import kotlinx.coroutines.*
import okhttp3.*
import java.util.concurrent.TimeUnit

class WebSocketClient(
    private val serverUrl: String,
    private val apiKey: String,
    private val deviceId: Int = 0,  // 0 = auto-register
    private val listener: WebSocketListener
) {
    companion object {
        private const val TAG = "PoxAI-WS"
    }

    private var webSocket: WebSocket? = null
    private var client: OkHttpClient? = null
    private var isConnected = false
    private var reconnectJob: Job? = null
    private var heartbeatJob: Job? = null
    private var currentReconnectDelay = Config.RECONNECT_DELAY_MS
    private val gson = Gson()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    interface WebSocketListener {
        fun onConnected()
        fun onDisconnected()
        fun onTaskReceived(task: JsonObject)
        fun onError(error: String)
        fun onLog(message: String)
    }

    fun connect() {
        if (isConnected) return

        client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MINUTES)  // Sin timeout para WebSocket
            .writeTimeout(15, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        // Usar auto-register si deviceId es 0
        val wsUrl = if (deviceId == 0) {
            "$serverUrl/ws/device/$apiKey"
        } else {
            "$serverUrl/ws/device/$apiKey/$deviceId"
        }
        Log.d(TAG, "Conectando a: $wsUrl")

        val request = Request.Builder()
            .url(wsUrl)
            .build()

        webSocket = client?.newWebSocket(request, object : okhttp3.WebSocketListener() {

            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d(TAG, "✅ Conectado al servidor")
                isConnected = true
                currentReconnectDelay = Config.RECONNECT_DELAY_MS

                // Si es auto-register, enviar info del dispositivo como primer mensaje
                if (deviceId == 0) {
                    val initInfo = JsonObject().apply {
                        addProperty("name", DeviceInfo.getDeviceName())
                        addProperty("model", DeviceInfo.getDeviceModel())
                        addProperty("ip", DeviceInfo.getLocalIp())
                        addProperty("battery", DeviceInfo.getBatteryLevel())
                        addProperty("android_id", DeviceInfo.getAndroidId())
                    }
                    webSocket.send(gson.toJson(initInfo))
                    Log.d(TAG, "📤 Info del dispositivo enviada para auto-registro")
                }

                listener.onConnected()
                startHeartbeat()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val json = gson.fromJson(text, JsonObject::class.java)
                    val type = json.get("type")?.asString ?: ""

                    Log.d(TAG, "📩 Mensaje recibido: $type")

                    when (type) {
                        "task" -> listener.onTaskReceived(json)
                        "registered" -> {
                            val assignedId = json.get("device_id")?.asInt ?: 0
                            Log.d(TAG, "✅ Auto-registrado como dispositivo #$assignedId")
                            listener.onLog("Registrado como dispositivo #$assignedId")
                        }
                        "ping" -> sendPong()
                        "command" -> handleCommand(json)
                        else -> Log.d(TAG, "Tipo desconocido: $type")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error parseando mensaje: ${e.message}")
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "🔄 Servidor cerrando conexión: $code - $reason")
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "❌ Conexión cerrada: $code - $reason")
                isConnected = false
                stopHeartbeat()
                listener.onDisconnected()
                scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e(TAG, "❌ Error de conexión: ${t.message}")
                isConnected = false
                stopHeartbeat()
                listener.onError(t.message ?: "Error desconocido")
                scheduleReconnect()
            }
        })
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && isConnected) {
                sendHeartbeat()
                delay(Config.HEARTBEAT_INTERVAL_MS)
            }
        }
    }

    private fun stopHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    private fun sendHeartbeat() {
        val heartbeat = JsonObject().apply {
            addProperty("type", "heartbeat")
            addProperty("battery", DeviceInfo.getBatteryLevel())
            addProperty("ip", DeviceInfo.getLocalIp())
            addProperty("timestamp", System.currentTimeMillis())
        }
        send(heartbeat)
    }

    private fun sendPong() {
        val pong = JsonObject().apply {
            addProperty("type", "pong")
            addProperty("timestamp", System.currentTimeMillis())
        }
        send(pong)
    }

    private fun handleCommand(json: JsonObject) {
        val command = json.get("command")?.asString ?: return
        Log.d(TAG, "⚡ Comando recibido: $command")
        listener.onLog("Comando: $command")
    }

    fun sendTaskResult(taskId: Int, status: String, result: Map<String, Any> = emptyMap()) {
        val json = JsonObject().apply {
            addProperty("type", "task_result")
            addProperty("task_id", taskId)
            addProperty("status", status)
            add("result", gson.toJsonTree(result))
        }
        send(json)
    }

    fun sendLog(message: String, level: String = "info") {
        val json = JsonObject().apply {
            addProperty("type", "log")
            addProperty("message", message)
            addProperty("level", level)
            addProperty("timestamp", System.currentTimeMillis())
        }
        send(json)
    }

    private fun send(json: JsonObject): Boolean {
        return try {
            val sent = webSocket?.send(gson.toJson(json)) ?: false
            if (!sent) Log.w(TAG, "No se pudo enviar mensaje")
            sent
        } catch (e: Exception) {
            Log.e(TAG, "Error enviando: ${e.message}")
            false
        }
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            Log.d(TAG, "🔄 Reconectando en ${currentReconnectDelay / 1000}s...")
            delay(currentReconnectDelay)
            currentReconnectDelay = (currentReconnectDelay * Config.RECONNECT_BACKOFF_MULTIPLIER).toLong()
                .coerceAtMost(Config.MAX_RECONNECT_DELAY_MS)
            connect()
        }
    }

    fun disconnect() {
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        scope.cancel()
        webSocket?.close(1000, "App cerrada")
        client?.dispatcher?.executorService?.shutdown()
        isConnected = false
    }

    fun isConnected(): Boolean = isConnected
}
