package com.poxai.agent.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.poxai.agent.R
import com.poxai.agent.config.Config
import com.poxai.agent.databinding.ActivityMainBinding
import com.poxai.agent.service.AppUpdater
import com.poxai.agent.service.DeviceInfo
import com.poxai.agent.service.PoxAIService

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var isServiceRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        DeviceInfo.init(this)
        loadSavedConfig()
        setupUI()
        checkPermissions()
    }

    private fun setupUI() {
        // Info del dispositivo
        binding.tvDeviceModel.text = DeviceInfo.getDeviceName()
        binding.tvAndroidVersion.text = DeviceInfo.getAndroidVersion()
        binding.tvLocalIp.text = DeviceInfo.getLocalIp()
        binding.tvBattery.text = "${DeviceInfo.getBatteryLevel()}%"

        // Botón Guardar Config
        binding.btnSaveConfig.setOnClickListener {
            saveConfig()
        }

        // Botón Conectar/Desconectar
        binding.btnToggleService.setOnClickListener {
            if (isServiceRunning) {
                stopAgent()
            } else {
                startAgent()
            }
        }

        // Botón Optimización de batería
        binding.btnBatteryOptimization.setOnClickListener {
            requestBatteryOptimization()
        }

        // Botón Buscar Actualización
        binding.btnCheckUpdate.setOnClickListener {
            checkForUpdate()
        }

        updateUI()
    }

    private fun loadSavedConfig() {
        val prefs = getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE)
        binding.etServerUrl.setText(prefs.getString(Config.KEY_SERVER_URL, Config.DEFAULT_SERVER_URL))
        binding.etApiKey.setText(prefs.getString(Config.KEY_API_KEY, ""))
        val savedDeviceId = prefs.getInt(Config.KEY_DEVICE_ID, 0)
        binding.etDeviceId.setText(if (savedDeviceId == 0) "" else savedDeviceId.toString())
        binding.switchAutoStart.isChecked = prefs.getBoolean(Config.KEY_AUTO_START, true)
    }

    private fun saveConfig() {
        val serverUrl = binding.etServerUrl.text.toString().trim()
        val apiKey = binding.etApiKey.text.toString().trim()
        val deviceId = binding.etDeviceId.text.toString().trim().toIntOrNull() ?: 0  // 0 = auto-register

        if (serverUrl.isEmpty()) {
            Toast.makeText(this, "URL del servidor requerida", Toast.LENGTH_SHORT).show()
            return
        }
        if (apiKey.isEmpty()) {
            Toast.makeText(this, "API Key requerida", Toast.LENGTH_SHORT).show()
            return
        }

        val prefs = getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            putString(Config.KEY_SERVER_URL, serverUrl)
            putString(Config.KEY_API_KEY, apiKey)
            putInt(Config.KEY_DEVICE_ID, deviceId)
            putBoolean(Config.KEY_AUTO_START, binding.switchAutoStart.isChecked)
            putBoolean(Config.KEY_IS_CONFIGURED, true)
            apply()
        }

        Toast.makeText(this, "✅ Configuración guardada", Toast.LENGTH_SHORT).show()
        addLog("Config guardada: Server=$serverUrl, Device=$deviceId")
    }

    private fun startAgent() {
        val prefs = getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(Config.KEY_IS_CONFIGURED, false)) {
            Toast.makeText(this, "⚠️ Primero guarda la configuración", Toast.LENGTH_SHORT).show()
            return
        }

        PoxAIService.start(this)
        isServiceRunning = true
        updateUI()
        addLog("🚀 Servicio iniciado")
    }

    private fun stopAgent() {
        PoxAIService.stop(this)
        isServiceRunning = false
        updateUI()
        addLog("⏹ Servicio detenido")
    }

    private fun updateUI() {
        if (isServiceRunning) {
            binding.btnToggleService.text = "⏹ DETENER AGENTE"
            binding.btnToggleService.setBackgroundColor(getColor(R.color.red))
            binding.tvStatus.text = "🟢 CONECTADO"
            binding.tvStatus.setTextColor(getColor(R.color.green))
        } else {
            binding.btnToggleService.text = "▶️ INICIAR AGENTE"
            binding.btnToggleService.setBackgroundColor(getColor(R.color.cyan))
            binding.tvStatus.text = "🔴 DESCONECTADO"
            binding.tvStatus.setTextColor(getColor(R.color.red))
        }
    }

    private fun addLog(message: String) {
        val current = binding.tvLogs.text.toString()
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())
        binding.tvLogs.text = "[$time] $message\n$current"
    }

    // === Permisos ===

    private fun checkPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    100
                )
            }
        }
    }

    private fun checkForUpdate() {
        val prefs = getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE)
        val serverUrl = prefs.getString(Config.KEY_SERVER_URL, "") ?: ""

        if (serverUrl.isEmpty()) {
            Toast.makeText(this, "⚠️ Configura el servidor primero", Toast.LENGTH_SHORT).show()
            return
        }

        binding.btnCheckUpdate.text = "⏳ Buscando..."
        binding.btnCheckUpdate.isEnabled = false
        addLog("Buscando actualizaciones...")

        val updater = AppUpdater(this)
        updater.checkForUpdate(serverUrl, object : AppUpdater.UpdateListener {
            override fun onUpdateAvailable(versionName: String, versionCode: Int) {
                runOnUiThread {
                    binding.btnCheckUpdate.text = "🔄 BUSCAR ACTUALIZACIÓN"
                    binding.btnCheckUpdate.isEnabled = true
                    addLog("✅ Nueva versión disponible: v$versionName")

                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("⚡ Actualización Disponible")
                        .setMessage("Nueva versión v$versionName disponible.\n¿Descargar e instalar?")
                        .setPositiveButton("Actualizar") { _, _ ->
                            updater.downloadAndInstall(serverUrl, object : AppUpdater.UpdateListener {
                                override fun onUpdateAvailable(v: String, c: Int) {}
                                override fun onNoUpdate() {}
                                override fun onDownloadStarted() {
                                    runOnUiThread {
                                        addLog("📥 Descargando APK v$versionName...")
                                        Toast.makeText(this@MainActivity, "📥 Descargando actualización...", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                override fun onDownloadComplete() {
                                    runOnUiThread {
                                        addLog("✅ Descarga completa, instalando...")
                                    }
                                }
                                override fun onError(message: String) {
                                    runOnUiThread {
                                        addLog("❌ Error: $message")
                                        Toast.makeText(this@MainActivity, "Error: $message", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            })
                        }
                        .setNegativeButton("Después", null)
                        .show()
                }
            }

            override fun onNoUpdate() {
                runOnUiThread {
                    binding.btnCheckUpdate.text = "🔄 BUSCAR ACTUALIZACIÓN"
                    binding.btnCheckUpdate.isEnabled = true
                    addLog("✅ Ya tienes la última versión")
                    Toast.makeText(this@MainActivity, "✅ Ya tienes la última versión", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onDownloadStarted() {}
            override fun onDownloadComplete() {}

            override fun onError(message: String) {
                runOnUiThread {
                    binding.btnCheckUpdate.text = "🔄 BUSCAR ACTUALIZACIÓN"
                    binding.btnCheckUpdate.isEnabled = true
                    addLog("❌ Error buscando: $message")
                    Toast.makeText(this@MainActivity, "Error: $message", Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    private fun requestBatteryOptimization() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } else {
                Toast.makeText(this, "✅ Ya está desactivada la optimización", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo abrir configuración de batería", Toast.LENGTH_SHORT).show()
        }
    }
}
