package com.didyme.reserve.ui

import com.didyme.reserve.L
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
        setScreen(vertical(appBar("", null, true, iconButton(R.drawable.ic_more, L("Plus", "More")) { showMenu(it) }), scroll(body)))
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
            if (model.loose && !busy && store.isCurrent(model)) menu.add(0, 5, 0, L("Vérifier à nouveau", "Verify again"))
            if (!busy && !model.loose) menu.add(0, 1, 0, L("Chercher une nouvelle version", "Check for a new version"))
            if (!busy && !model.loose && store.isCurrent(model)) menu.add(0, 2, 1, L("Exporter dans un fichier…", "Export to a file…"))
            if (!busy && !model.loose) menu.add(0, 3, 2, L("Importer depuis un fichier…", "Import from a file…"))
            if (!busy && model.replacement != null) menu.add(0, 4, 3, L("Revenir à la version vérifiée", "Go back to the verified version"))
            if (menu.size() == 0) menu.add(0, 0, 0, if (busy) L("Attendez la fin de la copie en cours", "Wait for the current copy to finish") else L("Rien à faire ici", "Nothing to do here")).isEnabled = false
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> Versions.lookFor(this@ModelActivity, model) { reload() }
                    2 -> Imports.pickDestination(this@ModelActivity, model)
                    5 -> verify()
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
        "llm" -> L("Modèle de langage", "Language model")
        "asr" -> if (model.id.startsWith("kroko")) L("Dictée en direct", "Live dictation") else "Transcription"
        "mt" -> L("Traduction", "Translation")
        "tts" -> L("Voix", "Voice")
        "map" -> L("Carte hors ligne", "Offline map")
        else -> L("Données de prononciation", "Pronunciation data")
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

        val langs = if (model.languages.size > 2) L("${model.languages.size} langues", "${model.languages.size} languages") else model.languages.joinToString(" → ") { langName(it) }
        body.addView(vertical(
            text(model.title, 26f, p.ink, true),
            text(if (model.kind == "map") kind() else "${kind()} · $langs", 13.5f, p.muted).apply { setPadding(0, dp(2), 0, 0) },
        ).apply { setPadding(dp(20), dp(2), dp(20), dp(12)) })

        // Fiche.
        val kv = card().apply { setPadding(dp(16), dp(4), dp(16), dp(4)) }
        fun line(k: String, v: String, color: Int = p.ink) {
            if (kv.childCount > 0) kv.addView(android.view.View(this).apply { setBackgroundColor(p.line); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1) })
            kv.addView(horizontal(text(k, 14f, p.muted), space(weight = 1f), text(v, 13f, color).apply {
                typeface = android.graphics.Typeface.MONOSPACE; gravity = Gravity.END
            }).apply { setPadding(0, dp(10), 0, dp(10)) })
        }
        line(L("Taille", "Size"), Format.size(model.sizeBytes))
        line(L("Fichiers", "Files"), model.files.size.toString())
        line("Source", model.source)
        val r = model.replacement
        if (r == null) line("Version", if (model.loose) L("celle du jour du téléchargement", "as of the download day") else L("vérifiée · catalogue", "verified · catalog"), p.acc)
        else line("Version", (if (r.source == "fichier") L("importée", "imported") else L("remplacée", "replaced")) + L(" le ", " on ") + Format.date(r.accepted), p.warn)
        if (installed) {
            val sha = model.files.maxBy { it.size }.let { if (it.loose) store.ledger(model.id)?.get(it.path).orEmpty() else it.sha256 }
            line(L("Empreinte", "Checksum"), when {
                !current -> L("mise à jour à terminer", "update to finish")
                verifying == null -> "SHA-256 ${sha.take(6)}…${sha.takeLast(2)} ✓"
                verifying == "…" -> L("vérification…", "verifying…")
                else -> verifying!!
            }, if (!current) p.warn else if (verifying == null || verifying == "…") p.acc else p.risk)
            line(L("Installé le", "Installed on"), Format.date(store.installedAt(model.id)))
        }
        body.addView(kv)
        if (model.kind == "map") body.addView(text(
            L("© les contributeurs d'OpenStreetMap (licence ODbL), dalles préparées par BRouter et refaites chaque semaine. Alizée y calcule vos routes sur le téléphone. Votre position ne sort pas.",
                "© OpenStreetMap contributors (ODbL license), tiles prepared by BRouter and rebuilt every week. Alizée uses them to compute your routes on the phone. Your position never leaves it."),
            12.5f, p.muted).apply { setPadding(dp(20), dp(2), dp(20), dp(8)) })
        if (model.engine == "pocket") body.addView(text(
            L("Voix et modèle de Kyutai (CC BY 4.0, voix CC0), conversion de stephvax. Réserve adapte les fichiers sur le téléphone après les avoir téléchargés, puis vérifie le résultat. Cette version ne peut pas imiter une autre voix.",
                "Voice and model by Kyutai (CC BY 4.0, voice CC0), converted by stephvax. Réserve adapts the files on the phone after downloading them, then checks the result. This version cannot imitate another voice."),
            12.5f, p.muted).apply { setPadding(dp(20), dp(2), dp(20), dp(8)) })
        if (r != null) {
            val from = when (r.source) {
                "fichier" -> L("importée d'une archive", "imported from an archive")
                else -> L("publiée sur Hugging Face", "published on Hugging Face") + (r.published?.let { L(" le ", " on ") + Versions.isoDate(it) } ?: "")
            }
            body.addView(text(L("Vous avez accepté une version $from, à la place de la version vérifiée du catalogue. " +
                "Réserve contrôle qu'elle est intacte, pas qu'elle fonctionne avec vos apps.",
                "You accepted a version $from, instead of the catalog's verified version. " +
                "Réserve checks that it is intact, not that it works with your apps.") + (r.note?.let { "\n« ${it.take(160)} »" } ?: ""),
                12.5f, p.warn).apply { setPadding(dp(20), dp(2), dp(20), dp(8)) })
        }

        // Export ou import en cours (ou son résultat).
        if (op != null) {
            val verb = if (op.kind == Archives.Kind.EXPORT) "Export" else "Import"
            val status = when {
                op.error != null -> L("$verb impossible : ${op.error}", "$verb failed: ${op.error}")
                op.finished -> if (op.kind == Archives.Kind.EXPORT) L("Exporté dans ${op.file} ✓", "Exported to ${op.file} ✓") else L("Importé depuis ${op.file} ✓ · vérifié", "Imported from ${op.file} ✓ · verified")
                else -> "$verb " + (if (op.kind == Archives.Kind.EXPORT) L("vers", "to") else L("depuis", "from")) + " ${op.file} · ${Format.size(op.done)}" + L(" sur ", " of ") + Format.size(model.sizeBytes)
            }
            val box = vertical(text(status, 13.5f, if (op.error != null) p.risk else if (op.finished) p.acc else p.muted))
            if (op.running) box.addView(Bar(this, p.line, p.acc).apply {
                fraction = op.done.toFloat() / model.sizeBytes
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(8) }
            })
            box.addView(horizontal(space(weight = 1f), smallButton(if (op.running) L("Annuler", "Cancel") else "OK") {
                if (op.running) Reserve.archives(this).cancel() else Reserve.archives(this).dismiss()
            }).apply { setPadding(0, dp(8), 0, 0) })
            body.addView(card(box).apply { setPadding(dp(16), dp(12), dp(16), dp(12)) })
        }

        // Qui s'en sert.
        body.addView(groupHeader(L("Utilisé par", "Used by")))
        val uses = store.uses().filter { it.model == model.id }.let { u -> val live = Reserve.installedApps(this, u.map { it.app }.toSet()); u.filter { it.app in live } }.sortedByDescending { it.lastUsed }.also { u -> Reserve.learnLabels(this, u.map { it.app }) }
        if (uses.isEmpty()) {
            body.addView(text(L("Aucune app ne l'a encore emprunté.", "No app has borrowed it yet."), 14f, p.muted).apply { setPadding(dp(20), dp(4), dp(20), dp(4)) })
        } else uses.forEach { u ->
            val name = Reserve.appName(u.app)
            body.addView(horizontal(badge(u.app, 30).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = 0 }, vertical(
                text(if (u.purpose.isNotEmpty()) "$name · ${u.purpose}" else name, 15f, p.ink, true),
                text(L("Dernier usage ${Format.whenUsed(u.lastUsed)}", "Last used ${Format.whenUsed(u.lastUsed)}"), 12.5f, p.muted),
            ).apply { setPadding(dp(12), 0, 0, 0) }).apply { setPadding(dp(20), dp(8), dp(20), dp(8)) })
        }
        body.addView(text(
            if (model.kind == "llm") L("Les apps lisent ce fichier directement, sans copie. Chacune garde son propre cache de calcul (jusqu'à 800 Mo pour Gemma).", "Apps read this file directly, without copying it. Each keeps its own compute cache (up to 800 MB for Gemma).")
            else L("Les apps lisent ces fichiers directement, sans copie.", "Apps read these files directly, without copying them."), 12.5f, p.muted,
        ).apply { setPadding(dp(20), dp(12), dp(20), dp(8)) })

        // Actions.
        body.addView(space(weight = 1f))
        val actions = horizontal().apply { setPadding(dp(14), dp(8), dp(14), dp(14)) }
        fun add(v: android.view.View) = actions.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        when {
            op?.running == true -> {}
            job != null -> {
                body.addView(vertical(
                    text(if (job.phase == Phase.FAILED) L("Échec : ${job.error}", "Failed: ${job.error}") else "${phaseLabel(job)} · ${Format.size(job.done)}" + L(" sur ", " of ") + Format.size(model.sizeBytes), 13.5f, if (job.phase == Phase.FAILED) p.risk else p.muted),
                    Bar(this, p.line, p.acc).apply { fraction = job.done.toFloat() / model.sizeBytes; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(8) } },
                ).apply { setPadding(dp(20), dp(8), dp(20), dp(4)) })
                add(button(L("Annuler", "Cancel")) { Reserve.downloads(this).cancel(model.id) })
                if (job.phase == Phase.FAILED) add(button(L("Réessayer", "Retry"), Kind.PRIMARY) { Reserve.downloads(this).retry(model.id) })
            }
            installed && !current -> {
                add(button(L("Supprimer", "Delete"), Kind.DANGER) { confirmDelete() })
                val left = model.files.filterNot { store.isDone(model, it) }.sumOf { it.size }
                add(button(L("Terminer · ${Format.size(left)}", "Finish · ${Format.size(left)}"), Kind.PRIMARY) { Reserve.downloads(this).enqueue(model) })
            }
            installed -> {
                add(button(L("Supprimer", "Delete"), Kind.DANGER) { confirmDelete() })
                if (model.loose) add(button(L("Mettre à jour", "Update"), Kind.PRIMARY) { store.outdate(model); Reserve.downloads(this).enqueue(model); refresh() })
                else add(button(L("Vérifier à nouveau", "Verify again")) { verify() })
            }
            else -> {
                if (!model.loose) add(button(L("Depuis un fichier", "From a file")) { Imports.pick(this) })
                add(button(L("Installer · ${Format.size(model.sizeBytes)}", "Install · ${Format.size(model.sizeBytes)}"), Kind.PRIMARY) { Install.ask(this, listOf(model)) })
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
                verifying = if (bad.isEmpty()) null else L("${bad.size} fichier(s) abîmé(s)", "${bad.size} damaged file(s)")
                refresh()
            }
        }.start()
    }

    private fun confirmDelete() {
        val store = Reserve.store(this)
        val apps = store.uses().filter { it.model == model.id }.groupBy { Reserve.appName(it.app) }
        val size = Format.size(model.sizeBytes)
        val forgets = if (model.replacement != null) L("\n\nLa version que vous aviez acceptée sera oubliée : une réinstallation prendra la version vérifiée du catalogue (exportez-la d'abord pour la garder).", "\n\nThe version you had accepted will be forgotten: reinstalling will take the catalog's verified version (export it first to keep it).") else ""
        if (apps.isEmpty() && forgets.isEmpty()) { delete(); return }
        val who = apps.entries.joinToString(L(" et ", " and ")) { (app, us) ->
            val what = us.map { it.purpose }.filter { it.isNotEmpty() }.distinct()
            if (what.isEmpty()) app else "$app (${what.joinToString(", ").lowercase()})"
        }
        val msg = (if (apps.isEmpty()) L("Libère $size.", "Frees $size.") else L("$who s'en sert. Il ne pourra plus le faire jusqu'à ce que vous le réinstalliez ($size à retélécharger).\n\nLibère $size.", "Used by $who, which won't be able to use it until you reinstall it ($size to download again).\n\nFrees $size.")) +
            (if (model.kind == "llm" && apps.isNotEmpty()) L(" Le cache de calcul de chaque app sera effacé à sa prochaine ouverture.", " Each app's compute cache will be cleared the next time it opens.") else "") + forgets
        AlertDialog.Builder(this)
            .setTitle(L("Supprimer ${model.title} ?", "Delete ${model.title}?"))
            .setMessage(msg)
            .setNegativeButton(L("Annuler", "Cancel"), null)
            .setPositiveButton(L("Supprimer", "Delete")) { _, _ -> delete() }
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
