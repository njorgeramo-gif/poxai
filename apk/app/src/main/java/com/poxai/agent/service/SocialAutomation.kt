package com.poxai.agent.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.delay

/**
 * Motor de automatización de redes sociales.
 * Usa el AccessibilityService para interactuar con las apps.
 */
class SocialAutomation(
    private val context: Context,
    private val wsClient: WebSocketClient
) {
    companion object {
        private const val TAG = "PoxAI-Social"

        // Paquetes de las apps
        val PACKAGES = mapOf(
            "instagram" to "com.instagram.android",
            "tiktok" to "com.zhiliaoapp.musically",
            "youtube" to "com.google.android.youtube",
            "facebook" to "com.facebook.katana",
            "twitter" to "com.twitter.android",
            "x" to "com.twitter.android",
            "spotify" to "com.spotify.music",
            "threads" to "com.instagram.barcelona"
        )

        // IDs de vistas conocidos por plataforma
        object Instagram {
            const val LIKE_BUTTON = "com.instagram.android:id/row_feed_button_like"
            const val COMMENT_BUTTON = "com.instagram.android:id/row_feed_button_comment"
            const val SHARE_BUTTON = "com.instagram.android:id/row_feed_button_share"
            const val FOLLOW_BUTTON = "com.instagram.android:id/profile_header_follow_button"
            const val COMMENT_INPUT = "com.instagram.android:id/layout_comment_thread_edittext"
            const val POST_BUTTON = "com.instagram.android:id/layout_comment_thread_post_button_click_area"
            const val SEARCH_TAB = "com.instagram.android:id/search_tab"
            const val SEARCH_EDIT = "com.instagram.android:id/action_bar_search_edit_text"
        }

        object TikTok {
            const val LIKE_BUTTON = "com.zhiliaoapp.musically:id/cf5"
            const val COMMENT_BUTTON = "com.zhiliaoapp.musically:id/cf7"
            const val SHARE_BUTTON = "com.zhiliaoapp.musically:id/cf9"
            const val FOLLOW_BUTTON = "com.zhiliaoapp.musically:id/follow_button"
        }

        object YouTube {
            const val LIKE_BUTTON = "com.google.android.youtube:id/like_button"
            const val DISLIKE_BUTTON = "com.google.android.youtube:id/dislike_button"
            const val SUBSCRIBE_BUTTON = "com.google.android.youtube:id/subscribe_button"
            const val COMMENT_BUTTON = "com.google.android.youtube:id/comment_entry_point"
        }
    }

    private val a11y get() = PoxAIAccessibilityService.instance

    /**
     * Verifica si el AccessibilityService está activo
     */
    fun isReady(): Boolean {
        return PoxAIAccessibilityService.isRunning()
    }

    /**
     * Abre una app por su nombre de plataforma
     */
    private fun openApp(platform: String): Boolean {
        val packageName = PACKAGES[platform.lowercase()] ?: return false
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            } else {
                wsClient.sendLog("App no instalada: $packageName", "error")
                false
            }
        } catch (e: Exception) {
            wsClient.sendLog("Error abriendo $platform: ${e.message}", "error")
            false
        }
    }

    /**
     * Abre una URL en la app correspondiente
     */
    private fun openUrl(url: String): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            wsClient.sendLog("Error abriendo URL: ${e.message}", "error")
            false
        }
    }

    /**
     * Espera a que la app correcta esté en pantalla
     */
    private suspend fun waitForApp(platform: String, timeoutMs: Long = 15000): Boolean {
        val packageName = PACKAGES[platform.lowercase()] ?: return false
        val startTime = System.currentTimeMillis()
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            if (a11y?.getCurrentPackage() == packageName) return true
            delay(500)
        }
        return false
    }

    // ==================== ACCIONES SOCIALES ====================

    /**
     * Dar Like en una publicación
     */
    suspend fun executeLike(platform: String, targetUrl: String, quantity: Int): Map<String, Any> {
        val service = a11y ?: return mapOf("error" to "AccessibilityService no activo", "status" to "error")
        var completed = 0

        wsClient.sendLog("Like en $platform - objetivo: $quantity")

        if (targetUrl.isNotEmpty()) {
            // Abrir URL directa del post
            if (!openUrl(targetUrl)) {
                return mapOf("error" to "No se pudo abrir URL", "status" to "error")
            }
            delay(3000)

            if (!waitForApp(platform)) {
                return mapOf("error" to "App $platform no se abrió", "status" to "error")
            }
            delay(2000)

            // Buscar botón de like por contentDescription (más confiable que IDs)
            val liked = when (platform.lowercase()) {
                "instagram" -> {
                    // Instagram: primero buscar por ID (más preciso), luego por desc
                    val likeNode = service.findNodeById(Instagram.LIKE_BUTTON)
                    if (likeNode != null) {
                        wsClient.sendLog("Like: encontrado por ID, clickando...")
                        service.clickNode(likeNode)
                    } else {
                        wsClient.sendLog("Like: buscando por desc...")
                        service.clickDesc("Me gusta", "Like", "Dar me gusta")
                    }
                }
                "tiktok" -> {
                    service.findNodeById(TikTok.LIKE_BUTTON)?.let { service.clickNode(it) } ?:
                    service.clickDesc("like", "Me gusta", "me gusta")
                }
                "facebook" -> {
                    service.clickDesc("Me gusta", "Like", "Recomendar") ||
                    service.clickText("Me gusta") || service.clickText("Like")
                }
                "youtube" -> {
                    service.findNodeById(YouTube.LIKE_BUTTON)?.let { service.clickNode(it) } ?:
                    (service.clickDesc("like this video", "Me gusta", "Like"))
                }
                else -> service.clickDesc("Me gusta", "Like") || service.clickText("Me gusta") || service.clickText("Like")
            }

            if (liked) {
                completed = 1
                wsClient.sendLog("Like completado en $platform")
            } else {
                wsClient.sendLog("No se encontró botón de like", "warn")
            }
        } else {
            // Sin URL: scroll en feed y dar like a posts
            openApp(platform)
            delay(3000)
            if (!waitForApp(platform)) {
                return mapOf("error" to "App $platform no se abrió", "status" to "error")
            }
            delay(2000)

            for (i in 1..quantity) {
                wsClient.sendLog("Like $i/$quantity en feed de $platform")

                val liked = when (platform.lowercase()) {
                    "instagram" -> {
                        val likeNode = service.findNodeById(Instagram.LIKE_BUTTON)
                        if (likeNode != null) {
                            service.clickNode(likeNode)
                        } else {
                            service.clickDesc("Me gusta", "Like", "Dar me gusta")
                        }
                    }
                    "tiktok" -> {
                        service.findNodeById(TikTok.LIKE_BUTTON)?.let { service.clickNode(it) } ?:
                        service.clickDesc("like", "Me gusta")
                    }
                    "facebook" -> {
                        service.clickDesc("Me gusta", "Like", "Recomendar") ||
                        service.clickText("Me gusta") || service.clickText("Like")
                    }
                    else -> service.clickDesc("Me gusta", "Like") || service.clickText("Me gusta")
                }

                if (liked) {
                    completed++
                    delay((1500..3000).random().toLong()) // Delay humano
                }

                // Scroll al siguiente post
                service.scrollDown()
                delay((2000..4000).random().toLong()) // Delay humano
            }
        }

        return mapOf(
            "action" to "like",
            "platform" to platform,
            "target" to targetUrl,
            "quantity_requested" to quantity,
            "quantity_completed" to completed,
            "status" to if (completed > 0) "completed" else "failed"
        )
    }

    /**
     * Seguir un perfil
     */
    suspend fun executeFollow(platform: String, targetUrl: String, quantity: Int): Map<String, Any> {
        val service = a11y ?: return mapOf("error" to "AccessibilityService no activo", "status" to "error")
        var completed = 0

        wsClient.sendLog("Follow en $platform - objetivo: $quantity")

        if (targetUrl.isNotEmpty()) {
            if (!openUrl(targetUrl)) {
                return mapOf("error" to "No se pudo abrir URL", "status" to "error")
            }
            delay(3000)

            if (!waitForApp(platform)) {
                return mapOf("error" to "App $platform no se abrió", "status" to "error")
            }
            delay(2000)

            val followed = when (platform.lowercase()) {
                "instagram" -> {
                    service.clickDesc("Seguir", "Follow") ||
                    service.clickText("Seguir") || service.clickText("Follow")
                }
                "tiktok" -> {
                    service.clickDesc("Seguir", "Follow") ||
                    service.clickText("Seguir") || service.clickText("Follow")
                }
                "facebook" -> {
                    service.clickDesc("Seguir", "Follow", "Agregar amigo", "Add Friend") ||
                    service.clickText("Seguir") || service.clickText("Agregar amigo")
                }
                "youtube" -> {
                    service.clickDesc("Suscribirse", "Subscribe", "Subscribirse") ||
                    service.clickText("Suscribirse") || service.clickText("Subscribe")
                }
                else -> service.clickDesc("Seguir", "Follow") || service.clickText("Seguir")
            }

            if (followed) {
                completed = 1
                wsClient.sendLog("Follow completado en $platform")
            }
        }

        return mapOf(
            "action" to "follow",
            "platform" to platform,
            "target" to targetUrl,
            "quantity_requested" to quantity,
            "quantity_completed" to completed,
            "status" to if (completed > 0) "completed" else "failed"
        )
    }

    /**
     * Ver un video/contenido (view)
     */
    suspend fun executeView(platform: String, targetUrl: String, quantity: Int): Map<String, Any> {
        val service = a11y ?: return mapOf("error" to "AccessibilityService no activo", "status" to "error")
        var completed = 0

        wsClient.sendLog("View en $platform - objetivo: $quantity")

        if (targetUrl.isNotEmpty()) {
            // Abrir URL y dejar que el video reproduzca
            if (!openUrl(targetUrl)) {
                return mapOf("error" to "No se pudo abrir URL", "status" to "error")
            }
            delay(3000)

            if (!waitForApp(platform)) {
                return mapOf("error" to "App $platform no se abrió", "status" to "error")
            }

            // Esperar tiempo de visualización (simular ver el video)
            val viewTime = when (platform.lowercase()) {
                "tiktok" -> (8000..20000).random().toLong()  // 8-20 seg para TikTok
                "youtube" -> (15000..45000).random().toLong() // 15-45 seg para YouTube
                else -> (5000..15000).random().toLong()
            }

            wsClient.sendLog("Viendo contenido por ${viewTime/1000}s...")
            delay(viewTime)
            completed = 1
            wsClient.sendLog("View completado en $platform")

        } else {
            // Sin URL: scroll en feed viendo contenido
            openApp(platform)
            delay(3000)
            if (!waitForApp(platform)) {
                return mapOf("error" to "App $platform no se abrió", "status" to "error")
            }
            delay(2000)

            for (i in 1..quantity) {
                wsClient.sendLog("View $i/$quantity en $platform")

                val viewTime = (5000..15000).random().toLong()
                delay(viewTime)
                completed++

                service.scrollDown()
                delay((1000..2000).random().toLong())
            }
        }

        return mapOf(
            "action" to "view",
            "platform" to platform,
            "target" to targetUrl,
            "quantity_requested" to quantity,
            "quantity_completed" to completed,
            "status" to if (completed > 0) "completed" else "failed"
        )
    }

    /**
     * Comentar en un post
     */
    suspend fun executeComment(platform: String, targetUrl: String, quantity: Int, commentText: String): Map<String, Any> {
        val service = a11y ?: return mapOf("error" to "AccessibilityService no activo", "status" to "error")
        var completed = 0

        if (commentText.isBlank()) {
            return mapOf("error" to "Texto de comentario vacío", "status" to "error")
        }

        wsClient.sendLog("Comment en $platform: \"$commentText\"")

        if (targetUrl.isNotEmpty()) {
            if (!openUrl(targetUrl)) {
                return mapOf("error" to "No se pudo abrir URL", "status" to "error")
            }
            delay(3000)

            if (!waitForApp(platform)) {
                return mapOf("error" to "App $platform no se abrió", "status" to "error")
            }
            delay(2000)

            val commented = when (platform.lowercase()) {
                "instagram" -> {
                    // Click en botón de comentarios
                    val commentBtn = service.findNodeById(Instagram.COMMENT_BUTTON)
                    if (commentBtn != null) {
                        service.clickNode(commentBtn)
                        delay(2000)
                        // Buscar campo de texto
                        val input = service.findNodeById(Instagram.COMMENT_INPUT)
                        if (input != null) {
                            service.clickNode(input)
                            delay(500)
                            service.typeText(commentText)
                            delay(500)
                            // Click en publicar
                            val postBtn = service.findNodeById(Instagram.POST_BUTTON)
                            if (postBtn != null) {
                                service.clickNode(postBtn)
                                true
                            } else {
                                service.clickText("Publicar") || service.clickText("Post")
                            }
                        } else false
                    } else {
                        service.clickText("Comentar") || service.clickText("Comment")
                    }
                }
                else -> {
                    // Genérico: buscar campo de comentario
                    val clicked = service.clickText("Comentar") ||
                                  service.clickText("Comment") ||
                                  service.clickText("Agregar un comentario") ||
                                  service.clickText("Add a comment")
                    if (clicked) {
                        delay(1500)
                        service.typeText(commentText)
                        delay(500)
                        service.clickText("Publicar") || service.clickText("Post") || service.clickText("Send")
                    } else false
                }
            }

            if (commented) {
                completed = 1
                wsClient.sendLog("Comentario publicado en $platform")
            }
        }

        return mapOf(
            "action" to "comment",
            "platform" to platform,
            "target" to targetUrl,
            "comment_text" to commentText,
            "quantity_requested" to quantity,
            "quantity_completed" to completed,
            "status" to if (completed > 0) "completed" else "failed"
        )
    }

    /**
     * Compartir un post
     */
    suspend fun executeShare(platform: String, targetUrl: String, quantity: Int): Map<String, Any> {
        val service = a11y ?: return mapOf("error" to "AccessibilityService no activo", "status" to "error")
        var completed = 0

        wsClient.sendLog("Share en $platform")

        if (targetUrl.isNotEmpty()) {
            if (!openUrl(targetUrl)) {
                return mapOf("error" to "No se pudo abrir URL", "status" to "error")
            }
            delay(3000)

            if (!waitForApp(platform)) {
                return mapOf("error" to "App $platform no se abrió", "status" to "error")
            }
            delay(2000)

            val shared = when (platform.lowercase()) {
                "instagram" -> {
                    val shareBtn = service.findNodeById(Instagram.SHARE_BUTTON)
                    if (shareBtn != null) {
                        service.clickNode(shareBtn)
                    } else {
                        service.clickText("Compartir") || service.clickText("Share")
                    }
                }
                "tiktok" -> {
                    val shareBtn = service.findNodeById(TikTok.SHARE_BUTTON)
                    if (shareBtn != null) {
                        service.clickNode(shareBtn)
                    } else {
                        service.clickText("Compartir") || service.clickText("Share")
                    }
                }
                else -> service.clickText("Compartir") || service.clickText("Share")
            }

            if (shared) {
                completed = 1
                delay(1000)
                // Cerrar menú de compartir
                service.pressBack()
                wsClient.sendLog("Share completado en $platform")
            }
        }

        return mapOf(
            "action" to "share",
            "platform" to platform,
            "target" to targetUrl,
            "quantity_requested" to quantity,
            "quantity_completed" to completed,
            "status" to if (completed > 0) "completed" else "failed"
        )
    }
}
