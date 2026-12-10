package com.casero.punchin

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.io.BufferedOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

@Suppress("DEPRECATION")
class SessionActivity : Activity(), AudioEngine.Listener {
    private lateinit var s: Session
    private lateinit var engine: AudioEngine
    private lateinit var wave: WaveformView
    private lateinit var timeText: TextView
    private lateinit var titleText: TextView
    private lateinit var infoText: TextView
    private lateinit var meter: ProgressBar
    private lateinit var playBtn: Button
    private lateinit var recBtn: Button
    private lateinit var tracksBox: LinearLayout
    private lateinit var micSpinner: Spinner
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private var inputs: List<AudioDeviceInfo?> = listOf(null)
    private val prefs by lazy { getSharedPreferences("prefs", Context.MODE_PRIVATE) }

    private val ticker = object : Runnable {
        override fun run() {
            updateTime()
            meter.progress = (engine.inputLevel * 100).toInt()
            ui.postDelayed(this, 50)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val path = intent.getStringExtra("dir") ?: run { finish(); return }
        s = try { Session.load(File(path)) } catch (e: Exception) {
            Toast.makeText(this, "No se pudo abrir la sesión: ${e.message}", Toast.LENGTH_LONG).show(); finish(); return
        }
        title = s.name
        engine = AudioEngine(s)
        engine.listener = this
        engine.manualOffsetMs = prefs.getInt("latencyMs", 0)
        buildUi()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        (getSystemService(AUDIO_SERVICE) as AudioManager).registerAudioDeviceCallback(deviceCb, ui)
    }

    // ---------------- UI ----------------

    private fun btn(text: String, rec: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 18f
        setTextColor(Color.WHITE)
        isAllCaps = false
        setBackgroundResource(if (rec) R.drawable.btn_rec else R.drawable.btn)
        setOnClickListener { onClick() }
        stateListAnimator = null
    }

    private fun lp(w: Int, h: Int, weight: Float = 0f, m: Int = 3) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(m.toFloat()), dp(m.toFloat()), dp(m.toFloat()), dp(m.toFloat())) }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(Button(this).apply {
            text = "‹"; textSize = 26f; setTextColor(Color.WHITE); setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        titleText = TextView(this).apply {
            text = s.name; textSize = 18f; setTextColor(Color.WHITE); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        header.addView(titleText, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Button(this).apply {
            text = "⚙"; textSize = 22f; setTextColor(Color.WHITE); setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { v ->
                android.widget.PopupMenu(this@SessionActivity, v).apply {
                    menu.add(0, 1, 0, "Ajustes de grabación")
                    menu.add(0, 2, 0, "Renombrar sesión")
                    setOnMenuItemClickListener { onOptionsItemSelected(it) }
                }.show()
            }
        }, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        root.addView(header)
        timeText = TextView(this).apply {
            textSize = 30f; typeface = Typeface.MONOSPACE; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        }
        infoText = TextView(this).apply { textSize = 13f; setTextColor(Color.parseColor("#8A8A94")); gravity = Gravity.CENTER }
        root.addView(timeText, lp(-1, -2, m = 0))
        root.addView(infoText, lp(-1, -2, m = 0))

        wave = WaveformView(this).apply {
            session = s; engine = this@SessionActivity.engine
            onSeek = { f -> seek(f) }
            setBackgroundColor(Color.parseColor("#121216"))
        }
        root.addView(wave, lp(-1, 0, 1f))

        meter = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        root.addView(meter, lp(-1, dp(6f), m = 0))

        val transport = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bh = dp(58f)
        transport.addView(btn("⏮") { seek(0) }, lp(0, bh, 1f))
        transport.addView(btn("−") { wave.zoom /= 2 }, lp(0, bh, 0.8f))
        transport.addView(btn("+") { wave.zoom *= 2 }, lp(0, bh, 0.8f))
        playBtn = btn("▶") { togglePlay() }
        transport.addView(playBtn, lp(0, bh, 1.3f))
        recBtn = btn("● REC", rec = true) { recPressed() }
        transport.addView(recBtn, lp(0, bh, 1.8f))
        transport.addView(btn("↶") { undo() }, lp(0, bh, 1f))
        root.addView(transport, lp(-1, -2, m = 0))

        tracksBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(tracksBox) }
        root.addView(scroll, lp(-1, (resources.displayMetrics.heightPixels * 0.27f).toInt(), m = 0))

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bottom.addView(btn("+ Voz") { addTrack() }.apply { textSize = 15f }, lp(0, dp(48f), 1f))
        micSpinner = Spinner(this)
        bottom.addView(micSpinner, lp(0, dp(48f), 1.6f))
        bottom.addView(btn("⬆ MP3") { export() }.apply { textSize = 15f }, lp(0, dp(48f), 1.2f))
        root.addView(bottom, lp(-1, -2, m = 0))

        setContentView(root)
        root.padForSystemBars(8f)
        refreshTracks()
        refreshInputs()
        updateButtons()
        updateTime()
    }

    private fun refreshTracks() {
        tracksBox.removeAllViews()
        // fila del beat
        tracksBox.addView(row("Beat", null, s.beatVolume) { v -> s.beatVolume = v })
        for (t in s.tracks) tracksBox.addView(row(t.name, t, t.volume) { v -> t.volume = v })
        wave.invalidate()
    }

    private fun row(name: String, t: Track?, vol: Float, onVol: (Float) -> Unit): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2f), 0, dp(2f))
        }
        if (t != null) {
            r.addView(RadioButton(this).apply {
                isChecked = t.id == s.armedId
                setOnClickListener { if (!engine.recording) { s.armedId = t.id; s.saveMeta() }; refreshTracks() }
            }, lp(-2, -2, m = 0))
        } else r.addView(View(this), lp(dp(40f), 1, m = 0))
        r.addView(TextView(this).apply {
            text = name; textSize = 15f
            setTextColor(if (t == null) Color.parseColor("#5AA9FF") else Color.parseColor("#FFB547"))
            if (t != null) setOnClickListener { renameTrack(t) }
        }, lp(dp(70f), -2, m = 2))
        if (t != null) {
            r.addView(Button(this).apply {
                text = "M"; textSize = 13f; isAllCaps = false
                setTextColor(if (t.muted) Color.BLACK else Color.WHITE)
                setBackgroundColor(if (t.muted) Color.parseColor("#FFB547") else Color.parseColor("#2C2C33"))
                setOnClickListener { t.muted = !t.muted; s.saveMeta(); refreshTracks() }
            }, lp(dp(40f), dp(36f), m = 2))
        }
        r.addView(SeekBar(this).apply {
            max = 150; progress = (vol * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) onVol(p / 100f) }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) { s.saveMeta() }
            })
        }, lp(0, -2, 1f, m = 2))
        if (t != null) {
            r.addView(Button(this).apply {
                text = "✕"; textSize = 13f
                setTextColor(Color.parseColor("#8A8A94")); setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener { deleteTrack(t) }
            }, lp(dp(40f), dp(36f), m = 0))
        }
        return r
    }

    private fun updateButtons() {
        playBtn.text = if (engine.playing) "■" else "▶"
        recBtn.text = when {
            engine.recording -> "■ PUNCH OUT"
            engine.playing -> "● PUNCH IN"
            else -> "● REC"
        }
        recBtn.textSize = if (engine.recording || engine.playing) 14f else 18f
        val armed = s.armed?.name ?: "-"
        infoText.text = when {
            engine.recording -> "Grabando en $armed"
            else -> "Pista armada: $armed · ${inputName()}"
        }
    }

    private fun updateTime() {
        timeText.text = "${fmtTime(engine.position().toLong(), s.sampleRate)} / ${fmtTime(s.lengthFrames.toLong(), s.sampleRate, false)}"
        timeText.setTextColor(if (engine.recording) Color.parseColor("#FF3B47") else Color.WHITE)
    }

    // ---------------- transporte ----------------

    private fun seek(f: Int) {
        val frame = f.coerceIn(0, s.lengthFrames)
        if (engine.playing) {
            if (engine.recording) return
            engine.stop(); engine.cursor = frame; engine.play(frame)
        } else engine.cursor = frame
        wave.invalidate(); updateTime()
    }

    private fun togglePlay() {
        if (engine.playing) engine.stop() else engine.play(engine.cursor)
        afterTransport()
    }

    private fun recPressed() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return
        }
        val t = s.armed ?: run { Toast.makeText(this, "Añade una pista de voz", Toast.LENGTH_SHORT).show(); return }
        try {
            when {
                engine.recording -> engine.stopRecording()
                engine.playing -> engine.startRecording(t, engine.position())
                else -> {
                    val punch = engine.cursor
                    val pre = prefs.getInt("prerollSec", 2) * s.sampleRate
                    engine.play(maxOf(0, punch - pre))
                    engine.startRecording(t, punch)
                }
            }
        } catch (e: Exception) {
            engine.stop()
            Toast.makeText(this, "Error de audio: ${e.message}", Toast.LENGTH_LONG).show()
        }
        afterTransport()
    }

    private fun afterTransport() {
        if (!engine.recording) meter.progress = 0
        updateButtons(); updateTime(); wave.invalidate()
        ui.removeCallbacks(ticker)
        if (engine.playing) ui.post(ticker)
    }

    override fun onPlaybackEnded() {
        engine.stop()
        engine.cursor = s.lengthFrames
        afterTransport()
    }

    override fun onTakeCommitted(t: Track, from: Int, to: Int) {
        saveTrackAsync(t)
        wave.invalidate()
        Toast.makeText(this, "Toma guardada (${fmtTime((to - from).toLong(), s.sampleRate)}) · ${engine.lastOffsetInfo}", Toast.LENGTH_SHORT).show()
    }

    private fun saveTrackAsync(t: Track) {
        val copy = t.data.copyOf()
        val file = File(s.dir, "track_${t.id}.pcm")
        io.execute { Pcm.write(file, copy) }
    }

    private fun undo() {
        if (engine.recording) return
        val take = engine.undo()
        if (take == null) { Toast.makeText(this, "Nada que deshacer", Toast.LENGTH_SHORT).show(); return }
        s.tracks.firstOrNull { it.id == take.trackId }?.let { saveTrackAsync(it) }
        wave.invalidate()
        Toast.makeText(this, "Toma deshecha", Toast.LENGTH_SHORT).show()
    }

    // ---------------- pistas ----------------

    private fun addTrack() {
        if (engine.playing) engine.stop()
        if (s.tracks.size >= Session.MAX_TRACKS) { Toast.makeText(this, "Máximo ${Session.MAX_TRACKS} voces", Toast.LENGTH_SHORT).show(); return }
        s.addTrack()
        afterTransport(); refreshTracks()
    }

    private fun deleteTrack(t: Track) {
        AlertDialog.Builder(this).setTitle("¿Borrar ${t.name}?")
            .setPositiveButton("Borrar") { _, _ ->
                if (engine.playing) engine.stop()
                s.removeTrack(t); afterTransport(); refreshTracks()
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun renameTrack(t: Track) {
        val et = EditText(this).apply { setText(t.name); setSelection(text.length) }
        AlertDialog.Builder(this).setTitle("Nombre de la pista").setView(et)
            .setPositiveButton("OK") { _, _ -> t.name = et.text.toString().ifBlank { t.name }; s.saveMeta(); refreshTracks(); updateButtons() }
            .setNegativeButton("Cancelar", null).show()
    }

    // ---------------- entradas ----------------

    private val deviceCb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = refreshInputs()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = refreshInputs()
    }

    private fun devName(d: AudioDeviceInfo?): String = when (d?.type) {
        null -> "Mic: automático"
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Mic del móvil" + if (d.address.isNullOrBlank()) "" else " (${d.address})"
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB: ${d.productName}"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Auriculares cable"
        else -> d.productName.toString()
    }

    private fun inputName() = devName(engine.inputDevice)

    private fun refreshInputs() {
        if (!::micSpinner.isInitialized) return
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        val ok = setOf(AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_WIRED_HEADSET)
        val devs = am.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.type in ok }
        // un solo "mic del móvil" (algunos móviles listan 2-3 micros internos)
        val list = ArrayList<AudioDeviceInfo?>()
        list.add(null)
        devs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC && (it.address == "bottom" || it.address.isNullOrBlank()) }
            ?.let { list.add(it) } ?: devs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }?.let { list.add(it) }
        devs.filter { it.type != AudioDeviceInfo.TYPE_BUILTIN_MIC }.forEach { list.add(it) }
        inputs = list
        val names = list.map { devName(it) }
        micSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        val cur = engine.inputDevice
        val idx = list.indexOfFirst { it?.id == cur?.id }.let { if (it < 0) 0 else it }
        if (idx == 0) engine.inputDevice = null
        micSpinner.setSelection(idx)
        micSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                engine.inputDevice = inputs.getOrNull(pos); updateButtons()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        updateButtons()
    }

    // ---------------- exportar ----------------

    private fun export() {
        if (engine.playing) { engine.stop(); afterTransport() }
        val pd = ProgressDialog(this).apply {
            setTitle("Exportando MP3…"); setProgressStyle(ProgressDialog.STYLE_HORIZONTAL); max = 100
            setCancelable(false); show()
        }
        val safe = s.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifBlank { "idea" }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        val fileName = "$safe $stamp.mp3"
        Thread {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/PunchIn")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("No se pudo crear el archivo")
                val chunk = 1152 * 4
                val buf = ShortArray(chunk * 2)
                val out = ByteArray(Mp3Encoder.outSize(chunk))
                val enc = Mp3Encoder(s.sampleRate, 160, 7)
                contentResolver.openOutputStream(uri)!!.use { raw ->
                    val os = BufferedOutputStream(raw, 1 shl 16)
                    var pos = 0
                    var lastPct = -1
                    while (pos < s.lengthFrames) {
                        val n = minOf(chunk, s.lengthFrames - pos)
                        s.mix(pos, n, buf)
                        val w = enc.encode(buf, n, out)
                        os.write(out, 0, w)
                        pos += n
                        val pct = (pos.toLong() * 100 / s.lengthFrames).toInt()
                        if (pct != lastPct) { lastPct = pct; ui.post { pd.progress = pct } }
                    }
                    val w = enc.flush(out)
                    os.write(out, 0, w)
                    os.flush()
                }
                enc.close()
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                ui.post {
                    pd.dismiss()
                    AlertDialog.Builder(this).setTitle("MP3 listo")
                        .setMessage("Guardado en Música/PunchIn/$fileName")
                        .setPositiveButton("Compartir") { _, _ ->
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "audio/mpeg"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(Intent.createChooser(send, "Enviar MP3"))
                        }
                        .setNegativeButton("Cerrar", null).show()
                }
            } catch (e: Throwable) {
                ui.post { pd.dismiss(); Toast.makeText(this, "Error al exportar: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    // ---------------- menú / ajustes ----------------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "Ajustes de grabación")
        menu.add(0, 2, 0, "Renombrar sesión")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            1 -> settings()
            2 -> {
                val et = EditText(this).apply { setText(s.name); setSelection(text.length) }
                AlertDialog.Builder(this).setTitle("Nombre de la sesión").setView(et)
                    .setPositiveButton("OK") { _, _ -> s.name = et.text.toString().ifBlank { s.name }; title = s.name; titleText.text = s.name; s.saveMeta() }
                    .setNegativeButton("Cancelar", null).show()
            }
        }
        return true
    }

    private fun settings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20f), dp(10f), dp(20f), 0) }
        val preOpts = intArrayOf(0, 1, 2, 4)
        val preLabel = TextView(this).apply { textSize = 15f }
        val preBar = SeekBar(this).apply { max = 3; progress = preOpts.indexOf(prefs.getInt("prerollSec", 2)).coerceAtLeast(0) }
        fun upPre() { preLabel.text = "Pre-roll antes del punch: ${preOpts[preBar.progress]} s" }
        upPre()
        preBar.setOnSeekBarChangeListener(simpleSeek { upPre() })
        val latLabel = TextView(this).apply { textSize = 15f }
        val latBar = SeekBar(this).apply { max = 400; progress = engine.manualOffsetMs + 200 }
        fun upLat() { latLabel.text = "Ajuste fino de sincronía: ${latBar.progress - 200} ms" }
        upLat()
        latBar.setOnSeekBarChangeListener(simpleSeek { upLat() })
        val help = TextView(this).apply {
            textSize = 12f; setTextColor(Color.parseColor("#8A8A94"))
            text = "La sincronía se calcula sola. Solo si notas la voz un poco tarde respecto al beat, baja el valor (negativo); si la notas adelantada, súbelo."
        }
        box.addView(preLabel); box.addView(preBar); box.addView(View(this), ViewGroup.LayoutParams(1, dp(14f)))
        box.addView(latLabel); box.addView(latBar); box.addView(help)
        AlertDialog.Builder(this).setTitle("Ajustes de grabación").setView(box)
            .setPositiveButton("OK") { _, _ ->
                engine.manualOffsetMs = latBar.progress - 200
                prefs.edit().putInt("prerollSec", preOpts[preBar.progress]).putInt("latencyMs", engine.manualOffsetMs).apply()
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun simpleSeek(f: () -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar, p: Int, u: Boolean) = f()
        override fun onStartTrackingTouch(sb: SeekBar) {}
        override fun onStopTrackingTouch(sb: SeekBar) {}
    }

    // ---------------- ciclo de vida ----------------

    override fun onPause() {
        super.onPause()
        if (::engine.isInitialized) { engine.stop(); afterTransport() }
        if (::s.isInitialized) s.saveMeta()
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacksAndMessages(null)
        (getSystemService(AUDIO_SERVICE) as AudioManager).unregisterAudioDeviceCallback(deviceCb)
        if (::engine.isInitialized) engine.release()
        io.shutdown()
    }
}
