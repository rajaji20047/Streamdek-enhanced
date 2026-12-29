package net.streamdek.mobile.nativeapp

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local crash reports: the last uncaught crash, kept on this device only.
 *
 * Nothing is uploaded. The report exists so the viewer can share it from Settings > Debug
 * Logs when reporting a problem, instead of the crash vanishing with the process. Secrets are
 * redacted with the same rules as the in-app log before anything touches disk.
 */
object CrashReports {
  private const val FILE_NAME = "last-crash.txt"
  private const val MAX_BYTES = 64 * 1024

  fun install(context: Context) {
    val appContext = context.applicationContext
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
      runCatching { write(appContext, thread, error) }
      previous?.uncaughtException(thread, error)
    }
  }

  private fun write(context: Context, thread: Thread, error: Throwable) {
    val stack = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
    val report = buildString {
      appendLine("StreamDek crash report")
      appendLine(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
      appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
      appendLine("Thread: ${thread.name}")
      appendLine()
      append(redactLogMessage(stack))
    }.take(MAX_BYTES)
    File(context.filesDir, FILE_NAME).writeText(report)
  }

  fun read(context: Context): String? {
    val file = File(context.filesDir, FILE_NAME)
    if (!file.exists()) return null
    return runCatching { file.readText().takeIf { it.isNotBlank() } }.getOrNull()
  }

  fun clear(context: Context) {
    runCatching { File(context.filesDir, FILE_NAME).delete() }
  }
}
