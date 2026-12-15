package com.didyme.reserve.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.TypefaceSpan
import android.widget.Toast
import com.didyme.reserve.Reserve
import com.didyme.reserve.catalog.ModelSpec
import com.didyme.reserve.store.Archive

/** Choisir une archive de modèle, la lire, demander si c'est une autre version, puis l'importer. */
object Imports {
    const val REQ_IMPORT = 41
    const val REQ_EXPORT = 42
    private val main = Handler(Looper.getMainLooper())

    fun pick(a: Activity) = a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        type = "*/*"
        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/x-tar", "application/octet-stream", "*/*"))
    }, REQ_IMPORT)

    fun pickDestination(a: Activity, m: ModelSpec) = a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        type = "application/x-tar"
        putExtra(Intent.EXTRA_TITLE, Archive.fileName(m))
    }, REQ_EXPORT)

    fun displayName(a: Activity, uri: Uri): String = runCatching {
        a.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "archive"

    fun export(a: Activity, m: ModelSpec, uri: Uri) {
        try { Reserve.archives(a).export(m, uri, displayName(a, uri)) }
        catch (e: IllegalStateException) { Toast.makeText(a, e.message, Toast.LENGTH_LONG).show() }
    }

    /** Lit le manifeste de [uri], puis importe (après accord si ce n'est pas la version en usage). [open] montre la fiche. */
    fun handle(a: Activity, uri: Uri, open: (String) -> Unit) {
        val name = displayName(a, uri)
        Thread {
            val r = runCatching { Reserve.archives(a).inspect(uri) }
            main.post {
                if (a.isFinishing) return@post
                val m = r.getOrElse { return@post info(a, "Archive illisible", "$name : ${it.message ?: it.javaClass.simpleName}") }
                val store = Reserve.store(a)
                val current = Reserve.model(a, m.id)
                when (val plan = Archive.plan(m, Reserve.baseModel(a, m.id), current, current != null && store.isCurrent(current))) {
                    is Archive.Plan.Unknown -> info(a, "Modèle inconnu", "« ${m.title.ifEmpty { m.id }} » n'est pas au catalogue de cette version de Réserve.")
                    is Archive.Plan.Mismatch -> info(a, "Archive incompatible", plan.why)
                    Archive.Plan.AlreadyThere -> info(a, "Déjà installé", "${current!!.title} est déjà installé, dans la version de cette archive.")
                    is Archive.Plan.Same -> start(a, plan.target, uri, name, open)
                    is Archive.Plan.Other -> AlertDialog.Builder(a)
                        .setTitle(if (plan.verified) "Revenir à la version vérifiée ?" else "Autre version de ${current!!.title}")
                        .setMessage(describe(m, plan, current!!))
                        .setNegativeButton("Annuler", null)
                        .setPositiveButton("Importer") { _, _ ->
                            val base = Reserve.baseModel(a, m.id)!!
                            Reserve.setReplacement(a, m.id, Archive.replacement(m, base, System.currentTimeMillis()))
                            start(a, Reserve.model(a, m.id)!!, uri, name, open)
                        }
                        .show()
                }
            }
        }.start()
    }

    private fun start(a: Activity, model: ModelSpec, uri: Uri, name: String, open: (String) -> Unit) {
        try {
            Reserve.archives(a).import(model, uri, name)
            open(model.id)
        } catch (e: IllegalStateException) {
            info(a, "Import impossible", "${e.message}. Annulez-le d'abord, ou attendez la fin.")
        }
    }

    private fun describe(m: Archive.Manifest, plan: Archive.Plan.Other, current: ModelSpec): CharSequence {
        val t = SpannableStringBuilder()
        t.append(if (plan.verified) "Cette archive contient la version vérifiée du catalogue, alors que vous utilisez une autre version."
            else "Cette archive ne contient pas la version ${if (current.replacement == null) "vérifiée du catalogue" else "que vous utilisez"}.")
        for ((item, mine) in plan.changed.take(4)) {
            t.append("\n\n${item.path}")
            line(t, if (current.replacement == null) "Catalogue" else "En usage", mine.size, mine.sha256)
            line(t, "Archive", item.size, item.sha256)
            item.date?.let { d -> t.append("\nPubliée sur Hugging Face le ${Versions.isoDate(d)}") }
        }
        if (plan.changed.size > 4) t.append("\n\n… et ${plan.changed.size - 4} autres fichiers.")
        t.append("\n\n")
        t.append(if (plan.verified) "Chaque fichier sera vérifié contre l'empreinte du catalogue."
            else "Réserve vérifiera que les fichiers correspondent au manifeste de l'archive, mais personne n'a vérifié cette version : les apps pourraient ne pas savoir la lire. Vous pourrez revenir à la version vérifiée depuis la fiche du modèle.")
        if (m.exported > 0) t.append("\n\nArchive faite le ${Format.date(m.exported)}" + if (m.app.isNotEmpty()) " par Réserve ${m.app}." else ".")
        return t
    }

    private fun line(t: SpannableStringBuilder, label: String, size: Long, sha: String) {
        t.append("\n$label · ${Format.size(size)}\n")
        val start = t.length
        t.append(sha)
        t.setSpan(TypefaceSpan("monospace"), start, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun info(a: Activity, title: String, msg: String) {
        AlertDialog.Builder(a).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show()
    }
}
