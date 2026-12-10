package com.casero.punchin

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Mira en 500world.es si hay una versión nueva y ofrece descargarla. */
object Updater {
    const val PAGE = "https://github.com/500destroyer/punch-in/releases/latest"
    private const val INFO = "https://raw.githubusercontent.com/500destroyer/punch-in/main/web/punchin/version.json"

    fun currentVersion(a: Activity): Pair<Long, String> {
        val pi = a.packageManager.getPackageInfo(a.packageName, 0)
        return pi.longVersionCode to (pi.versionName ?: "")
    }

    fun check(a: Activity, manual: Boolean) {
        Thread {
            try {
                val c = URL(INFO + "?t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
                c.connectTimeout = 5000; c.readTimeout = 5000
                c.setRequestProperty("Cache-Control", "no-cache")
                val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val code = o.getLong("versionCode")
                val name = o.optString("versionName")
                val apk = o.optString("apk", PAGE)
                val notes = o.optString("notas")
                val (mine, mineName) = currentVersion(a)
                a.runOnUiThread {
                    if (a.isFinishing) return@runOnUiThread
                    if (code > mine) {
                        AlertDialog.Builder(a).setTitle("Nueva versión $name")
                            .setMessage((if (notes.isNotBlank()) "$notes\n\n" else "") + "Tienes la $mineName. Se descarga el APK y luego lo abres para instalar encima (no se pierden tus sesiones).")
                            .setPositiveButton("Descargar") { _, _ -> a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(apk))) }
                            .setNegativeButton("Luego", null).show()
                    } else if (manual) {
                        android.widget.Toast.makeText(a, "Tienes la última versión ($mineName)", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                if (manual) a.runOnUiThread {
                    android.widget.Toast.makeText(a, "No se pudo comprobar: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }
}
