package com.didyme.reserve.ui

import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import com.didyme.reserve.Reserve
import com.didyme.reserve.catalog.ModelSpec
import com.didyme.reserve.catalog.langName
import com.didyme.reserve.store.Phase

/** Un modèle : d'où il vient, son empreinte, quelles apps s'en servent ; installer ou supprimer. */
class ModelActivity : Screen() {
    private lateinit var model: ModelSpec
    private lateinit var body: LinearLayout
    private val main = Handler(Looper.getMainLooper())
    private var pending = false
    private var verifying: String? = null
    private val listener = { if (!pending) { pending = true; main.postDelayed({ pending = false; refresh() }, 250) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = Reserve.model(this, intent.getStringExtra(EXTRA_ID) ?: "") ?: run { finish(); return }
        body = vertical()
        setScreen(vertical(appBar("", null, true), scroll(body)))
    }

    override fun onResume() {
        super.onResume()
        if (!::body.isInitialized) return
        Reserve.downloads(this).addListener(listener)
        refresh()
    }

    override fun onPause() {
        if (::body.isInitialized) Reserve.downloads(this).removeListener(listener)
        super.onPause()
    }

    private fun kind() = when (model.kind) {
        "llm" -> "Modèle de langage"
        "asr" -> if (model.id.startsWith("kroko")) "Dictée en direct" else "Transcription"
        "mt" -> "Traduction"
        "tts" -> "Voix"
        else -> "Données de prononciation"
    }

    private fun refresh() {
        val store = Reserve.store(this)
        val installed = store.isInstalled(model.id)
        val job = Reserve.downloads(this).job(model.id)
        body.removeAllViews()

        val langs = if (model.languages.size > 2) "${model.languages.size} langues" else model.languages.joinToString(" → ") { langName(it) }
        body.addView(vertical(
            text(model.title, 26f, p.ink, true),
            text("${kind()} · $langs", 13.5f, p.muted).apply { setPadding(0, dp(2), 0, 0) },
        ).apply { setPadding(dp(20), dp(2), dp(20), dp(12)) })

        // Fiche.
        val kv = card().apply { setPadding(dp(16), dp(4), dp(16), dp(4)) }
        fun line(k: String, v: String, color: Int = p.ink) {
            if (kv.childCount > 0) kv.addView(android.view.View(this).apply { setBackgroundColor(p.line); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1) })
            kv.addView(horizontal(text(k, 14f, p.muted), space(weight = 1f), text(v, 13f, color).apply {
                typeface = android.graphics.Typeface.MONOSPACE; gravity = Gravity.END
            }).apply { setPadding(0, dp(10), 0, dp(10)) })
        }
        line("Taille", Format.size(model.sizeBytes))
        line("Fichiers", model.files.size.toString())
        line("Source", model.source)
        if (installed) {
            val sha = model.files.maxBy { it.size }.sha256
            line("Empreinte", when (verifying) {
                null -> "SHA-256 ${sha.take(6)}…${sha.takeLast(2)} ✓"
                "…" -> "vérification…"
                else -> verifying!!
            }, if (verifying == null || verifying == "…") p.acc else p.risk)
            line("Installé le", Format.date(store.installedAt(model.id)))
        }
        body.addView(kv)

        // Qui s'en sert.
        body.addView(groupHeader("Utilisé par"))
        val uses = store.uses().filter { it.model == model.id }.let { u -> val live = Reserve.installedApps(this, u.map { it.app }.toSet()); u.filter { it.app in live } }.sortedByDescending { it.lastUsed }.also { u -> Reserve.learnLabels(this, u.map { it.app }) }
        if (uses.isEmpty()) {
            body.addView(text("Aucune app ne l'a encore emprunté.", 14f, p.muted).apply { setPadding(dp(20), dp(4), dp(20), dp(4)) })
        } else uses.forEach { u ->
            val name = Reserve.appName(u.app)
            body.addView(horizontal(badge(u.app, 30).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = 0 }, vertical(
                text(if (u.purpose.isNotEmpty()) "$name · ${u.purpose}" else name, 15f, p.ink, true),
                text("Dernier usage ${Format.whenUsed(u.lastUsed)}", 12.5f, p.muted),
            ).apply { setPadding(dp(12), 0, 0, 0) }).apply { setPadding(dp(20), dp(8), dp(20), dp(8)) })
        }
        body.addView(text(
            if (model.kind == "llm") "Les apps lisent ce fichier directement, sans copie. Chacune garde son propre cache de calcul (jusqu'à 800 Mo pour Gemma)."
            else "Les apps lisent ces fichiers directement, sans copie.", 12.5f, p.muted,
        ).apply { setPadding(dp(20), dp(12), dp(20), dp(8)) })

        // Actions.
        body.addView(space(weight = 1f))
        val actions = horizontal().apply { setPadding(dp(14), dp(8), dp(14), dp(14)) }
        fun add(v: android.view.View) = actions.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        when {
            installed -> {
                add(button("Supprimer", Kind.DANGER) { confirmDelete() })
                add(button("Vérifier à nouveau") { verify() })
            }
            job != null -> {
                body.addView(vertical(
                    text(if (job.phase == Phase.FAILED) "Échec : ${job.error}" else "${phaseLabel(job)} · ${Format.size(job.done)} sur ${Format.size(model.sizeBytes)}", 13.5f, if (job.phase == Phase.FAILED) p.risk else p.muted),
                    Bar(this, p.line, p.acc).apply { fraction = job.done.toFloat() / model.sizeBytes; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(8) } },
                ).apply { setPadding(dp(20), dp(8), dp(20), dp(4)) })
                add(button("Annuler") { Reserve.downloads(this).cancel(model.id) })
                if (job.phase == Phase.FAILED) add(button("Réessayer", Kind.PRIMARY) { Reserve.downloads(this).retry(model.id) })
            }
            else -> add(button("Installer · ${Format.size(model.sizeBytes)}", Kind.PRIMARY) { Install.ask(this, listOf(model)) })
        }
        body.addView(actions)
    }

    private fun verify() {
        verifying = "…"
        refresh()
        Thread {
            val bad = Reserve.store(this).verify(model)
            main.post {
                verifying = if (bad.isEmpty()) null else "${bad.size} fichier(s) abîmé(s)"
                refresh()
            }
        }.start()
    }

    private fun confirmDelete() {
        val store = Reserve.store(this)
        val apps = store.uses().filter { it.model == model.id }.groupBy { Reserve.appName(it.app) }
        val size = Format.size(model.sizeBytes)
        if (apps.isEmpty()) { delete(); return }
        val who = apps.entries.joinToString(" et ") { (app, us) ->
            val what = us.map { it.purpose }.filter { it.isNotEmpty() }.distinct()
            if (what.isEmpty()) app else "$app (${what.joinToString(", ").lowercase()})"
        }
        val msg = "$who s'en sert. Il ne pourra plus le faire jusqu'à ce que vous le réinstalliez ($size à retélécharger).\n\nLibère $size." +
            if (model.kind == "llm") " Le cache de calcul de chaque app sera effacé à sa prochaine ouverture." else ""
        AlertDialog.Builder(this)
            .setTitle("Supprimer ${model.title} ?")
            .setMessage(msg)
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Supprimer") { _, _ -> delete() }
            .show()
    }

    private fun delete() {
        Reserve.store(this).delete(model.id)
        Reserve.notifyModelsChanged(this)
        refresh()
    }

    companion object { const val EXTRA_ID = "id" }
}
