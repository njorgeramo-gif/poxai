package com.poxai.agent.service

import android.content.Context
import android.util.Log
import com.google.gson.JsonObject
import kotlinx.coroutines.*

/**
 * Ejecutor de tareas recibidas del servidor PoxAI.
 * Recibe tareas via WebSocket y las ejecuta en el dispositivo.
 */
class TaskExecutor(
    private val context: Context,
    private val wsClient: WebSocketClient
) {
    companion object {
        private const val TAG = "PoxAI-Task"
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var currentTask: Job? = null
    private val socialAutomation = SocialAutomation(context, wsClient)

    /**
     * Procesa una tarea recibida del servidor
     */
    fun executeTask(taskJson: JsonObject) {
        val taskId = taskJson.get("task_id")?.asInt ?: return
        val action = taskJson.get("action")?.asString ?: return
        val params = taskJson.getAsJsonObject("params") ?: JsonObject()

        Log.d(TAG, "Ejecutando tarea #$taskId: $action")
        wsClient.sendLog("Iniciando tarea #$taskId: $action")

        currentTask = scope.launch {
            try {
                val result = when (action) {
                    // === Acciones de información ===
                    "device_info" -> getDeviceInfo()
                    "ping" -> ping()
                    "status" -> getStatus()
                    "a11y_status" -> getAccessibilityStatus()

                    // === Acciones de red ===
                    "open_url" -> openUrl(params)
                    "http_request" -> httpRequest(params)

                    // === Acciones de apps ===
                    "open_app" -> openApp(params)
                    "go_home" -> goHome()
                    "go_back" -> goBack()
                    "list_apps" -> listInstalledApps()
                    "dump_tree" -> dumpScreenTree(params)
                    "scan_buttons" -> scanButtons()
                    "scroll_down" -> scrollDown()
                    "scroll_up" -> scrollUp()

                    // === Acciones del sistema ===
                    "screenshot" -> takeScreenshot()
                    "install_apk" -> installApk(params)
                    "run_shell" -> runShellCommand(params)
                    "get_screen_text" -> getScreenText()

                    // === Acciones de redes sociales ===
                    "social_like" -> socialLike(params)
                    "social_follow" -> socialFollow(params)
                    "social_view" -> socialView(params)
                    "social_comment" -> socialComment(params)
                    "social_share" -> socialShare(params)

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
                wsClient.sendLog("Tarea #$taskId completada")
                Log.d(TAG, "Tarea #$taskId completada")

            } catch (e: CancellationException) {
                wsClient.sendTaskResult(taskId, "cancelled")
                Log.d(TAG, "Tarea #$taskId cancelada")
            } catch (e: Exception) {
                val error = e.message ?: "Error desconocido"
                wsClient.sendTaskResult(taskId, "failed", mapOf("error" to error))
                wsClient.sendLog("Tarea #$taskId falló: $error", "error")
                Log.e(TAG, "Tarea #$taskId falló: $error")
            }
        }
    }

    // ==================== INFO ====================

    private fun getDeviceInfo(): Map<String, Any> {
        return DeviceInfo.getDeviceInfo().toMutableMap<String, Any>().apply {
            put("timestamp", System.currentTimeMillis())
            put("accessibility_active", PoxAIAccessibilityService.isRunning())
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
            "accessibility_active" to PoxAIAccessibilityService.isRunning(),
            "timestamp" to System.currentTimeMillis()
        )
    }

    private fun getAccessibilityStatus(): Map<String, Any> {
        val isActive = PoxAIAccessibilityService.isRunning()
        val currentPackage = PoxAIAccessibilityService.instance?.getCurrentPackage() ?: "none"
        return mapOf(
            "accessibility_active" to isActive,
            "current_app" to currentPackage,
            "supported_platforms" to SocialAutomation.PACKAGES.keys.toList(),
            "timestamp" to System.currentTimeMillis()
        )
    }

    // ==================== RED ====================

    private suspend fun openUrl(params: JsonObject): Map<String, Any> {
        val url = params.get("url")?.asString ?: return mapOf("error" to "URL requerida")
        wsClient.sendLog("Abriendo URL: $url")
        return try {
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            delay(2000)
            mapOf("url" to url, "status" to "opened")
        } catch (e: Exception) {
            mapOf("error" to "No se pudo abrir URL: ${e.message}")
        }
    }

    private suspend fun httpRequest(params: JsonObject): Map<String, Any> {
        val url = params.get("url")?.asString ?: return mapOf("error" to "URL requerida")
        val method = params.get("method")?.asString ?: "GET"
        wsClient.sendLog("HTTP $method: $url")
        return try {
            val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            connection.requestMethod = method
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            val responseCode = connection.responseCode
            val body = try {
                connection.inputStream.bufferedReader().readText().take(4096)
            } catch (e: Exception) {
                connection.errorStream?.bufferedReader()?.readText()?.take(2048) ?: ""
            }
            connection.disconnect()
            mapOf(
                "url" to url,
                "method" to method,
                "status_code" to responseCode,
                "body" to body
            )
        } catch (e: Exception) {
            mapOf("error" to "HTTP request falló: ${e.message}")
        }
    }

    // ==================== APPS ====================

    private fun openApp(params: JsonObject): Map<String, Any> {
        val packageName = params.get("package")?.asString
            ?: params.get("package_name")?.asString
            ?: return mapOf("error" to "package requerido")

        // Mapeo de nombres comunes a paquetes
        val packages = mapOf(
            "tiktok" to "com.zhiliaoapp.musically",
            "tiktok_lite" to "com.zhiliaoapp.musically.go",
            "instagram" to "com.instagram.android",
            "instagram_lite" to "com.instagram.lite",
            "facebook" to "com.facebook.katana",
            "facebook_lite" to "com.facebook.lite",
            "twitter" to "com.twitter.android",
            "x" to "com.twitter.android",
            "youtube" to "com.google.android.youtube",
            "whatsapp" to "com.whatsapp",
            "telegram" to "org.telegram.messenger",
            "spotify" to "com.spotify.music",
            "snapchat" to "com.snapchat.android",
            "threads" to "com.instagram.barcelona",
            "kwai" to "com.kwai.video",
            "likee" to "video.like"
        )
        val resolvedPackage = packages[packageName.lowercase()] ?: packageName

        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(resolvedPackage)
            if (intent != null) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                wsClient.sendLog("App abierta: $resolvedPackage")
                mapOf("status" to "opened", "package" to resolvedPackage)
            } else {
                mapOf("error" to "App no instalada: $resolvedPackage", "status" to "not_installed")
            }
        } catch (e: Exception) {
            mapOf("error" to "No se pudo abrir: ${e.message}")
        }
    }

    private fun goHome(): Map<String, Any> {
        return try {
            val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
                addCategory(android.content.Intent.CATEGORY_HOME)
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            mapOf("status" to "home")
        } catch (e: Exception) {
            mapOf("error" to "No se pudo ir a Home: ${e.message}")
        }
    }

    private fun goBack(): Map<String, Any> {
        val service = PoxAIAccessibilityService.instance
            ?: return mapOf("error" to "AccessibilityService no activo")
        service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        return mapOf("status" to "back")
    }

    private fun listInstalledApps(): Map<String, Any> {
        val pm = context.packageManager
        val socialApps = listOf(
            "com.zhiliaoapp.musically", "com.zhiliaoapp.musically.go",
            "com.instagram.android", "com.instagram.lite",
            "com.facebook.katana", "com.facebook.lite",
            "com.twitter.android", "com.google.android.youtube", "com.whatsapp",
            "org.telegram.messenger", "com.spotify.music", "com.snapchat.android",
            "com.instagram.barcelona", "com.kwai.video", "video.like",
            "com.ss.android.ugc.trill"
        )
        val installed = socialApps.filter { pkg ->
            try { pm.getPackageInfo(pkg, 0); true } catch (e: Exception) { false }
        }.map { pkg ->
            val appInfo = pm.getApplicationInfo(pkg, 0)
            mapOf("package" to pkg, "name" to pm.getApplicationLabel(appInfo).toString())
        }
        return mapOf("apps" to installed, "count" to installed.size)
    }

    private fun dumpScreenTree(params: JsonObject): Map<String, Any> {
        val service = PoxAIAccessibilityService.instance
            ?: return mapOf("error" to "AccessibilityService no activo")
        val maxDepth = params.get("max_depth")?.asInt ?: 4
        val tree = service.dumpTree(maxDepth)
        return mapOf(
            "nodes" to tree.take(200),  // Limitar a 200 nodos
            "total" to tree.size,
            "current_app" to (service.getCurrentPackage() ?: "unknown")
        )
    }

    private fun scanButtons(): Map<String, Any> {
        val service = PoxAIAccessibilityService.instance
            ?: return mapOf("error" to "AccessibilityService no activo")
        val buttons = service.scanButtons()
        return mapOf(
            "buttons" to buttons,
            "count" to buttons.size,
            "app" to (service.getCurrentPackage() ?: "unknown")
        )
    }

    private fun scrollDown(): Map<String, Any> {
        val service = PoxAIAccessibilityService.instance
            ?: return mapOf("error" to "AccessibilityService no activo")
        val result = service.scrollDown()
        return mapOf(
            "status" to if (result) "scrolled_down" else "scroll_failed",
            "app" to (service.getCurrentPackage() ?: "unknown")
        )
    }

    private fun scrollUp(): Map<String, Any> {
        val service = PoxAIAccessibilityService.instance
            ?: return mapOf("error" to "AccessibilityService no activo")
        val result = service.scrollUp()
        return mapOf(
            "status" to if (result) "scrolled_up" else "scroll_failed",
            "app" to (service.getCurrentPackage() ?: "unknown")
        )
    }

    // ==================== SISTEMA ====================

    private fun takeScreenshot(): Map<String, Any> {
        return if (PoxAIAccessibilityService.isRunning()) {
            mapOf("status" to "pending_implementation", "message" to "Screenshot via AccessibilityService - próxima versión")
        } else {
            mapOf("status" to "error", "message" to "AccessibilityService no activo")
        }
    }

    private fun installApk(params: JsonObject): Map<String, Any> {
        val url = params.get("url")?.asString ?: return mapOf("error" to "URL del APK requerida")
        return mapOf("status" to "pending_implementation", "url" to url)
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
                "stdout" to output.take(4096),
                "stderr" to error.take(2048)
            )
        } catch (e: Exception) {
            mapOf("error" to (e.message ?: "Error ejecutando comando"))
        }
    }

    private fun getScreenText(): Map<String, Any> {
        val service = PoxAIAccessibilityService.instance
            ?: return mapOf("error" to "AccessibilityService no activo")
        val texts = service.getScreenText()
        return mapOf(
            "screen_texts" to texts.take(100), // Limitar
            "current_app" to (service.getCurrentPackage() ?: "unknown"),
            "count" to texts.size
        )
    }

    // ==================== SOCIAL ====================

    private suspend fun socialLike(params: JsonObject): Map<String, Any> {
        if (!socialAutomation.isReady()) {
            return mapOf(
                "error" to "AccessibilityService no activo. Activar en: Ajustes > Accesibilidad > PoxAI Agent",
                "status" to "needs_accessibility"
            )
        }
        val platform = params.get("platform")?.asString ?: "instagram"
        val target = params.get("target_url")?.asString ?: ""
        val quantity = params.get("quantity")?.asInt ?: 1
        return socialAutomation.executeLike(platform, target, quantity)
    }

    private suspend fun socialFollow(params: JsonObject): Map<String, Any> {
        if (!socialAutomation.isReady()) {
            return mapOf(
                "error" to "AccessibilityService no activo. Activar en: Ajustes > Accesibilidad > PoxAI Agent",
                "status" to "needs_accessibility"
            )
        }
        val platform = params.get("platform")?.asString ?: "instagram"
        val target = params.get("target_url")?.asString ?: ""
        val quantity = params.get("quantity")?.asInt ?: 1
        return socialAutomation.executeFollow(platform, target, quantity)
    }

    private suspend fun socialView(params: JsonObject): Map<String, Any> {
        if (!socialAutomation.isReady()) {
            return mapOf(
                "error" to "AccessibilityService no activo. Activar en: Ajustes > Accesibilidad > PoxAI Agent",
                "status" to "needs_accessibility"
            )
        }
        val platform = params.get("platform")?.asString ?: "instagram"
        val target = params.get("target_url")?.asString ?: ""
        val quantity = params.get("quantity")?.asInt ?: 1
        return socialAutomation.executeView(platform, target, quantity)
    }

    private suspend fun socialComment(params: JsonObject): Map<String, Any> {
        if (!socialAutomation.isReady()) {
            return mapOf(
                "error" to "AccessibilityService no activo. Activar en: Ajustes > Accesibilidad > PoxAI Agent",
                "status" to "needs_accessibility"
            )
        }
        val platform = params.get("platform")?.asString ?: "instagram"
        val target = params.get("target_url")?.asString ?: ""
        val quantity = params.get("quantity")?.asInt ?: 1
        val commentText = params.get("comment_text")?.asString ?: params.get("text")?.asString ?: ""
        return socialAutomation.executeComment(platform, target, quantity, commentText)
    }

    private suspend fun socialShare(params: JsonObject): Map<String, Any> {
        if (!socialAutomation.isReady()) {
            return mapOf(
                "error" to "AccessibilityService no activo. Activar en: Ajustes > Accesibilidad > PoxAI Agent",
                "status" to "needs_accessibility"
            )
        }
        val platform = params.get("platform")?.asString ?: "instagram"
        val target = params.get("target_url")?.asString ?: ""
        val quantity = params.get("quantity")?.asInt ?: 1
        return socialAutomation.executeShare(platform, target, quantity)
    }

    // ==================== CONTROL ====================

    private fun rebootDevice(): Map<String, Any> {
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
