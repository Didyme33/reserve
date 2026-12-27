package com.didyme.reserve.store

import com.didyme.reserve.L
import com.didyme.reserve.catalog.ModelFile
import com.didyme.reserve.catalog.ModelSpec
import com.didyme.reserve.catalog.Replacement
import com.didyme.reserve.catalog.Replacements
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.security.MessageDigest

/** Qui se sert d'un modèle : l'app (son paquet), l'usage qu'elle a déclaré, et quand. */
data class Use(val model: String, val app: String, val purpose: String, val lastUsed: Long)

/** Où en est un téléchargement : octets reçus, puis vérification de l'empreinte. */
interface Progress {
    fun bytes(done: Long)
    fun verifying()
    /** Vrai quand il faut s'arrêter (annulation, réseau perdu) : le fichier partiel est gardé. */
    val stopped: Boolean
}

class StoppedException : IOException("Interrompu")

/**
 * Les modèles installés, dans `<root>/<id>/` (l'espace privé de Réserve, hors sauvegarde).
 *
 * C'est le seul code de Réserve qui contacte le réseau, et seulement Hugging Face (et brouter.de pour la carte) : les
 * redirections sont suivies à la main pour vérifier chaque hôte. Chaque fichier est contrôlé par
 * SHA-256 ; un modèle n'est « installé » qu'une fois tous ses fichiers vérifiés. Le témoin `.ok`
 * est aussi un registre : une ligne « empreinte  chemin » par fichier vérifié sur le disque, tenue à
 * jour fichier par fichier quand un modèle installé change de version.
 * Quelques fichiers sont adaptés après leur téléchargement ([Patch], retouches lues par [assets]) :
 * l'original est vérifié, puis le résultat ; seul celui-ci est rangé.
 * Kotlin pur : testé sur la JVM.
 */
class Store(val root: File, private val assets: (String) -> InputStream = { throw IOException("Retouche absente : $it") }) {
    private val usesFile = File(root, "uses.tsv")
    private val replacedFile = File(root, "replaced.json")

    init { root.mkdirs() }

    fun dir(id: String) = File(root, id)
    fun isInstalled(id: String) = File(dir(id), OK).exists()
    fun installedAt(id: String) = File(dir(id), OK).lastModified()

    /** Le fichier d'un modèle installé, ou null si [path] sort de son dossier. */
    fun file(model: ModelSpec, path: String): File? {
        val base = dir(model.id).canonicalFile
        val f = File(base, path).canonicalFile
        return if (f.path.startsWith(base.path + File.separator) && model.files.any { it.path == path }) f else null
    }

    /** Supprime le modèle, et la version qu'on avait acceptée pour lui : on repart du catalogue. */
    fun delete(id: String) {
        dir(id).deleteRecursively()
        if (id in replacements()) setReplacement(id, null)
        synchronized(this) { writeUses(readUses().filter { it.model != id }) }
    }

    /** Le registre des fichiers vérifiés (chemin → empreinte), ou null si le modèle n'est pas installé. */
    fun ledger(id: String): Map<String, String>? {
        val ok = File(dir(id), OK)
        if (!ok.exists()) return null
        return ok.readLines().filter { "  " in it }.associate { it.substringAfter("  ") to it.substringBefore("  ") }
    }

    /** Installé, et dans la version que décrit [model] (celle du catalogue, ou celle qu'on a acceptée). */
    fun isCurrent(model: ModelSpec): Boolean {
        val l = ledger(model.id) ?: return false
        return model.files.all { if (it.loose) l[it.path].let { s -> s != null && s != STALE } else l[it.path] == it.sha256 }
    }

    /** Ce fichier est-il déjà sur le disque, vérifié, dans la version voulue ? */
    fun isDone(model: ModelSpec, f: ModelFile, ledger: Map<String, String>? = ledger(model.id)): Boolean {
        val dst = File(dir(model.id), f.path)
        if (f.loose) return dst.exists() && (ledger == null || ledger[f.path].let { it != null && it != STALE })
        if (!dst.exists() || dst.length() != f.size) return false
        // Sans registre : un fichier n'est renommé qu'une fois vérifié. Avec : il dit quelle version est là.
        return ledger == null || ledger[f.path] == f.sha256
    }

    /** Octets déjà présents (reprise comprise), pour la barre de progression. */
    fun bytesPresent(model: ModelSpec): Long {
        val l = ledger(model.id)
        return model.files.sumOf { f ->
            if (isDone(model, f, l)) f.size
            else File(dir(model.id), f.path + PART).let { if (it.exists()) minOf(it.length(), f.size) else 0L }
        }
    }

