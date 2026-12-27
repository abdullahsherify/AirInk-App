package com.abdullahsherify.airink

import android.app.Application
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

class AirInkApp : Application() {
    override fun onCreate() {
        super.onCreate()
        try { installCrashHandler() } catch (_: Throwable) { }
    }

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val dir = getExternalFilesDir(null) ?: filesDir
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                File(dir, "airink-crash.log").writeText(
                    "${System.currentTimeMillis()} thread=${thread.name}\n$sw"
                )
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
