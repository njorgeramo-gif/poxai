package com.poxai.agent.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.poxai.agent.config.Config
import com.poxai.agent.service.PoxAIService

/**
 * Auto-inicia el servicio PoxAI cuando el teléfono se enciende
 */
class BootReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "PoxAI-Boot"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {

            val prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE)
            val autoStart = prefs.getBoolean(Config.KEY_AUTO_START, true)
            val isConfigured = prefs.getBoolean(Config.KEY_IS_CONFIGURED, false)

            if (autoStart && isConfigured) {
                Log.d(TAG, "📱 Boot detectado - Iniciando PoxAI Service")
                PoxAIService.start(context)
            } else {
                Log.d(TAG, "📱 Boot detectado - Auto-start desactivado o no configurado")
            }
        }
    }
}
