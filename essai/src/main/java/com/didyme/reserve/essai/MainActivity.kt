package com.didyme.reserve.essai

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.didyme.reserve.client.Reserve
import com.didyme.reserve.client.ReserveFs
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

/**
 * Essai de prêt : emprunte à Réserve une voix (sherpa-onnx) puis Gemma 4 (LiteRT-LM), comme le
 * feront Verbatim et Touche, et dit ce qui marche. Aucun réseau : tout vient de Réserve.
 */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var report: TextView
    private lateinit var buttons: LinearLayout
    private val hooked = HashSet<String>()
    @Volatile private var busy = false

    private val voice = listOf("piper-fr", "espeak-ng-data")
    private val gemma = listOf("gemma-4-e2b-litert")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        report = TextView(this).apply { textSize = 13f; setTextIsSelectable(true); typeface = android.graphics.Typeface.MONOSPACE }
        buttons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            addView(TextView(context).apply { text = "Essai de prêt"; textSize = 26f; setTypeface(typeface, android.graphics.Typeface.BOLD) })
            addView(TextView(context).apply {
                text = "Vérifie qu'une app peut emprunter les modèles de Réserve et les faire tourner, comme le feront Verbatim et Touche. Cette app n'a pas accès au réseau."
                textSize = 14f; setPadding(0, dp(4), 0, dp(12))
            })
            addView(buttons)
            status = TextView(context).apply { textSize = 15f; setPadding(0, dp(10), 0, 0) }
            addView(status)
            addView(report, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
        val scroll = ScrollView(this).apply { addView(root) }
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars()); v.setPadding(i.left, i.top, i.right, i.bottom); insets
        }
        setContentView(scroll)
        log("Appareil : ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${Build.SUPPORTED_ABIS.first()} · essai ${packageManager.getPackageInfo(packageName, 0).versionName}")
        if (stepFile.exists()) {
            log("\n⚠ L'essai précédent s'est arrêté net pendant : ${stepFile.readText()}")
            log("Journal d'Android :\n" + androidLog())
            stepFile.delete()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshButtons()
    }

    private fun refreshButtons() {
        buttons.removeAllViews()
        if (!Reserve.available(this)) {
            buttons.addView(note("Réserve n'est pas installée (ou pas signée avec la même clé)."))
            return
        }
        val installed = Reserve.installed(this)
        fun section(title: String, ids: List<String>, size: String, vararg actions: Pair<String, () -> Unit>) {
            buttons.addView(TextView(this).apply { text = title; textSize = 17f; setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, dp(10), 0, dp(4)) })
            if (ids.all { it in installed }) actions.forEach { (label, run) -> buttons.addView(button(label) { if (!busy) Thread { busy = true; try { run() } finally { busy = false } }.start() }) }
            else buttons.addView(button("Installer avec Réserve ($size)") {
                @Suppress("DEPRECATION")
                startActivityForResult(Reserve.requestIntent(ids, "Pour vérifier que le prêt marche sur ce téléphone"), 1)
            })
        }
        section("Voix française (sherpa-onnx)", voice, "81 Mo", "Faire parler la voix" to ::testVoice)
        section("Gemma 4 E2B (LiteRT-LM)", gemma, "2,59 Go", "Essayer sur le GPU" to { testGemma(true) }, "Essayer sur le CPU" to { testGemma(false) })
        buttons.addView(button("Ajouter le journal d'Android au rapport") { Thread { log("\nJournal d'Android :\n" + androidLog()) }.start() })
        buttons.addView(button("Copier le rapport") {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Essai de prêt", report.text))
        })
    }

    private fun note(s: String) = TextView(this).apply { text = s; textSize = 14f }
    private fun button(label: String, onClick: () -> Unit) = Button(this).apply { text = label; isAllCaps = false; setOnClickListener { onClick() } }

    private fun log(s: String) = main.post { report.append(s + "\n") }

    // --- Diagnostic ------------------------------------------------------------------------------

    /** L'étape en cours, notée sur disque : si l'app est tuée net (plantage natif), on la retrouve. */
    private val stepFile by lazy { File(noBackupFilesDir, "etape.txt") }
    private lateinit var status: TextView
    private var stepName: String? = null
    private var stepStart = 0L
    private val ticker = object : Runnable {
        override fun run() {
            val n = stepName ?: run { status.text = ""; return }
            status.text = "$n… ${(System.nanoTime() - stepStart) / 1_000_000_000} s"
            main.postDelayed(this, 1000)
        }
    }

    private fun step(name: String?) {
        if (name == null) stepFile.delete() else stepFile.writeText(name)
        main.post {
            stepName = name; stepStart = System.nanoTime()
            main.removeCallbacks(ticker); ticker.run()
        }
    }

    /** Les lignes utiles du journal d'Android de cette app (LiteRT, plantages, couche de prêt). */
    private fun androidLog(): String = try {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time", "-t", "2000"))
        val keep = Regex("litert|tflite|LiteRt|libc|DEBUG|AndroidRuntime|ReserveFs|OpenCL|gpu|GPU|Fatal|signal|abort|F/|E/", RegexOption.IGNORE_CASE)
        p.inputStream.bufferedReader().readLines().filter { keep.containsMatchIn(it) }.takeLast(60).joinToString("\n") { "  " + it.take(220) }
    } catch (e: Exception) { "  (journal illisible : $e)" }

    private fun hook(vararg libs: String) {
        for (lib in libs) if (hooked.add(lib)) {
            System.loadLibrary(lib.removePrefix("lib").removeSuffix(".so"))
            log("  couche branchée sur $lib : ${ReserveFs.hook(lib)} appels")
        }
    }

    private fun testVoice() {
        log("\n— Voix française")
        try {
            val t0 = System.nanoTime()
            step("prêt de la voix")
            val dir = Reserve.lend(this, "piper-fr", "Essai de prêt")
            val data = Reserve.lend(this, "espeak-ng-data", "Essai de prêt")
            log("  prêt : ${ms(t0)} ms")
            step("branchement de la couche (voix)")
            hook("libonnxruntime.so", "libsherpa-onnx-jni.so")
            step("chargement de la voix")
            val vits = OfflineTtsVitsModelConfig().apply {
                model = "$dir/fr_FR-siwis-medium.onnx"; tokens = "$dir/tokens.txt"; dataDir = "$data/espeak-ng-data"
            }
            val tts = OfflineTts(null, OfflineTtsConfig().apply { model = OfflineTtsModelConfig().apply { this.vits = vits; numThreads = 4 } })
            val t1 = System.nanoTime()
            step("synthèse")
            val a = tts.generate("Bonjour ! Cette voix est rangée dans Réserve, et prêtée à une autre application.", 0, 1f)
            val secs = a.samples.size.toFloat() / a.sampleRate
            log("  ✓ ${"%.1f".format(secs)} s de voix synthétisées en ${ms(t1)} ms (fichiers ouverts : ${ReserveFs.opened.get()})")
            tts.release()
            step(null)
            play(a.samples, a.sampleRate)
        } catch (e: Throwable) {
            step(null)
            log("  ✗ ÉCHEC : $e")
        }
    }

    private fun testGemma(gpu: Boolean) {
        log("\n— Gemma 4 E2B · ${if (gpu) "GPU" else "CPU"}")
        try {
            val t0 = System.nanoTime()
            val unit = if (gpu) "GPU" else "CPU"
            step("prêt de Gemma")
            val dir = Reserve.lend(this, "gemma-4-e2b-litert", "Essai de prêt")
            log("  prêt : ${ms(t0)} ms")
            step("branchement de la couche (Gemma)")
            hook("libLiteRt.so", "liblitertlm_jni.so") // LiteRT-LM 0.20 : poids externes lus par libLiteRt.so
            step("chargement de Gemma sur le $unit (la 1re fois sur le GPU, compilation : peut être long)")
            val cache = File(noBackupFilesDir, "litertlm-cache").apply { mkdirs() }
            val t1 = System.nanoTime()
            val engine = Engine(EngineConfig(
                modelPath = "$dir/gemma-4-E2B-it.litertlm",
                backend = if (gpu) Backend.GPU() else Backend.CPU(threadCount = 4),
                maxNumTokens = 2048,
                cacheDir = cache.path,
            ))
            engine.initialize()
            log("  moteur prêt en ${ms(t1)} ms (fichiers ouverts : ${ReserveFs.opened.get()})")
            val t2 = System.nanoTime()
            step("réponse de Gemma sur le $unit")
            val reply = engine.createConversation().use { it.sendMessage("En une phrase : à quoi sert un dictaphone ?").toString().trim() }
            log("  ✓ réponse en ${ms(t2)} ms : « $reply »")
            engine.close()
            val c = cache.listFiles()?.sumOf { it.length() } ?: 0
            log("  cache de calcul de cette app : ${c / 1_000_000} Mo")
            step(null)
        } catch (e: Throwable) {
            step(null)
            log("  ✗ ÉCHEC : ${e.message?.lines()?.take(3)?.joinToString(" ") ?: e}")
        }
    }

    private fun ms(t: Long) = (System.nanoTime() - t) / 1_000_000

    private fun play(samples: FloatArray, rate: Int) {
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(samples.size * 4)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
        track.play()
        Thread.sleep((samples.size * 1000L / rate) + 300)
        track.release()
    }
}
