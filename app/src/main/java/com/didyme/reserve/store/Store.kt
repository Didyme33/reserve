package com.didyme.reserve.store

import com.didyme.reserve.catalog.Catalog
import com.didyme.reserve.catalog.ModelSpec
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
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
 * C'est le seul code de Réserve qui contacte le réseau, et seulement Hugging Face : les
 * redirections sont suivies à la main pour vérifier chaque hôte. Chaque fichier est contrôlé par
 * SHA-256 ; un modèle n'est « installé » qu'une fois tous ses fichiers vérifiés (témoin `.ok`).
 * Kotlin pur : testé sur la JVM.
 */
class Store(val root: File) {
    private val usesFile = File(root, "uses.tsv")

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

    fun delete(id: String) {
        dir(id).deleteRecursively()
        synchronized(this) { writeUses(readUses().filter { it.model != id }) }
    }

    /** Octets déjà présents (reprise comprise), pour la barre de progression. */
    fun bytesPresent(model: ModelSpec): Long = model.files.sumOf { f ->
        val done = File(dir(model.id), f.path)
        when {
            done.exists() -> done.length()
            else -> File(dir(model.id), f.path + PART).let { if (it.exists()) it.length() else 0L }
        }
    }

    /** Télécharge (avec reprise) et vérifie tous les fichiers manquants. */
    fun download(model: ModelSpec, progress: Progress) {
        val d = dir(model.id).apply { mkdirs() }
        var before = 0L
        for (f in model.files) {
            val dst = File(d, f.path)
            dst.parentFile?.mkdirs()
            if (!(dst.exists() && dst.length() == f.size)) {
                dst.delete()
                val part = File(d, f.path + PART)
                fetch(f.url, part, f.size, { progress.stopped }) { progress.bytes(before + it) }
                if (progress.stopped) throw StoppedException()
                progress.verifying()
                val got = sha256(part)
                if (got != f.sha256) {
                    part.delete()
                    throw IOException("${f.path} : empreinte incorrecte, fichier effacé")
                }
                if (!part.renameTo(dst)) throw IOException("Impossible de renommer ${part.name}")
            }
            before += f.size
            progress.bytes(before)
        }
        markInstalled(model)
    }

    /** Relit tous les fichiers et compare leurs empreintes au catalogue ; renvoie ceux qui diffèrent. */
    fun verify(model: ModelSpec): List<String> =
        model.files.filter { f -> File(dir(model.id), f.path).let { !it.exists() || sha256(it) != f.sha256 } }.map { it.path }

    fun markInstalled(model: ModelSpec) {
        File(dir(model.id), OK).writeText(model.files.joinToString("") { "${it.sha256}  ${it.path}\n" })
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
        val conn = open(url, offset)
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK && offset > 0) { part.delete(); offset = 0 } // reprise refusée
            else if (code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK) throw IOException("Hugging Face a répondu $code")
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

    private fun open(start: String, offset: Long): HttpURLConnection {
        var url = URL(start)
        repeat(8) {
            if (url.protocol != "https" || !Catalog.isAllowedHost(url.host)) throw IOException("Hôte refusé : ${url.host}")
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.setRequestProperty("User-Agent", "Reserve")
            if (offset > 0) c.setRequestProperty("Range", "bytes=$offset-")
            when (c.responseCode) {
                301, 302, 303, 307, 308 -> {
                    val loc = c.getHeaderField("Location") ?: throw IOException("Redirection sans destination")
                    c.disconnect()
                    url = URL(url, loc)
                }
                else -> return c
            }
        }
        throw IOException("Trop de redirections")
    }

    companion object {
        const val OK = ".ok"
        const val PART = ".part"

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
