package com.didyme.reserve.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.widget.Toast
import com.didyme.reserve.Reserve
import com.didyme.reserve.catalog.ModelFile
import com.didyme.reserve.catalog.ModelSpec
import com.didyme.reserve.store.FileChange
import com.didyme.reserve.store.Updates

/**
 * Quand Hugging Face publie une autre version d'un modèle : prévenir, montrer les deux empreintes,
 * et laisser choisir. Rien n'est bloqué : sans réponse du réseau, on garde la version en usage.
 */
object Versions {
    private val main = Handler(Looper.getMainLooper())

    /** Avant d'installer : une version plus récente existe-t-elle ? Si oui, on demande, modèle par modèle. */
    fun beforeInstall(a: Activity, models: List<ModelSpec>, onEach: (ModelSpec) -> Unit, onDone: () -> Unit) {
        val slow = Runnable { Toast.makeText(a, "Recherche d'une version plus récente…", Toast.LENGTH_SHORT).show() }
        main.postDelayed(slow, 700)
        Thread {
            val found = models.map { m -> m to runCatching { Updates.check(m) }.getOrDefault(emptyList()) }
            main.post {
                main.removeCallbacks(slow)
                fun step(i: Int) {
                    if (i == found.size) return onDone()
                    val (m, changes) = found[i]
                    if (changes.isEmpty() || changes.any { it.removed } || a.isFinishing) { onEach(m); return step(i + 1) }
                    AlertDialog.Builder(a)
                        .setTitle("Nouvelle version de ${m.title}")
                        .setMessage(describe(a, m, changes, installing = true))
                        .setPositiveButton(if (m.replacement == null) "Version vérifiée" else "Version actuelle") { _, _ -> onEach(m); step(i + 1) }
                        .setNeutralButton("Nouvelle version") { _, _ -> onEach(accept(a, m, changes)); step(i + 1) }
                        .setNegativeButton("Annuler") { _, _ -> step(i + 1) }
                        .setOnCancelListener { step(i + 1) }
                        .show()
                }
                step(0)
            }
        }.start()
    }

    /** Depuis la fiche d'un modèle : chercher une version plus récente que celle en usage. */
    fun lookFor(a: Activity, m: ModelSpec, onChanged: () -> Unit) {
        Toast.makeText(a, "Recherche sur Hugging Face…", Toast.LENGTH_SHORT).show()
        Thread {
            val r = runCatching { Updates.check(m) }
            main.post {
                if (a.isFinishing) return@post
                val changes = r.getOrElse {
                    AlertDialog.Builder(a).setTitle("Hugging Face ne répond pas")
                        .setMessage("Impossible de savoir s'il existe une version plus récente : ${it.message ?: it.javaClass.simpleName}")
                        .setPositiveButton("OK", null).show()
                    return@post
                }
                when {
                    changes.isEmpty() -> AlertDialog.Builder(a).setTitle("Pas de nouvelle version")
                        .setMessage("${m.title} n'a pas changé sur Hugging Face depuis la version que vous avez.")
                        .setPositiveButton("OK", null).show()
                    changes.any { it.removed } -> AlertDialog.Builder(a).setTitle("Fichier retiré du dépôt")
                        .setMessage("${changes.first { it.removed }.file.path} n'est plus sur la branche principale de ${m.source}. Votre version reste la seule disponible ; gardez-en une copie avec « Exporter dans un fichier ».")
                        .setPositiveButton("OK", null).show()
                    else -> {
                        val installed = Reserve.store(a).isInstalled(m.id)
                        val size = changes.sumOf { it.size ?: 0 }
                        AlertDialog.Builder(a)
                            .setTitle("Nouvelle version de ${m.title}")
                            .setMessage(describe(a, m, changes, installing = !installed))
                            .setPositiveButton("Garder la mienne", null)
                            .setNegativeButton(if (installed) "Prendre la nouvelle · ${Format.size(size)}" else "Prendre la nouvelle") { _, _ ->
                                val next = accept(a, m, changes)
                                if (installed) Reserve.downloads(a).enqueue(next)
                                onChanged()
                            }
                            .show()
                    }
                }
            }
        }.start()
    }

