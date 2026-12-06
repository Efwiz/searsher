package com.efwiz.searsher.diagnostics

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Lightweight, private diagnostic log.
 * It stores device/app state and tracker metrics only; camera frames are never recorded.
 */
object DiagnosticLog {
    private const val TAG = "SearsherDiagnostics"
    private const val MAX_LOG_BYTES = 1_500_000L
    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Searsher-Diagnostics").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var logFile: File? = null
    @Volatile private var backupFile: File? = null

    fun initialize(context: Context) {
        if (logFile != null) return
        synchronized(this) {
            if (logFile != null) return
            val directory = File(context.applicationContext.filesDir, "diagnostics")
            if (!directory.exists() && !directory.mkdirs()) {
                Log.e(TAG, "Cannot create diagnostic directory")
                return
            }
            logFile = File(directory, "searsher-diagnostic.log")
            backupFile = File(directory, "searsher-diagnostic.previous.log")
        }
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
        }.getOrDefault("unknown")
        record("SESSION_START version=$version manufacturer=${Build.MANUFACTURER} model=${Build.MODEL} sdk=${Build.VERSION.SDK_INT} abi=${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}")
    }

    fun record(message: String) {
        val target = logFile ?: return
        val safeMessage = message.replace('\n', ' ').replace('\r', ' ').take(3000)
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val line = "[$timestamp] $safeMessage\n"
        runCatching {
            io.execute {
                runCatching {
                    if (target.length() > MAX_LOG_BYTES) {
                        val backup = backupFile
                        if (backup != null) {
                            if (backup.exists()) backup.delete()
                            target.renameTo(backup)
                        }
                    }
                    target.appendText(line, Charsets.UTF_8)
                }.onFailure { Log.e(TAG, "Could not write diagnostic log", it) }
            }
        }.onFailure { Log.e(TAG, "Could not queue diagnostic entry", it) }
    }

    fun recordError(where: String, error: Throwable) {
        val stack = error.stackTraceToString().take(7000)
        record("ERROR where=$where type=${error.javaClass.simpleName} message=${error.message ?: "none"} stack=$stack")
    }

    fun share(context: Context) {
        val appContext = context.applicationContext
        Thread({
            try {
                io.submit { }.get(5, TimeUnit.SECONDS)
                val source = logFile ?: throw IllegalStateException("Diagnostic log is not initialized")
                val previous = backupFile
                val exportDirectory = File(appContext.cacheDir, "diagnostics")
                if (!exportDirectory.exists() && !exportDirectory.mkdirs()) {
                    throw IllegalStateException("Cannot create export directory")
                }
                val time = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val export = File(exportDirectory, "Searsher-diagnostics-$time.txt")
                export.bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.appendLine("Searsher diagnostic export")
                    writer.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                    writer.appendLine("Android API: ${Build.VERSION.SDK_INT}")
                    writer.appendLine("Generated: ${Date()}")
                    writer.appendLine("Privacy: no camera photos or video frames are stored in this log.")
                    writer.appendLine()
                    if (previous?.exists() == true) {
                        writer.appendLine("=== Previous log segment ===")
                        previous.forEachLine(Charsets.UTF_8) { writer.appendLine(it) }
                    }
                    writer.appendLine("=== Current log segment ===")
                    source.forEachLine(Charsets.UTF_8) { writer.appendLine(it) }
                }
                val uri: Uri = FileProvider.getUriForFile(
                    appContext,
                    "${appContext.packageName}.diagnostics.fileprovider",
                    export
                )
                mainHandler.post {
                    try {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Searsher diagnostic log")
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newUri(appContext.contentResolver, "Searsher log", uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        val chooser = Intent.createChooser(send, "Отправить диагностический лог")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        appContext.startActivity(chooser)
                        record("DIAGNOSTIC_EXPORT shared")
                    } catch (error: Throwable) {
                        recordError("diagnostic_share_intent", error)
                    }
                }
            } catch (error: Throwable) {
                recordError("diagnostic_export", error)
                mainHandler.post {
                    android.widget.Toast.makeText(
                        appContext,
                        "Не удалось создать лог: ${error.message ?: "ошибка"}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }, "Searsher-Log-Export").start()
    }
}
