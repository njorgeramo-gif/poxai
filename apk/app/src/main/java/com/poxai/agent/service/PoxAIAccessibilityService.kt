package com.poxai.agent.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.*

/**
 * Servicio de Accesibilidad de PoxAI.
 * Permite interactuar con apps de redes sociales automáticamente.
 */
class PoxAIAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "PoxAI-A11y"

        // Singleton para acceder desde TaskExecutor
        var instance: PoxAIAccessibilityService? = null
            private set

        fun isRunning(): Boolean = instance != null
    }

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this

        serviceInfo = serviceInfo?.apply {
            eventTypes = AccessibilityEvent.TYPES_ALL_MASK
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_REQUEST_ENHANCED_WEB_ACCESSIBILITY
            notificationTimeout = 100
        } ?: AccessibilityServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPES_ALL_MASK
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            notificationTimeout = 100
        }

        Log.d(TAG, "AccessibilityService conectado")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Podemos monitorear eventos si es necesario
    }

    override fun onInterrupt() {
        Log.d(TAG, "AccessibilityService interrumpido")
    }

    override fun onDestroy() {
        instance = null
        scope.cancel()
        super.onDestroy()
        Log.d(TAG, "AccessibilityService destruido")
    }

    // ==================== ACCIONES PRINCIPALES ====================

    /**
     * Busca un nodo por texto visible — dos pasadas: exact primero, luego contains
     */
    fun findNodeByText(text: String, exact: Boolean = false): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val nodes = root.findAccessibilityNodeInfosByText(text) ?: return null

        // Primera pasada: match exacto
        val exactMatch = nodes.firstOrNull { node ->
            node.text?.toString()?.equals(text, ignoreCase = true) == true ||
            node.contentDescription?.toString()?.equals(text, ignoreCase = true) == true
        }
        if (exactMatch != null) return exactMatch

        if (exact) return null

        // Segunda pasada: contains
        return nodes.firstOrNull { node ->
            node.text?.toString()?.contains(text, ignoreCase = true) == true ||
            node.contentDescription?.toString()?.contains(text, ignoreCase = true) == true
        }
    }

    /**
     * Busca un nodo por contentDescription (más confiable que texto para botones)
     */
    fun findNodeByDesc(vararg descriptions: String): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        for (desc in descriptions) {
            val nodes = root.findAccessibilityNodeInfosByText(desc)
            val match = nodes?.firstOrNull { node ->
                node.contentDescription?.toString()?.contains(desc, ignoreCase = true) == true
            }
            if (match != null) return match
        }
        return null
    }

    /**
     * Click en nodo encontrado por contentDescription
     */
    fun clickDesc(vararg descriptions: String): Boolean {
        val node = findNodeByDesc(*descriptions) ?: return false
        return clickNode(node)
    }

    /**
     * Volcar el árbol de nodos visible (para debug remoto)
     */
    fun dumpTree(maxDepth: Int = 6): List<Map<String, Any?>> {
        val result = mutableListOf<Map<String, Any?>>()
        val root = rootInActiveWindow ?: return result
        dumpNode(root, 0, maxDepth, result)
        return result
    }

    private fun dumpNode(node: AccessibilityNodeInfo, depth: Int, maxDepth: Int, result: MutableList<Map<String, Any?>>) {
        if (depth > maxDepth) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        result.add(mapOf(
            "d" to depth,
            "cls" to (node.className?.toString()?.substringAfterLast('.') ?: ""),
            "txt" to node.text?.toString(),
            "desc" to node.contentDescription?.toString(),
            "id" to node.viewIdResourceName,
            "click" to node.isClickable,
            "bounds" to "${rect.left},${rect.top},${rect.right},${rect.bottom}"
        ))
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { dumpNode(it, depth + 1, maxDepth, result) }
        }
    }

    /**
     * Escanear solo botones clickeables y nodos con desc/text (resultado pequeño para toast)
     */
    fun scanButtons(): List<Map<String, String?>> {
        val result = mutableListOf<Map<String, String?>>()
        val root = rootInActiveWindow ?: return result
        scanButtonNodes(root, result)
        return result.take(50) // Max 50 botones
    }

    private fun scanButtonNodes(node: AccessibilityNodeInfo, result: MutableList<Map<String, String?>>) {
        val desc = node.contentDescription?.toString()
        val txt = node.text?.toString()
        val id = node.viewIdResourceName

        // Solo agregar si es clickable O tiene desc/text relevante
        if (node.isClickable || !desc.isNullOrEmpty()) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            result.add(mapOf(
                "desc" to desc,
                "txt" to txt?.take(30),
                "id" to id,
                "click" to node.isClickable.toString(),
                "b" to "${rect.centerX()},${rect.centerY()}"
            ))
        }

        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { scanButtonNodes(it, result) }
        }
    }

    /**
     * Busca un nodo por su View ID (ej: "com.instagram.android:id/like_button")
     */
    fun findNodeById(viewId: String): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val nodes = root.findAccessibilityNodeInfosByViewId(viewId)
        return nodes?.firstOrNull()
    }

    /**
     * Hace clic en un nodo
     */
    fun clickNode(node: AccessibilityNodeInfo): Boolean {
        val desc = node.contentDescription?.toString() ?: node.viewIdResourceName ?: "unknown"
        // Intentar clic directo
        if (node.isClickable) {
            Log.d(TAG, "clickNode: clic directo en '$desc'")
            return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        // Si no es clickable, buscar padre clickable
        var parent = node.parent
        var depth = 0
        while (parent != null && depth < 5) {
            if (parent.isClickable) {
                Log.d(TAG, "clickNode: clic en padre clickable (depth=$depth) de '$desc'")
                return parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            parent = parent.parent
            depth++
        }
        // Si nada es clickable, hacer tap por coordenadas
        val rect = Rect()
        node.getBoundsInScreen(rect)
        Log.d(TAG, "clickNode: tapAt(${rect.centerX()},${rect.centerY()}) para '$desc'")
        return tapAt(rect.centerX().toFloat(), rect.centerY().toFloat())
    }

    /**
     * Hace clic en un texto visible
     */
    fun clickText(text: String): Boolean {
        val node = findNodeByText(text) ?: return false
        return clickNode(node)
    }

    /**
     * Tap en coordenadas específicas con variación random (evita que Android ignore toques repetidos)
     */
    fun tapAt(x: Float, y: Float, duration: Long = 50, randomize: Boolean = true): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false

        val rx = if (randomize) x + (-15..15).random() else x
        val ry = if (randomize) y + (-15..15).random() else y

        val path = Path().apply { moveTo(rx, ry) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()

        val result = CompletableDeferred<Boolean>()
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { result.complete(true) }
            override fun onCancelled(gestureDescription: GestureDescription?) { result.complete(false) }
        }

        val dispatched = dispatchGesture(gesture, callback, null)
        return dispatched
    }

    /**
     * Swipe (deslizar) en la pantalla con variación random
     */
    fun swipe(startX: Float, startY: Float, endX: Float, endY: Float, duration: Long = 500): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false

        val rx = (-15..15).random()
        val ry = (-15..15).random()

        val path = Path().apply {
            moveTo(startX + rx, startY + ry)
            lineTo(endX + rx, endY + ry)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()

        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {}
            override fun onCancelled(gestureDescription: GestureDescription?) {}
        }

        return dispatchGesture(gesture, callback, null)
    }

    /**
     * Scroll hacia abajo
     */
    fun scrollDown(): Boolean {
        val displayMetrics = resources.displayMetrics
        val screenHeight = displayMetrics.heightPixels.toFloat()
        val screenWidth = displayMetrics.widthPixels.toFloat()
        return swipe(
            screenWidth / 2, screenHeight * 0.7f,
            screenWidth / 2, screenHeight * 0.3f,
            500
        )
    }

    /**
     * Scroll hacia arriba
     */
    fun scrollUp(): Boolean {
        val displayMetrics = resources.displayMetrics
        val screenHeight = displayMetrics.heightPixels.toFloat()
        val screenWidth = displayMetrics.widthPixels.toFloat()
        return swipe(
            screenWidth / 2, screenHeight * 0.3f,
            screenWidth / 2, screenHeight * 0.7f,
            500
        )
    }

    /**
     * Escribir texto en un campo de texto enfocado
     */
    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val focusedNode = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return focusedNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /**
     * Presionar botón Back
     */
    fun pressBack(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    /**
     * Presionar botón Home
     */
    fun pressHome(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_HOME)
    }

    /**
     * Abrir notificaciones
     */
    fun openNotifications(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    }

    /**
     * Abrir recientes
     */
    fun openRecents(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_RECENTS)
    }

    /**
     * Obtener todo el texto visible en pantalla
     */
    fun getScreenText(): List<String> {
        val texts = mutableListOf<String>()
        val root = rootInActiveWindow ?: return texts
        collectTexts(root, texts)
        return texts
    }

    private fun collectTexts(node: AccessibilityNodeInfo, texts: MutableList<String>) {
        node.text?.toString()?.let { if (it.isNotBlank()) texts.add(it) }
        node.contentDescription?.toString()?.let { if (it.isNotBlank()) texts.add("desc:$it") }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collectTexts(it, texts) }
        }
    }

    /**
     * Obtener el paquete de la app actual en pantalla
     */
    fun getCurrentPackage(): String? {
        return rootInActiveWindow?.packageName?.toString()
    }

    /**
     * Esperar a que un texto aparezca en pantalla
     */
    suspend fun waitForText(text: String, timeoutMs: Long = 10000, checkIntervalMs: Long = 500): Boolean {
        val startTime = System.currentTimeMillis()
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            if (findNodeByText(text) != null) return true
            delay(checkIntervalMs)
        }
        return false
    }

    /**
     * Esperar a que un ID aparezca en pantalla
     */
    suspend fun waitForId(viewId: String, timeoutMs: Long = 10000, checkIntervalMs: Long = 500): Boolean {
        val startTime = System.currentTimeMillis()
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            if (findNodeById(viewId) != null) return true
            delay(checkIntervalMs)
        }
        return false
    }
}
