package com.didyme.reserve.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.PopupMenu
import com.didyme.reserve.Reserve
import com.didyme.reserve.catalog.ModelSpec
import com.didyme.reserve.catalog.langName
import com.didyme.reserve.R
import com.didyme.reserve.store.Archives
import com.didyme.reserve.store.Phase

/**
 * Un modèle : d'où il vient, sa version et son empreinte, quelles apps s'en servent ; installer,
 * supprimer, l'exporter dans un fichier ou l'importer, chercher une version plus récente.
 */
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
        setScreen(vertical(appBar("", null, true, iconButton(R.drawable.ic_more, "Plus") { showMenu(it) }), scroll(body)))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Reserve.model(this, intent.getStringExtra(EXTRA_ID) ?: "")?.let { model = it; refresh() }
    }

    override fun onResume() {
        super.onResume()
        if (!::body.isInitialized) return
        Reserve.downloads(this).addListener(listener)
        Reserve.archives(this).addListener(listener)
        refresh()
    }

    override fun onPause() {
        if (::body.isInitialized) {
            Reserve.downloads(this).removeListener(listener)
            Reserve.archives(this).removeListener(listener)
        }
        super.onPause()
    }

    private fun showMenu(anchor: android.view.View) {
        val store = Reserve.store(this)
        val busy = Reserve.downloads(this).job(model.id) != null || Reserve.archives(this).busy
        PopupMenu(this, anchor).apply {
            if (!busy) menu.add(0, 1, 0, "Chercher une nouvelle version")
            if (!busy && store.isCurrent(model)) menu.add(0, 2, 1, "Exporter dans un fichier…")
            if (!busy) menu.add(0, 3, 2, "Importer depuis un fichier…")
            if (!busy && model.replacement != null) menu.add(0, 4, 3, "Revenir à la version vérifiée")
            if (menu.size() == 0) menu.add(0, 0, 0, "Attendez la fin de la copie en cours").isEnabled = false
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> Versions.lookFor(this@ModelActivity, model) { reload() }
                    2 -> Imports.pickDestination(this@ModelActivity, model)
                    3 -> Imports.pick(this@ModelActivity)
                    4 -> Versions.revert(this@ModelActivity, model) { reload() }
                }
                true
            }
            show()
        }
    }

    @Deprecated("Activity sans AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            Imports.REQ_EXPORT -> { Imports.export(this, model, uri); refresh() }
            Imports.REQ_IMPORT -> Imports.handle(this, uri) { id ->
                if (id == model.id) reload() else startActivity(Intent(this, ModelActivity::class.java).putExtra(EXTRA_ID, id))
            }
        }
    }

    /** Relit le modèle (sa version a pu changer), puis l'écran. */
    private fun reload() {
        Reserve.model(this, model.id)?.let { model = it }
        refresh()
    }

    private fun kind() = when (model.kind) {
        "llm" -> "Modèle de langage"
        "asr" -> if (model.id.startsWith("kroko")) "Dictée en direct" else "Transcription"
        "mt" -> "Traduction"
        "tts" -> "Voix"
        else -> "Données de prononciation"
    }

    private fun refresh() {
        Reserve.model(this, model.id)?.let { model = it }
        val store = Reserve.store(this)
        val installed = store.isInstalled(model.id)
        val current = installed && store.isCurrent(model)
        val job = Reserve.downloads(this).job(model.id)
        val op = Reserve.archives(this).op?.takeIf { it.model.id == model.id }
        if (op?.running == true) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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
        val r = model.replacement
        if (r == null) line("Version", "vérifiée · catalogue", p.acc)
        else line("Version", "${if (r.source == "fichier") "importée" else "remplacée"} le ${Format.date(r.accepted)}", p.warn)
        if (installed) {
            val sha = model.files.maxBy { it.size }.sha256
            line("Empreinte", when {
                !current -> "mise à jour à terminer"
                verifying == null -> "SHA-256 ${sha.take(6)}…${sha.takeLast(2)} ✓"
                verifying == "…" -> "vérification…"
                else -> verifying!!
            }, if (!current) p.warn else if (verifying == null || verifying == "…") p.acc else p.risk)
            line("Installé le", Format.date(store.installedAt(model.id)))
        }
        body.addView(kv)
        if (r != null) {
            val from = when (r.source) {
                "fichier" -> "importée d'une archive"
                else -> "publiée sur Hugging Face" + (r.published?.let { " le ${Versions.isoDate(it)}" } ?: "")
            }
            body.addView(text("Vous avez accepté une version $from, à la place de la version vérifiée du catalogue. " +
                "Réserve contrôle qu'elle est intacte, pas qu'elle fonctionne avec vos apps." + (r.note?.let { "\n« ${it.take(160)} »" } ?: ""),
                12.5f, p.warn).apply { setPadding(dp(20), dp(2), dp(20), dp(8)) })
        }

        // Export ou import en cours (ou son résultat).
        if (op != null) {
            val verb = if (op.kind == Archives.Kind.EXPORT) "Export" else "Import"
            val status = when {
                op.error != null -> "$verb impossible : ${op.error}"
                op.finished -> if (op.kind == Archives.Kind.EXPORT) "Exporté dans ${op.file} ✓" else "Importé depuis ${op.file} ✓ · vérifié"
                else -> "$verb ${if (op.kind == Archives.Kind.EXPORT) "vers" else "depuis"} ${op.file} · ${Format.size(op.done)} sur ${Format.size(model.sizeBytes)}"
            }
            val box = vertical(text(status, 13.5f, if (op.error != null) p.risk else if (op.finished) p.acc else p.muted))
            if (op.running) box.addView(Bar(this, p.line, p.acc).apply {
                fraction = op.done.toFloat() / model.sizeBytes
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(8) }
            })
            box.addView(horizontal(space(weight = 1f), smallButton(if (op.running) "Annuler" else "OK") {
                if (op.running) Reserve.archives(this).cancel() else Reserve.archives(this).dismiss()
            }).apply { setPadding(0, dp(8), 0, 0) })
            body.addView(card(box).apply { setPadding(dp(16), dp(12), dp(16), dp(12)) })
        }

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
            op?.running == true -> {}
            job != null -> {
                body.addView(vertical(
                    text(if (job.phase == Phase.FAILED) "Échec : ${job.error}" else "${phaseLabel(job)} · ${Format.size(job.done)} sur ${Format.size(model.sizeBytes)}", 13.5f, if (job.phase == Phase.FAILED) p.risk else p.muted),
                    Bar(this, p.line, p.acc).apply { fraction = job.done.toFloat() / model.sizeBytes; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(8) } },
                ).apply { setPadding(dp(20), dp(8), dp(20), dp(4)) })
                add(button("Annuler") { Reserve.downloads(this).cancel(model.id) })
                if (job.phase == Phase.FAILED) add(button("Réessayer", Kind.PRIMARY) { Reserve.downloads(this).retry(model.id) })
            }
            installed && !current -> {
                add(button("Supprimer", Kind.DANGER) { confirmDelete() })
                val left = model.files.filterNot { store.isDone(model, it) }.sumOf { it.size }
                add(button("Terminer · ${Format.size(left)}", Kind.PRIMARY) { Reserve.downloads(this).enqueue(model) })
            }
            installed -> {
                add(button("Supprimer", Kind.DANGER) { confirmDelete() })
                add(button("Vérifier à nouveau") { verify() })
            }
            else -> {
                add(button("Depuis un fichier") { Imports.pick(this) })
                add(button("Installer · ${Format.size(model.sizeBytes)}", Kind.PRIMARY) { Install.ask(this, listOf(model)) })
            }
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
        val forgets = if (model.replacement != null) "\n\nLa version que vous aviez acceptée sera oubliée : une réinstallation prendra la version vérifiée du catalogue (exportez-la d'abord pour la garder)." else ""
        if (apps.isEmpty() && forgets.isEmpty()) { delete(); return }
        val who = apps.entries.joinToString(" et ") { (app, us) ->
            val what = us.map { it.purpose }.filter { it.isNotEmpty() }.distinct()
            if (what.isEmpty()) app else "$app (${what.joinToString(", ").lowercase()})"
        }
        val msg = (if (apps.isEmpty()) "Libère $size." else "$who s'en sert. Il ne pourra plus le faire jusqu'à ce que vous le réinstalliez ($size à retélécharger).\n\nLibère $size.") +
            (if (model.kind == "llm" && apps.isNotEmpty()) " Le cache de calcul de chaque app sera effacé à sa prochaine ouverture." else "") + forgets
        AlertDialog.Builder(this)
            .setTitle("Supprimer ${model.title} ?")
            .setMessage(msg)
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Supprimer") { _, _ -> delete() }
            .show()
    }

    private fun delete() {
        Reserve.store(this).delete(model.id)
        Reserve.forget()
        Reserve.notifyModelsChanged(this)
        reload()
    }

    companion object { const val EXTRA_ID = "id" }
}