    /**
     * Télécharge (avec reprise) et vérifie tous les fichiers manquants. Pour un modèle installé qui
     * change de version, l'ancien fichier reste prêté jusqu'à ce que le nouveau soit vérifié.
     */
    fun download(model: ModelSpec, progress: Progress) {
        val d = dir(model.id).apply { mkdirs() }
        val ledger = ledger(model.id)
        var before = 0L
        val got = HashMap<String, String>()
        for (f in model.files) {
            if (f.loose && !isDone(model, f, ledger)) got[f.path] = renew(model, f, progress) { progress.bytes(before + minOf(it, f.size)) }
            else if (!isDone(model, f, ledger)) {
                File(d, f.path).parentFile?.mkdirs()
                val part = File(d, f.path + PART)
                if (f.fetchSize > 0) fetch(f.url, part, f.fetchSize, { progress.stopped }) { progress.bytes(before + minOf(it, f.size)) }
                if (progress.stopped) throw StoppedException()
                progress.verifying()
                val ready = if (f.adapt == null) part else adapted(f, part, File(d, f.path + MADE))
                accept(model, f, ready, sha256(ready))
                part.delete()
            }
            before += f.size
            progress.bytes(before)
        }
        if (model.loose) writeLedger(model.id, model.files.map { it.path to (got[it.path] ?: this.ledger(model.id)?.get(it.path)?.takeIf { s -> s != STALE } ?: sha256(File(d, it.path))) })
        else markInstalled(model)
    }

    /** Un fichier sans version épinglée (une dalle de la carte) : on demande au serveur sa taille et sa version, puis on contrôle ses propres sommes. */
    private fun renew(model: ModelSpec, f: ModelFile, progress: Progress, bytes: (Long) -> Unit): String {
        val d = dir(model.id)
        val part = File(d, f.path + PART)
        val tag = File(d, f.path + TAG)
        val (size, version) = Net.head(f.url)
        // Le serveur a une autre version que celle du morceau déjà reçu : on repart de zéro.
        if (runCatching { tag.readText() }.getOrNull() != version) { part.delete(); tag.writeText(version) }
        fetch(f.url, part, size, { progress.stopped }, bytes)
        if (progress.stopped) throw StoppedException()
        progress.verifying()
        if (part.length() != size) throw IOException(L("${f.path} : incomplet", "${f.path}: incomplete"))
        return acceptTile(model, f, part).also { tag.delete() }
    }

    /** Range une dalle si ses sommes de contrôle sont bonnes ; sinon l'efface. Renvoie son empreinte. */
    fun acceptTile(model: ModelSpec, f: ModelFile, part: File): String {
        try { Tiles.check(part) } catch (e: Exception) {
            part.delete(); File(dir(model.id), f.path + TAG).delete()
            throw IOException(L("${f.path} : fichier abîmé, effacé", "${f.path}: damaged file, deleted"))
        }
        val sha = sha256(part)
        if (!part.renameTo(File(dir(model.id), f.path))) throw IOException(L("Impossible de renommer ${part.name}", "Can't rename ${part.name}"))
        recordVerified(model.id, f.path, sha)
        return sha
    }

    /** Tout est à reprendre dans la version du jour ; l'ancienne reste prêtée, fichier par fichier, en attendant la neuve. */
    @Synchronized fun outdate(model: ModelSpec) { if (isInstalled(model.id)) writeLedger(model.id, model.files.map { it.path to STALE }) }

    /** Vérifie l'original téléchargé dans [part], et écrit dans [made] ce que la retouche en fait. */
    private fun adapted(f: ModelFile, part: File, made: File): File {
        val adapt = f.adapt!!
        if (adapt.size > 0 && sha256(part) != adapt.sha256) {
            part.delete()
            throw IOException(L("${f.path} : empreinte de l'original incorrecte, fichier effacé", "${f.path}: wrong checksum for the original, file deleted"))
        }
        try {
            assets(adapt.asset).use { patch -> FileOutputStream(made).use { Patch.apply(part.takeIf { adapt.size > 0 }, patch, it) } }
        } catch (e: Exception) {
            made.delete()
            throw e
        }
        return made
    }

    /** Range [part] à la place de [f] si son empreinte [got] est la bonne ; sinon l'efface. */
    fun accept(model: ModelSpec, f: ModelFile, part: File, got: String) {
        if (got != f.sha256) {
            part.delete()
            throw IOException(L("${f.path} : empreinte incorrecte, fichier effacé", "${f.path}: wrong checksum, file deleted"))
        }
        val dst = File(dir(model.id), f.path)
        if (!part.renameTo(dst)) throw IOException(L("Impossible de renommer ${part.name}", "Can't rename ${part.name}"))
        recordVerified(model.id, f.path, got)
    }

