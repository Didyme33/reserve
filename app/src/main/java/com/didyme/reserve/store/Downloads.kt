package com.didyme.reserve.store

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import com.didyme.reserve.Reserve
import com.didyme.reserve.catalog.ModelSpec
import java.util.concurrent.CopyOnWriteArrayList

/** L'état d'un modèle dans la file. */
data class Job(
    val model: ModelSpec,
    val phase: Phase,
    val done: Long,
    /** Octets par seconde, lissés. */
    val speed: Double = 0.0,
    val error: String? = null,
    /** Exception au « Wi-Fi seulement » accordée pour ce modèle. */
    val anyNetwork: Boolean = false,
)

enum class Phase { WAITING, RUNNING, VERIFYING, WAITING_WIFI, WAITING_NETWORK, FAILED, DONE }

/**
 * La file de téléchargement : un modèle à la fois, sur un fil à part. Elle se met en pause sans
 * réseau (ou hors Wi-Fi si c'est réglé ainsi) et reprend seule quand il revient ; une coupure ne
 * fait rien perdre (reprise par `Range`). Tant qu'elle travaille, le service de premier plan la
 * garde en vie.
 */
class Downloads(private val ctx: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val jobs = LinkedHashMap<String, Job>()
    /** Terminés depuis le lancement (écran Téléchargements). */
    private val finished = ArrayList<Job>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var cancelled: String? = null
    @Volatile private var pausedAll = false
    private var worker: Thread? = null
    private val lock = Object()

    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    /** Le réseau par défaut, tenu à jour par le rappel (consulté à chaque bloc lu : pas d'appel au système). */
    @Volatile private var caps: NetworkCapabilities? = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }

    init {
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) { caps = c; wake() }
            override fun onLost(network: Network) { caps = null; wake() }
        })
    }

    /** La file survit à l'arrêt du processus (redémarrage, manque de mémoire) : « id[*] » par ligne, * = tout réseau. */
    private val saved = java.io.File(ctx.noBackupFilesDir, "queue.txt")

    private fun save() {
        val lines = synchronized(lock) { jobs.values.filter { it.phase != Phase.FAILED }.map { it.model.id + if (it.anyNetwork) "*" else "" } }
        runCatching { saved.writeText(lines.joinToString("\n")) }
    }

    /** Remet en file ce qui restait à télécharger (appelé à l'ouverture d'un écran : premier plan). */
    fun restore() {
        if (!saved.exists()) return
        val lines = runCatching { saved.readLines() }.getOrDefault(emptyList()).filter { it.isNotBlank() }
        for (l in lines) Reserve.model(ctx, l.removeSuffix("*"))?.let { enqueue(it, l.endsWith("*")) }
    }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    private fun changed() = main.post { listeners.forEach { it() } }

    fun snapshot(): List<Job> = synchronized(lock) { jobs.values.toList() }
    fun finishedJobs(): List<Job> = synchronized(lock) { finished.toList() }
    fun job(id: String): Job? = synchronized(lock) { jobs[id] }
    val isPaused get() = pausedAll

    fun enqueue(model: ModelSpec, anyNetwork: Boolean = false) {
        val store = Reserve.store(ctx)
        // Installé dans une autre version (acceptée depuis, ou abandonnée) : on télécharge la bonne.
        if (store.isCurrent(model) || Reserve.archives(ctx).busyWith(model.id)) return
        synchronized(lock) {
            val old = jobs[model.id]
            if (old != null && old.phase != Phase.FAILED) { if (anyNetwork && !old.anyNetwork) jobs[model.id] = old.copy(anyNetwork = true); return }
            jobs[model.id] = Job(model, Phase.WAITING, store.bytesPresent(model), anyNetwork = anyNetwork)
        }
        save()
        ensureWorker()
        changed()
    }

    /** Retire de la file (le fichier partiel est effacé). */
    fun cancel(id: String) {
        val job = synchronized(lock) { jobs.remove(id) } ?: return
        save()
        if (job.phase == Phase.RUNNING || job.phase == Phase.VERIFYING) cancelled = id
        else discard(job.model)
        changed()
    }

    fun setPaused(p: Boolean) {
        pausedAll = p
        if (!p) wake()
        changed()
    }

    private fun wake() {
        synchronized(lock) { lock.notifyAll() }
        changed()
    }

    /** Peut-on télécharger [job] sur le réseau actuel ? null si oui, sinon la phase d'attente. */
    private fun networkWait(job: Job): Phase? {
        val c = caps
        if (c == null || !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return Phase.WAITING_NETWORK
        val unmetered = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return if (Reserve.prefs(ctx).wifiOnly && !job.anyNetwork && !unmetered) Phase.WAITING_WIFI else null
    }

    private fun ensureWorker() {
        synchronized(lock) {
            if (worker?.isAlive == true) { lock.notifyAll(); return }
            worker = Thread(::run, "reserve-downloads").apply { isDaemon = true; start() }
        }
        ctx.startForegroundService(Intent(ctx, DownloadService::class.java))
    }

    private fun run() {
        val store = Reserve.store(ctx)
        while (true) {
            var next: Job? = null
            synchronized(lock) {
                while (true) {
                    val pending = jobs.values.filter { it.phase != Phase.FAILED }
                    if (pending.isEmpty()) { worker = null; changed(); return }
                    if (!pausedAll) {
                        // Le premier modèle que le réseau actuel permet ; les autres attendent.
                        for (j in pending) {
                            val wait = networkWait(j)
                            if (wait == null) { next = j; break }
                            if (j.phase != wait) jobs[j.model.id] = j.copy(phase = wait, speed = 0.0)
                        }
                    }
                    if (next != null) break
                    changed()
                    lock.wait(15_000)
                }
            }
            // La version voulue a pu changer depuis la mise en file (nouvelle version acceptée).
            val job = next!!.let { j -> Reserve.model(ctx, j.model.id)?.let { j.copy(model = it) } ?: j }
            val id = job.model.id
            cancelled = null
            set(id) { it.copy(model = job.model, phase = Phase.RUNNING, error = null) }
            var lastT = System.nanoTime()
            var lastB = job.done
            var speed = 0.0
            val progress = object : Progress {
                override fun bytes(done: Long) {
                    val now = System.nanoTime()
                    val dt = (now - lastT) / 1e9
                    if (dt > 0.5) {
                        val inst = (done - lastB) / dt
                        speed = if (speed == 0.0) inst else speed * 0.7 + inst * 0.3
                        lastT = now; lastB = done
                    }
                    set(id) { it.copy(phase = Phase.RUNNING, done = done, speed = speed) }
                }
                override fun verifying() = set(id) { it.copy(phase = Phase.VERIFYING) }
                override val stopped get() = cancelled == id || pausedAll || networkWait(jobOf(id) ?: job) != null
            }
            try {
                store.download(job.model, progress)
                synchronized(lock) {
                    jobs.remove(id)
                    finished.add(0, job.copy(phase = Phase.DONE, done = job.model.sizeBytes))
                }
                save()
                Reserve.notifyModelsChanged(ctx)
            } catch (e: StoppedException) {
                if (cancelled == id) { discard(job.model); cancelled = null }
                // Sinon : pause ou réseau perdu, le partiel est gardé et la boucle attendra.
            } catch (e: Exception) {
                set(id) { it.copy(phase = Phase.FAILED, error = e.message ?: e.javaClass.simpleName, speed = 0.0) }
            }
            changed()
        }
    }

    /** Ce qu'on jette d'un téléchargement annulé : tout, sauf un modèle installé (seulement ses partiels). */
    private fun discard(model: ModelSpec) {
        val store = Reserve.store(ctx)
        if (store.isInstalled(model.id)) store.discardParts(model) else store.dir(model.id).deleteRecursively()
    }

    private fun jobOf(id: String) = synchronized(lock) { jobs[id] }

    private fun set(id: String, f: (Job) -> Job) {
        synchronized(lock) { jobs[id]?.let { jobs[id] = f(it) } }
        changed()
    }

    /** Relance un modèle en échec. */
    fun retry(id: String) {
        synchronized(lock) { jobs[id]?.let { jobs[id] = it.copy(phase = Phase.WAITING, error = null) } }
        ensureWorker()
        changed()
    }
}
