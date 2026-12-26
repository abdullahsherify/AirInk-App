package com.abdullahsherify.airink

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-app updates from GitHub Releases of abdullahsherify/AirInk-App.
 * Single-flight: one check/download at a time, visible progress,
 * old downloads cleaned before a new one starts.
 */
object Updater {
    private const val RELEASES_LATEST =
        "https://api.github.com/repos/abdullahsherify/AirInk-App/releases/latest"
    private val busy = AtomicBoolean(false)
    private val io = Executors.newSingleThreadExecutor()

    data class ReleaseInfo(val version: String, val apkUrl: String, val notes: String)

    fun check(activity: Activity, silentIfCurrent: Boolean) {
        if (!busy.compareAndSet(false, true)) {
            if (!silentIfCurrent) toast(activity, "في تحديث شغال دلوقتي")
            return
        }
        io.execute {
            try {
                val info = fetchLatest()
                activity.runOnUiThread {
                    busy.set(false)
                    if (info == null) {
                        if (!silentIfCurrent) toast(activity, "مش قادر أوصل لصفحة التحديثات دلوقتي")
                    } else if (isNewer(info.version, BuildConfig.VERSION_NAME)) {
                        showUpdateDialog(activity, info)
                    } else if (!silentIfCurrent) {
                        toast(activity, "انت على أحدث نسخة ${BuildConfig.VERSION_NAME}")
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    busy.set(false)
                    if (!silentIfCurrent) toast(activity, "مش قادر أتحقق من التحديثات دلوقتي")
                }
            }
        }
    }

    private fun fetchLatest(): ReleaseInfo? {
        val conn = (URL(RELEASES_LATEST).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "AirInk-Android")
        }
        if (conn.responseCode != 200) return null
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(body)
        val tag = json.optString("tag_name").removePrefix("v").trim()
        val assets = json.optJSONArray("assets") ?: return null
        var apkUrl: String? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                apkUrl = a.optString("browser_download_url")
                break
            }
        }
        if (tag.isEmpty() || apkUrl.isNullOrEmpty()) return null
        return ReleaseInfo(tag, apkUrl, json.optString("body"))
    }

    internal fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val a = parts(candidate)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun showUpdateDialog(activity: Activity, info: ReleaseInfo) {
        if (activity.isFinishing || activity.isDestroyed) return
        AlertDialog.Builder(activity)
            .setTitle("في تحديث جديد ${info.version}")
            .setMessage("نسختك الحالية ${BuildConfig.VERSION_NAME}. ننزل التحديث ونثبته؟")
            .setPositiveButton("نزّل وثبّت") { _, _ -> downloadAndInstall(activity, info) }
            .setNegativeButton("بعدين", null)
            .show()
    }

    private fun downloadAndInstall(activity: Activity, info: ReleaseInfo) {
        if (!busy.compareAndSet(false, true)) return
        val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // clean old downloads
        val target = File(dir, "AirInk-${info.version}.apk")

        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = false
        }
        val label = TextView(activity).apply { text = "بينزّل التحديث..." }
        val container = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(56, 32, 56, 16)
            addView(label)
            addView(progress)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("تحديث AirInk ${info.version}")
            .setView(container)
            .setCancelable(false)
            .create()
        dialog.show()

        io.execute {
            var ok = false
            try {
                val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "AirInk-Android")
                }
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            done += read
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                activity.runOnUiThread {
                                    progress.progress = pct
                                    label.text = "بينزّل التحديث... $pct%"
                                }
                            }
                        }
                    }
                }
                ok = target.length() > 0
            } catch (_: Exception) {
                ok = false
            }
            activity.runOnUiThread {
                busy.set(false)
                dialog.dismiss()
                if (ok) install(activity, target)
                else toast(activity, "التحديث منزلش، جرّب تاني")
            }
        }
    }

    private fun install(activity: Activity, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            toast(activity, "اسمح بتثبيت التطبيقات من AirInk وبعدين دوس تحديث تاني")
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
            )
            return
        }
        val uri = FileProvider.getUriForFile(
            activity, "${activity.packageName}.fileprovider", apk
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }

    private fun toast(activity: Activity, msg: String) {
        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
    }
}
