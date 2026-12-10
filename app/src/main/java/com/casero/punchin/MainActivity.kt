package com.casero.punchin

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Suppress("DEPRECATION")
class MainActivity : Activity() {
    private lateinit var list: ListView
    private lateinit var empty: TextView
    private var items: List<Pair<File, org.json.JSONObject>> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12f), dp(8f), dp(12f), dp(12f)) }
        val importBtn = Button(this).apply {
            text = "＋ Importar beat (MP3)"; textSize = 18f; isAllCaps = false; setTextColor(Color.WHITE)
            setBackgroundResource(R.drawable.btn_rec); stateListAnimator = null
            setOnClickListener { pick() }
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = "PUNCH IN"; textSize = 26f; setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD; setPadding(0, dp(6f), 0, dp(12f))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(TextView(this).apply {
            text = "v" + Updater.currentVersion(this@MainActivity).second + "  ⟳"
            textSize = 13f; setTextColor(Color.parseColor("#8A8A94")); setPadding(dp(10f), dp(10f), 0, dp(10f))
            setOnClickListener { Updater.check(this@MainActivity, manual = true) }
        })
        root.addView(head)
        root.addView(importBtn, LinearLayout.LayoutParams(-1, dp(60f)))
        root.addView(TextView(this).apply {
            text = "Desde Telegram: en el audio pulsa ⋮ → Compartir → PUNCH IN, o guárdalo en Descargas y pulsa Importar"
            textSize = 12f; setTextColor(Color.parseColor("#8A8A94")); gravity = Gravity.CENTER
            setPadding(0, dp(6f), 0, dp(10f))
        })
        empty = TextView(this).apply {
            text = "Aún no hay sesiones"; textSize = 15f; setTextColor(Color.parseColor("#8A8A94")); gravity = Gravity.CENTER
            setPadding(0, dp(40f), 0, 0)
        }
        root.addView(empty)
        list = ListView(this).apply { dividerHeight = dp(1f) }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.padForSystemBars(12f)
        list.setOnItemClickListener { _, _, pos, _ -> open(items[pos].first) }
        list.setOnItemLongClickListener { _, _, pos, _ -> sessionMenu(items[pos].first, items[pos].second); true }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        handleIntent(intent)
        Updater.check(this, manual = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun handleIntent(i: Intent?) {
        i ?: return
        val uri: Uri? = when (i.action) {
            Intent.ACTION_SEND -> (i.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri)
                ?: i.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            Intent.ACTION_VIEW -> i.data
            else -> null
        }
        if (uri != null) {
            i.action = null
            import(uri)
        }
    }

    private fun pick() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        startActivityForResult(i, 10)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 10 && resultCode == RESULT_OK) data?.data?.let { import(it) }
    }

    private fun displayName(uri: Uri): String {
        var name: String? = null
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        } catch (_: Exception) {}
        if (name == null) name = uri.lastPathSegment
        return (name ?: "Beat").substringAfterLast('/').substringBeforeLast('.').ifBlank { "Beat" }
    }

    private fun import(uri: Uri) {
        val name = displayName(uri)
        val pd = ProgressDialog(this).apply {
            setTitle("Cargando beat…"); setMessage(name)
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL); max = 100; setCancelable(false); show()
        }
        val rate = nativeSampleRate(this)
        Thread {
            try {
                val pcm = BeatDecoder.decode(this, uri, rate) { p -> runOnUiThread { pd.progress = (p * 100).toInt() } }
                val s = Session.create(filesDir, name, rate, pcm)
                runOnUiThread { pd.dismiss(); open(s.dir) }
            } catch (e: Throwable) {
                runOnUiThread {
                    pd.dismiss()
                    Toast.makeText(this, "No se pudo importar: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun open(dir: File) {
        startActivity(Intent(this, SessionActivity::class.java).putExtra("dir", dir.absolutePath))
    }

    private fun reload() {
        val dirs = Session.root(filesDir).listFiles()?.filter { it.isDirectory } ?: emptyList()
        items = dirs.mapNotNull { d -> Session.readMeta(d)?.let { d to it } }
            .sortedByDescending { it.first.lastModifiedDeep() }
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        list.adapter = Adapter()
    }

    private fun File.lastModifiedDeep(): Long = listFiles()?.maxOfOrNull { it.lastModified() } ?: lastModified()

    private fun sessionMenu(dir: File, meta: org.json.JSONObject) {
        AlertDialog.Builder(this).setTitle(meta.optString("name"))
            .setItems(arrayOf("Renombrar", "Borrar")) { _, which ->
                if (which == 0) {
                    val et = EditText(this).apply { setText(meta.optString("name")) }
                    AlertDialog.Builder(this).setTitle("Nombre").setView(et).setPositiveButton("OK") { _, _ ->
                        meta.put("name", et.text.toString())
                        File(dir, "meta.json").writeText(meta.toString()); reload()
                    }.setNegativeButton("Cancelar", null).show()
                } else {
                    AlertDialog.Builder(this).setTitle("¿Borrar la sesión?").setMessage("Se borran el beat y todas las tomas.")
                        .setPositiveButton("Borrar") { _, _ -> dir.deleteRecursively(); reload() }
                        .setNegativeButton("Cancelar", null).show()
                }
            }.show()
    }

    private inner class Adapter : BaseAdapter() {
        private val df = SimpleDateFormat("d MMM, HH:mm", Locale("es"))
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val (dir, m) = items[p]
            val box = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8f), dp(12f), dp(8f), dp(12f)) }
            box.addView(TextView(this@MainActivity).apply { text = m.optString("name"); textSize = 17f; setTextColor(Color.WHITE) })
            val rate = m.optInt("sampleRate", 48000)
            val dur = fmtTime(m.optLong("lengthFrames"), rate, false)
            val n = m.optJSONArray("tracks")?.length() ?: 0
            box.addView(TextView(this@MainActivity).apply {
                text = "$dur · $n voces · ${df.format(Date(dir.lastModifiedDeep()))}"
                textSize = 13f; setTextColor(Color.parseColor("#8A8A94"))
            })
            return box
        }
    }
}
