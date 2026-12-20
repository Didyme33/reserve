package com.didyme.reserve.store

import com.didyme.reserve.L
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import com.didyme.reserve.Reserve
import com.didyme.reserve.catalog.ModelSpec
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Reprendre les modèles de Verbatim, une seule fois, sans rien retélécharger. Aucune app ne peut
 * déplacer un fichier chez une autre : Verbatim montre ses fichiers en lecture seule, Réserve les
 * copie, vérifie leur empreinte, puis demande à Verbatim d'effacer sa copie. Un modèle à la fois :
 * il faut seulement la place du plus gros (2,9 Go au plus). Relancer reprend où l'on en était.
 */
class Transfer(private val ctx: Context) {
    enum class Step { IDLE, CHECK, COPY, DONE, FAILED }

    data class Item(val model: ModelSpec, val done: Long = 0, val finished: Boolean = false, val error: String? = null)

    data class State(
        val step: Step = Step.IDLE,
        val items: List<Item> = emptyList(),
        val check: String? = null,
        val error: String? = null,
    )

    @Volatile var state = State()
        private set
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stop = false
    private var worker: Thread? = null

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    private fun set(s: State) { state = s; main.post { listeners.forEach { it() } } }
    private fun setItem(id: String, f: (Item) -> Item) = set(state.copy(items = state.items.map { if (it.model.id == id) f(it) else it }))

    /** Le fournisseur de Verbatim (release, ou debug sur l'émulateur), s'il existe. */
    fun source(): String? = SOURCES.firstOrNull { ctx.packageManager.resolveContentProvider(it, 0) != null }

    /** Les modèles encore rangés chez Verbatim (ceux du catalogue). */
    fun pending(): List<ModelSpec> {
        val auth = source() ?: return emptyList()
        return try {
            ctx.contentResolver.query(Uri.parse("content://$auth/models"), null, null, null, null)?.use { c ->
                buildList { while (c.moveToNext()) Reserve.model(ctx, c.getString(0))?.let(::add) }
            } ?: emptyList()
        } catch (_: Exception) { emptyList() }
    }

    val running get() = worker?.isAlive == true

    fun start() {
        if (running) return
        stop = false
        val models = pending().sortedBy { it.sizeBytes }
        set(State(Step.CHECK, models.map { Item(it) }))
        worker = Thread(::run, "reserve-transfer").apply { start() }
    }

    fun pause() { stop = true }

    private fun run() {
        val auth = source() ?: return set(state.copy(step = Step.FAILED, error = L("Verbatim n'est plus là.", "Verbatim is no longer installed.")))
        val app = auth.removeSuffix(".models")
        // 1. Verbatim sait-il lire un modèle prêté ? Sinon, on ne touche à rien.
        val check = try {
            ctx.contentResolver.call(Uri.parse("content://$auth"), "check", null, null)
        } catch (e: Exception) { null }
        if (check?.getBoolean("ok") != true) {
            return set(state.copy(step = Step.FAILED, check = check?.getString("detail"),
                error = L("Verbatim ne sait pas encore emprunter les modèles de Réserve (mettez-le à jour). Rien n'a été déplacé.", "Verbatim cannot borrow Réserve's models yet (update it). Nothing was moved.")))
        }
        set(state.copy(step = Step.COPY, check = check.getString("detail")))

        // 2. Un modèle à la fois : copie, empreinte, puis effacement chez Verbatim.
        val store = Reserve.store(ctx)
        for (item in state.items) {
            if (stop) return set(state.copy(step = Step.IDLE))
            val m = item.model
            try {
                if (!store.isInstalled(m.id)) {
                    val free = StatFs(store.root.path).availableBytes
                    if (free < m.sizeBytes + MARGIN) throw IOException(L("Place insuffisante : il faut ${m.sizeBytes / 1_000_000} Mo libres", "Not enough space: ${m.sizeBytes / 1_000_000} MB free needed"))
                    copy(auth, m)
                }
                store.recordUse(m.id, app, purpose(m), System.currentTimeMillis())
                Reserve.notifyModelsChanged(ctx)
                val r = ctx.contentResolver.call(Uri.parse("content://$auth"), "release", m.id, null)
                r?.getString("error")?.let { throw IOException(L("Verbatim n'a pas effacé sa copie : $it", "Verbatim did not delete its copy: $it")) }
                setItem(m.id) { it.copy(done = m.sizeBytes, finished = true) }
            } catch (e: Exception) {
                if (stop) return set(state.copy(step = Step.IDLE))
                setItem(m.id) { it.copy(error = e.message ?: e.toString()) }
            }
        }
        val failed = state.items.count { it.error != null }
        set(state.copy(step = if (failed == 0) Step.DONE else Step.FAILED,
            error = if (failed == 0) null else L("$failed modèle(s) non transféré(s) ; ils restent chez Verbatim et marchent toujours.", "$failed model(s) not transferred; they stay in Verbatim and still work.")))
    }

    private fun copy(auth: String, m: ModelSpec) {
        val store = Reserve.store(ctx)
        val dir = store.dir(m.id).apply { mkdirs() }
        var before = 0L
        for (f in m.files) {
            val dst = File(dir, f.path).apply { parentFile?.mkdirs() }
            if (dst.exists() && dst.length() == f.size && Store.sha256(dst) == f.sha256) { before += f.size; continue }
            val part = File(dir, f.path + Store.PART).apply { delete() }
            val uri = Uri.parse("content://$auth/files/${m.id}/" + Uri.encode(f.path, "/"))
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException(L("Fichier illisible : ${f.path}", "Unreadable file: ${f.path}"))
            FileInputStream(pfd.fileDescriptor).use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(1 shl 20)
                    var n = 0L
                    var last = 0L
                    while (true) {
                        if (stop) throw IOException("Interrompu")
                        val r = input.read(buf); if (r < 0) break
                        out.write(buf, 0, r); n += r
                        if (n - last > 16 shl 20) { last = n; setItem(m.id) { it.copy(done = before + n) } }
                    }
                }
            }
            pfd.close()
            if (Store.sha256(part) != f.sha256) { part.delete(); throw IOException(L("${f.path} : empreinte différente du catalogue", "${f.path}: checksum differs from the catalog")) }
            if (!part.renameTo(dst)) throw IOException(L("Impossible de renommer ${part.name}", "Can't rename ${part.name}"))
            before += f.size
            setItem(m.id) { it.copy(done = before) }
        }
        store.markInstalled(m)
    }

    private fun purpose(m: ModelSpec) = when (m.kind) {
        "asr" -> "Transcription"
        "mt" -> "Traduction"
        "tts", "tts-data" -> "Lecture à voix haute"
        else -> if (m.id.startsWith("translategemma")) "Traduction précise" else "Résumé"
    }

    companion object {
        val SOURCES = listOf("com.didyme.verbatim.models", "com.didyme.verbatim.debug.models")
        private const val MARGIN = 200L shl 20
    }
}