    /** Note dans le registre d'un modèle installé qu'un fichier a changé de version. */
    @Synchronized fun recordVerified(id: String, path: String, sha: String) {
        val l = ledger(id) ?: return
        writeLedger(id, (l + (path to sha)).toList())
    }

    /** Efface les fichiers partiels (d'une version abandonnée, ou d'un téléchargement annulé). */
    fun discardParts(model: ModelSpec, paths: Collection<String> = model.files.map { it.path }) {
        paths.forEach { File(dir(model.id), it + PART).delete(); File(dir(model.id), it + TAG).delete(); File(dir(model.id), it + MADE).delete() }
    }

    /** Relit tous les fichiers et compare leurs empreintes au catalogue ; renvoie ceux qui diffèrent. */
    fun verify(model: ModelSpec): List<String> {
        val l = ledger(model.id).orEmpty()
        return model.files.filter { f -> File(dir(model.id), f.path).let { !it.exists() || sha256(it) != if (f.loose) l[f.path] else f.sha256 } }.map { it.path }
    }

    @Synchronized fun markInstalled(model: ModelSpec) = writeLedger(model.id, model.files.map { it.path to it.sha256 })

    private fun writeLedger(id: String, entries: List<Pair<String, String>>) {
        val tmp = File(dir(id), "$OK.tmp")
        tmp.writeText(entries.joinToString("") { (path, sha) -> "$sha  $path\n" })
        tmp.renameTo(File(dir(id), OK))
    }

    // --- Versions acceptées à la place du catalogue -----------------------------------------------

    @Synchronized fun replacements(): Map<String, Replacement> =
        if (!replacedFile.exists()) emptyMap() else runCatching { Replacements.parse(replacedFile.readText()) }.getOrDefault(emptyMap())

    /** Accepte une autre version pour [id] (ou revient à celle du catalogue avec null). */
    @Synchronized fun setReplacement(id: String, r: Replacement?) {
        val all = replacements().toMutableMap()
        if (r == null) all.remove(id) else all[id] = r
        val tmp = File(root, "replaced.json.tmp")
        tmp.writeText(Replacements.toJson(all))
        tmp.renameTo(replacedFile)
    }

    // --- Qui utilise quoi -------------------------------------------------------------------------

    @Synchronized fun uses(): List<Use> = readUses()

    @Synchronized fun recordUse(model: String, app: String, purpose: String, now: Long) {
        val rest = readUses().filterNot { it.model == model && it.app == app && it.purpose == purpose }
        writeUses(rest + Use(model, app, purpose.replace('\t', ' ').replace('\n', ' '), now))
    }

    private fun readUses(): List<Use> =
        if (!usesFile.exists()) emptyList()
        else usesFile.readLines().mapNotNull { line ->
            val f = line.split('\t')
            if (f.size == 4) Use(f[0], f[1], f[2], f[3].toLongOrNull() ?: 0) else null
        }

    private fun writeUses(list: List<Use>) {
        val tmp = File(root, "uses.tsv.tmp")
        tmp.writeText(list.joinToString("") { "${it.model}\t${it.app}\t${it.purpose}\t${it.lastUsed}\n" })
        tmp.renameTo(usesFile)
    }

    // --- Réseau -----------------------------------------------------------------------------------

    private fun fetch(url: String, part: File, size: Long, stopped: () -> Boolean, progress: (Long) -> Unit) {
        var offset = if (part.exists()) part.length() else 0L
        if (offset > size) { part.delete(); offset = 0 }
        if (offset == size) return
        val conn = Net.get(url, offset)
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK && offset > 0) { part.delete(); offset = 0 } // reprise refusée
            else if (code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK) throw IOException(L("Le serveur a répondu $code", "The server answered $code"))
            conn.inputStream.use { input ->
                FileOutputStream(part, offset > 0).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var total = offset
                    var reported = 0L
                    while (true) {
                        if (stopped()) break
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        total += n
                        if (total - reported > 1 shl 19) { progress(total); reported = total }
                    }
                    progress(total)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val OK = ".ok"
        const val PART = ".part"
        /** La version du fichier partiel, telle que le serveur la nomme. */
        const val TAG = ".tag"
        /** Dans le registre : fichier à renouveler. */
        const val STALE = "-"
        /** Un fichier adapté, pas encore vérifié. */
        const val MADE = ".adapte"

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buf = ByteArray(1 shl 20)
                while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
