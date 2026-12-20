package com.didyme.reserve.store

import com.didyme.reserve.L
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.provider.DocumentsContract
import com.didyme.reserve.Reserve
import com.didyme.reserve.catalog.ModelSpec
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Exporter un modèle dans un fichier, ou l'importer d'un fichier : une opération à la fois, sur un
 * fil à part, suivie par la fiche du modèle. Rien ne passe par le réseau.
 */
class Archives(private val ctx: Context) {
    enum class Kind { EXPORT, IMPORT }

    data class Op(val kind: Kind, val model: ModelSpec, val file: String, val done: Long = 0,
                  val finished: Boolean = false, val error: String? = null) {
        val running get() = !finished && error == null
    }

    @Volatile var op: Op? = null
        private set
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stop = false

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    private fun set(o: Op?) { op = o; main.post { listeners.forEach { it() } } }

    val busy get() = op?.running == true
    fun busyWith(id: String) = op?.let { it.running && it.model.id == id } == true

    fun cancel() { stop = true }
    /** Oublie le résultat affiché de la dernière opération. */
    fun dismiss() { if (!busy) set(null) }

    fun export(model: ModelSpec, uri: Uri, file: String) = run(Op(Kind.EXPORT, model, file), uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) { progress ->
        try {
            val out = ctx.contentResolver.openOutputStream(uri, "w") ?: throw IOException(L("Impossible d'écrire ce fichier", "Can't write this file"))
            out.buffered(1 shl 20).use { Archive.export(Reserve.store(ctx), model, it, appVersion(), System.currentTimeMillis(), progress) }
        } catch (e: Exception) {
            // Un fichier à moitié écrit ne doit pas passer pour une archive.
            runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
            throw e
        }
    }

    /** Importe [model] (version déjà acceptée) depuis [uri]. */
    fun import(model: ModelSpec, uri: Uri, file: String) = run(Op(Kind.IMPORT, model, file), uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) { progress ->
        val store = Reserve.store(ctx)
        val need = model.files.filterNot { store.isDone(model, it) }.sumOf { it.size }
        val free = StatFs(store.root.path).availableBytes
        if (free < need + MARGIN) throw IOException(L("Place insuffisante : il faut ${com.didyme.reserve.ui.Format.size(need + MARGIN)} libres", "Not enough space: ${com.didyme.reserve.ui.Format.size(need + MARGIN)} free needed"))
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException(L("Impossible de lire ce fichier", "Can't read this file"))
        input.buffered(1 shl 20).use { Archive.import(store, model, it, progress) }
        Reserve.notifyModelsChanged(ctx)
    }

    /** Lit le manifeste d'une archive (hors fil principal). */
    fun inspect(uri: Uri): Archive.Manifest {
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException(L("Impossible de lire ce fichier", "Can't read this file"))
        return input.buffered(1 shl 16).use { Archive.readManifest(it) }
    }

    /**
     * L'accès au fichier choisi est rendu durable le temps de la copie : elle continue même si l'on
     * quitte l'écran qui l'a lancée. Il est rendu à la fin.
     */
    private fun run(start: Op, uri: Uri, access: Int, work: (Copying) -> Unit) {
        synchronized(this) {
            if (busy) throw IllegalStateException(L("Une copie est déjà en cours", "A copy is already in progress"))
            if (Reserve.downloads(ctx).job(start.model.id) != null) throw IllegalStateException(L("${start.model.title} est en cours de téléchargement", "${start.model.title} is being downloaded"))
            stop = false
            set(start)
        }
        val kept = runCatching { ctx.contentResolver.takePersistableUriPermission(uri, access) }.isSuccess
        Thread({
            var last = 0L
            val progress = object : Copying {
                override fun bytes(done: Long) {
                    if (done - last > 8 shl 20 || done == start.model.sizeBytes) { last = done; set(op?.copy(done = done)) }
                }
                override val stopped get() = stop
            }
            try {
                work(progress)
                set(op?.copy(done = start.model.sizeBytes, finished = true))
            } catch (e: StoppedException) {
                set(null)
            } catch (e: Exception) {
                set(op?.copy(error = e.message ?: e.javaClass.simpleName))
            } finally {
                if (kept) runCatching { ctx.contentResolver.releasePersistableUriPermission(uri, access) }
            }
        }, "reserve-archive").start()
    }

    private fun appVersion() = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

    private companion object { const val MARGIN = 200L shl 20 }
}
