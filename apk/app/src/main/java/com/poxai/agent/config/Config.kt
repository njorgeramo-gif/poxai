package com.poxai.agent.config

object Config {
    // Cambiar a tu servidor real
    const val DEFAULT_SERVER_URL = "ws://tu-servidor.com:8000"

    // Intervalos
    const val HEARTBEAT_INTERVAL_MS = 30_000L      // Heartbeat cada 30 seg
    const val RECONNECT_DELAY_MS = 5_000L           // Reconectar en 5 seg
    const val MAX_RECONNECT_DELAY_MS = 60_000L      // Max 60 seg entre intentos
    const val RECONNECT_BACKOFF_MULTIPLIER = 1.5     // Multiplicador backoff

    // Notificación
    const val NOTIFICATION_ID = 1001

    // SharedPreferences
    const val PREFS_NAME = "poxai_prefs"
    const val KEY_SERVER_URL = "server_url"
    const val KEY_API_KEY = "api_key"
    const val KEY_DEVICE_ID = "device_id"
    const val KEY_DEVICE_NAME = "device_name"
    const val KEY_AUTO_START = "auto_start"
    const val KEY_IS_CONFIGURED = "is_configured"
}