    /** Revenir à la version vérifiée du catalogue (retéléchargée si le modèle est installé). */
    fun revert(a: Activity, m: ModelSpec, onChanged: () -> Unit) {
        val base = Reserve.baseModel(a, m.id) ?: return
        val installed = Reserve.store(a).isInstalled(m.id)
        val size = base.files.filter { f -> m.files.first { it.path == f.path }.sha256 != f.sha256 }.sumOf { it.size }
        AlertDialog.Builder(a)
            .setTitle("Revenir à la version vérifiée ?")
            .setMessage(if (installed) "${Format.size(size)} à retélécharger depuis Hugging Face. Votre version actuelle reste prêtée aux apps jusqu'à ce que la version vérifiée soit arrivée et contrôlée."
                else "Le prochain téléchargement prendra la version du catalogue.")
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Revenir") { _, _ ->
                Reserve.setReplacement(a, m.id, null)
                if (installed) Reserve.model(a, m.id)?.let { Reserve.downloads(a).enqueue(it) }
                onChanged()
            }
            .show()
    }

    private fun accept(a: Activity, m: ModelSpec, changes: List<FileChange>): ModelSpec {
        val base = Reserve.baseModel(a, m.id) ?: return m
        Reserve.setReplacement(a, m.id, Updates.replacement(base, m, changes, System.currentTimeMillis()))
        return Reserve.model(a, m.id) ?: m
    }

    /** Le texte de la fenêtre : quoi, quand, ce qu'en dit l'auteur, les deux versions, et le risque. */
    private fun describe(a: Activity, m: ModelSpec, changes: List<FileChange>, installing: Boolean): CharSequence {
        val t = SpannableStringBuilder()
        val first = changes.first()
        val names = if (changes.size == 1) first.file.path else "${changes.size} fichiers"
        t.append("$names ${if (changes.size == 1) "a" else "ont"} été remplacé${if (changes.size == 1) "" else "s"} sur Hugging Face")
        first.date?.let { t.append(" le ${isoDate(it)}") }
        t.append(".")
        first.title?.let { t.append("\n« ${it.take(160)} »") }
        val mine = if (m.replacement == null) "Version vérifiée (catalogue)" else "Version en usage"
        for (c in changes.take(4)) {
            if (changes.size > 1) t.append("\n\n").bold(c.file.path)
            version(t, mine, c.file.size, c.file.sha256)
            version(t, "Nouvelle version", c.size!!, c.sha256!!)
        }
        if (changes.size > 4) t.append("\n\n… et ${changes.size - 4} autres fichiers.")
        t.append("\n\n")
        t.append(if (m.replacement == null) "La version vérifiée a été contrôlée avant la publication de Réserve. " else "")
        t.append("La nouvelle, personne ne l'a vérifiée : Réserve contrôlera seulement qu'elle arrive intacte, et les apps qui s'en servent pourraient ne pas savoir la lire.")
        if (!installing) t.append(" Votre version reste prêtée jusqu'à ce que la nouvelle soit arrivée.")
        t.append(" Vous pourrez revenir à la version vérifiée depuis la fiche du modèle.")
        return t
    }

    private fun version(t: SpannableStringBuilder, label: String, size: Long, sha: String) {
        t.append("\n\n").bold(label).append(" · ${Format.size(size)}\n")
        val start = t.length
        t.append(sha)
        t.setSpan(TypefaceSpan("monospace"), start, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun SpannableStringBuilder.bold(s: String): SpannableStringBuilder {
        val start = length
        append(s)
        setSpan(StyleSpan(Typeface.BOLD), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return this
    }

    /** « 2026-12-14T23:16:54.000Z » → « 14/12/2026 ». */
    fun isoDate(iso: String): String = iso.take(10).split('-').let { if (it.size == 3) "${it[2]}/${it[1]}/${it[0]}" else iso }

    /** Une ligne lisible pour un fichier : « 2,59 Go · 181938…a63c ». */
    fun short(f: ModelFile) = "${Format.size(f.size)} · ${f.sha256.take(6)}…${f.sha256.takeLast(4)}"
}
