package com.poxai.agent.service

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.google.gson.JsonObject
import okhttp3.*
import java.io.File
import java.io.IOException

class AppUpdater(private val context: Context) {

    companion object {
        private const val TAG = "AppUpdater"
    }

    interface UpdateListener {
        fun onUpdateAvailable(versionName: String, versionCode: Int)
        fun onNoUpdate()
        fun onDownloadStarted()
        fun onDownloadComplete()
        fun onError(message: String)
    }

    fun checkForUpdate(serverUrl: String, listener: UpdateListener) {
        // Convertir ws:// o wss:// a http:// o https://
        val httpUrl = serverUrl
            .replace("wss://", "https://")
            .replace("ws://", "http://")
            .trimEnd('/')

        val url = "$httpUrl/api/apk/version"
        Log.d(TAG, "Checking for update at: $url")

        val client = OkHttpClient()
        val request = Request.Builder().url(url).build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e(TAG, "Error checking update: ${e.message}")
                listener.onError("Error de conexión: ${e.message}")
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    if (!response.isSuccessful) {
                        listener.onError("Error del servidor: ${response.code}")
                        return
                    }

                    val body = response.body?.string() ?: return
                    val json = Gson().fromJson(body, JsonObject::class.java)
                    val remoteVersionCode = json.get("version_code")?.asInt ?: 1
                    val remoteVersionName = json.get("version_name")?.asString ?: "1.0.0"

                    val currentVersionCode = getCurrentVersionCode()
                    Log.d(TAG, "Current: $currentVersionCode, Remote: $remoteVersionCode")

                    if (remoteVersionCode > currentVersionCode) {
                        listener.onUpdateAvailable(remoteVersionName, remoteVersionCode)
                    } else {
                        listener.onNoUpdate()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error parsing update response: ${e.message}")
                    listener.onError("Error: ${e.message}")
                }
            }
        })
    }

    fun downloadAndInstall(serverUrl: String, listener: UpdateListener) {
        val httpUrl = serverUrl
            .replace("wss://", "https://")
            .replace("ws://", "http://")
            .trimEnd('/')

        val downloadUrl = "$httpUrl/api/apk/download"
        Log.d(TAG, "Downloading APK from: $downloadUrl")

        listener.onDownloadStarted()

        val request = DownloadManager.Request(Uri.parse(downloadUrl))
            .setTitle("PoxAI Agent - Actualización")
            .setDescription("Descargando nueva versión...")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "PoxAI-Agent-update.apk")
            .setMimeType("application/vnd.android.package-archive")

        val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

        // Eliminar APK anterior si existe
        val oldFile = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "PoxAI-Agent-update.apk"
        )
        if (oldFile.exists()) oldFile.delete()

        val downloadId = downloadManager.enqueue(request)

        // Registrar receiver para cuando termine la descarga
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
                if (id == downloadId) {
                    listener.onDownloadComplete()
                    installApk(ctx)
                    try {
                        context.unregisterReceiver(this)
                    } catch (_: Exception) {}
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(
                receiver,
                IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                Context.RECEIVER_EXPORTED
            )
        } else {
            context.registerReceiver(
                receiver,
                IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
            )
        }
    }

    private fun installApk(context: Context) {
        val file = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "PoxAI-Agent-update.apk"
        )

        if (!file.exists()) {
            Log.e(TAG, "APK file not found")
            return
        }

        val intent = Intent(Intent.ACTION_VIEW)
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } else {
            Uri.fromFile(file)
        }

        intent.setDataAndType(uri, "application/vnd.android.package-archive")
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
        context.startActivity(intent)
    }

    private fun getCurrentVersionCode(): Int {
        return try {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pInfo.versionCode
            }
        } catch (e: Exception) {
            1
        }
    }
}
