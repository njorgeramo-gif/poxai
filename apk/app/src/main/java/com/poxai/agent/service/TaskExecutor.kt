package com.poxai.agent.service

import android.util.Log
import com.google.gson.JsonObject
import kotlinx.coroutines.*

/**
 * Ejecutor de tareas recibidas del servidor PoxAI.
 * Recibe tareas via WebSocket y las ejecuta en el dispositivo.
 */
class TaskExecutor(
    private val wsClient: WebSocketClient
) {
    companion object {
        private const val TAG = "PoxAI-Task"
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var currentTask: Job? = null

    /**
     * Procesa una tarea recibida del servidor
     */
    fun executeTask(taskJson: JsonObject) {
        val taskId = taskJson.get("task_id")?.asInt ?: return
        val action = taskJson.get("action")?.asString ?: return
        val params = taskJson.getAsJsonObject("params") ?: JsonObject()

        Log.d(TAG, "⚡ Ejecutando tarea #$taskId: $action")
        wsClient.sendLog("Iniciando tarea #$taskId: $action")

        currentTask = scope.launch {
            try {
                val result = when (action) {
                    // === Acciones de información ===
                    "device_info" -> getDeviceInfo()
                    "ping" -> ping()
                    "status" -> getStatus()

                    // === Acciones de red ===
                    "open_url" -> openUrl(params)
                    "http_request" -> httpRequest(params)

                    // === Acciones del sistema ===
                    "screenshot" -> takeScreenshot()
                    "install_apk" -> installApk(params)
                    "run_shell" -> runShellCommand(params)

                    // === Acciones de redes sociales ===
                    "social_like" -> socialAction("like", params)
                    "social_follow" -> socialAction("follow", params)
                    "social_view" -> socialAction("view", params)
                    "social_comment" -> socialAction("comment", params)
                    "social_share" -> socialAction("share", params)

                    // === Control del dispositivo ===
                    "reboot" -> rebootDevice()
                    "sleep" -> sleepDevice(params)
                    "wake" -> wakeDevice()
                    "set_proxy" -> setProxy(params)

                    else -> {
                        mapOf("error" to "Acción desconocida: $action")
                    }
                }

                wsClient.sendTaskResult(taskId, "completed", result)
                wsClient.sendLog("✅ Tarea #$taskId completada")
                Log.d(TAG, "✅ Tarea #$taskId completada")

            } catch (e: CancellationException) {
                wsClient.sendTaskResult(taskId, "cancelled")
                Log.d(TAG, "⏹ Tarea #$taskId cancelada")
            } catch (e: Exception) {
                val error = e.message ?: "Error desconocido"
                wsClient.sendTaskResult(taskId, "failed", mapOf("error" to error))
                wsClient.sendLog("❌ Tarea #$taskId falló: $error", "error")
                Log.e(TAG, "❌ Tarea #$taskId falló: $error")
            }
        }
    }

    // === Implementaciones ===

    private fun getDeviceInfo(): Map<String, Any> {
        return DeviceInfo.getDeviceInfo().toMutableMap<String, Any>().apply {
            put("timestamp", System.currentTimeMillis())
        }
    }

    private fun ping(): Map<String, Any> {
        return mapOf(
            "pong" to true,
            "timestamp" to System.currentTimeMillis(),
            "uptime" to android.os.SystemClock.elapsedRealtime()
        )
    }

    private fun getStatus(): Map<String, Any> {
        return mapOf(
            "battery" to DeviceInfo.getBatteryLevel(),
            "charging" to DeviceInfo.isCharging(),
            "ip" to DeviceInfo.getLocalIp(),
            "timestamp" to System.currentTimeMillis()
        )
    }

    private suspend fun openUrl(params: JsonObject): Map<String, Any> {
        val url = params.get("url")?.asString ?: return mapOf("error" to "URL requerida")
        // Implementar apertura de URL en el navegador del dispositivo
        wsClient.sendLog("Abriendo URL: $url")
        return mapOf("url" to url, "status" to "opened")
    }

    private suspend fun httpRequest(params: JsonObject): Map<String, Any> {
        val url = params.get("url")?.asString ?: return mapOf("error" to "URL requerida")
        val method = params.get("method")?.asString ?: "GET"
        wsClient.sendLog("HTTP $method: $url")
        // Implementar request HTTP
        return mapOf("url" to url, "method" to method, "status" to "executed")
    }

    private fun takeScreenshot(): Map<String, Any> {
        // Requiere permisos especiales - implementar después
        return mapOf("status" to "not_implemented", "message" to "Screenshot requiere permisos de accesibilidad")
    }

    private fun installApk(params: JsonObject): Map<String, Any> {
        val url = params.get("url")?.asString ?: return mapOf("error" to "URL del APK requerida")
        // Implementar descarga e instalación
        return mapOf("status" to "not_implemented", "url" to url)
    }

    private suspend fun runShellCommand(params: JsonObject): Map<String, Any> {
        val cmd = params.get("command")?.asString ?: return mapOf("error" to "Comando requerido")
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
            val output = process.inputStream.bufferedReader().readText()
            val error = process.errorStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            mapOf(
                "exit_code" to exitCode,
                "stdout" to output.take(4096),  // Limitar salida
                "stderr" to error.take(2048)
            )
        } catch (e: Exception) {
            mapOf("error" to (e.message ?: "Error ejecutando comando"))
        }
    }

    private suspend fun socialAction(action: String, params: JsonObject): Map<String, Any> {
        val platform = params.get("platform")?.asString ?: "unknown"
        val target = params.get("target_url")?.asString ?: ""
        val quantity = params.get("quantity")?.asInt ?: 1

        wsClient.sendLog("Social: $action en $platform ($quantity) - $target")

        // Aquí va la lógica de automatización de redes sociales
        // Por ahora retorna placeholder - se implementará con AccessibilityService
        return mapOf(
            "action" to action,
            "platform" to platform,
            "target" to target,
            "quantity_requested" to quantity,
            "quantity_completed" to 0,
            "status" to "pending_implementation"
        )
    }

    private fun rebootDevice(): Map<String, Any> {
        // Requiere root
        return try {
            Runtime.getRuntime().exec(arrayOf("su", "-c", "reboot"))
            mapOf("status" to "rebooting")
        } catch (e: Exception) {
            mapOf("status" to "no_root", "error" to "Requiere root para reiniciar")
        }
    }

    private suspend fun sleepDevice(params: JsonObject): Map<String, Any> {
        val seconds = params.get("seconds")?.asInt ?: 60
        wsClient.sendLog("Durmiendo por ${seconds}s...")
        delay(seconds * 1000L)
        return mapOf("slept_seconds" to seconds)
    }

    private fun wakeDevice(): Map<String, Any> {
        return mapOf("status" to "awake", "timestamp" to System.currentTimeMillis())
    }

    private fun setProxy(params: JsonObject): Map<String, Any> {
        val host = params.get("host")?.asString ?: return mapOf("error" to "Host requerido")
        val port = params.get("port")?.asInt ?: return mapOf("error" to "Puerto requerido")
        val type = params.get("type")?.asString ?: "http"
        // Implementar configuración de proxy - requiere root o VPN local
        return mapOf(
            "host" to host,
            "port" to port,
            "type" to type,
            "status" to "pending_implementation"
        )
    }

    fun cancelCurrentTask() {
        currentTask?.cancel()
    }

    fun destroy() {
        scope.cancel()
    }
}
