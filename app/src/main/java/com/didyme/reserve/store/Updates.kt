package com.didyme.reserve.store

import com.didyme.reserve.L
import com.didyme.reserve.catalog.ModelFile
import com.didyme.reserve.catalog.ModelSpec
import com.didyme.reserve.catalog.ReplacedFile
import com.didyme.reserve.catalog.Replacement
import org.json.JSONArray
import java.io.IOException
import java.net.URI
import java.security.MessageDigest

/**
 * Un fichier d'un modèle tel qu'il est aujourd'hui sur la branche principale de son dépôt, s'il a
 * changé depuis la révision épinglée. [sha256] et [size] null : le fichier a été retiré du dépôt.
 */
data class FileChange(
    val file: ModelFile,
    val sha256: String?,
    val size: Long?,
    val url: String?,
    val commit: String?,
    val date: String?,
    val title: String?,
) {
    val removed get() = sha256 == null
}

/**
 * Y a-t-il, sur Hugging Face, une version plus récente que celle qu'on télécharge ? Deux appels
 * légers par dépôt (`paths-info`, sans rien télécharger des gros fichiers) : l'état des fichiers à
 * la révision épinglée et sur `main`. Un fichier a changé si son identifiant git diffère ; sa
 * nouvelle empreinte SHA-256 est celle que Hugging Face annonce (fichiers LFS), ou, pour un petit
 * fichier texte, calculée en le téléchargeant.
 */
object Updates {
    /** Plus gros petit fichier (non LFS) qu'on accepte de télécharger pour en calculer l'empreinte. */
    private const val SMALL = 64L shl 20

    /** Les fichiers de [model] qui ont changé sur `main` ; vide si c'est la dernière version. */
    fun check(model: ModelSpec): List<FileChange> {
        // La retouche ne vaut que pour l'original épinglé : une autre version arrivera avec Réserve.
        if (model.adapted || model.loose) return emptyList()
        val changes = ArrayList<FileChange>()
        for ((key, files) in model.files.groupBy { locate(it.url).let { l -> l.repo to l.rev } }) {
            val (repo, rev) = key
            val paths = files.map { locate(it.url).path }
            val now = info(repo, "main", paths, expand = true)
            val pinned = if (rev == "main") emptyMap() else info(repo, rev, paths, expand = false)
            changes += diff(files, pinned, now) { repo }
        }
        return changes.map { c -> if (c.sha256 == SMALL_FILE) c.copy(sha256 = hashSmall(c.url!!)) else c }
            .filterNot { it.sha256 == it.file.sha256 && it.size == it.file.size } // même contenu, autre commit
    }

    /** Ce que `paths-info` dit d'un fichier : identifiant git, empreinte LFS, taille, dernier commit. */
    data class Info(val oid: String, val lfs: String?, val size: Long, val commit: String?, val date: String?, val title: String?)

    /** Comparaison pure (testée sur la JVM) : épinglé ([pinned], vide si on suit `main`) contre `main`. */
    fun diff(files: List<ModelFile>, pinned: Map<String, Info>, now: Map<String, Info>, repo: () -> String): List<FileChange> = files.mapNotNull { f ->
        val path = locate(f.url).path
        val cur = now[path] ?: return@mapNotNull FileChange(f, null, null, null, null, null, null)
        val old = pinned[path]
        val same = if (old != null) old.oid == cur.oid else cur.lfs == f.sha256 && cur.size == f.size
        if (same) return@mapNotNull null
        val commit = cur.commit ?: "main"
        val url = "https://huggingface.co/${repo()}/resolve/$commit/" + encodePath(path)
        FileChange(f, cur.lfs ?: SMALL_FILE.takeIf { cur.size <= SMALL } ?: throw IOException(L("$path : nouvelle version trop grande pour être vérifiée", "$path: new version too large to be verified")),
            cur.size, url, cur.commit, cur.date, cur.title)
    }

    fun parseInfo(json: String): Map<String, Info> {
        val a = JSONArray(json)
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("type") == "file" }.associate { o ->
            val c = o.optJSONObject("lastCommit")
            o.getString("path") to Info(
                o.getString("oid"), o.optJSONObject("lfs")?.getString("oid"), o.getLong("size"),
                c?.optString("id")?.ifEmpty { null }, c?.optString("date")?.ifEmpty { null }, c?.optString("title")?.trim()?.ifEmpty { null },
            )
        }
    }

    /** La version qu'on accepte : une ligne par fichier changé, avec ce que l'auteur en a dit. */
    fun replacement(base: ModelSpec, current: ModelSpec, changes: List<FileChange>, now: Long): Replacement {
        val baseSha = base.files.associate { it.path to it.sha256 }
        val kept = current.replacement?.files.orEmpty().associateBy { it.path }.toMutableMap()
        for (c in changes) {
            val path = c.file.path
            kept[path] = ReplacedFile(path, baseSha.getValue(path), c.sha256!!, c.size!!, c.url!!, c.commit, c.date, c.title)
        }
        return Replacement(base.id, now, "huggingface", kept.values.filter { it.sha256 != it.from })
    }

    /** « https://huggingface.co/o/r/resolve/<rev>/a/b c.bin » → dépôt, révision, chemin décodé. */
    data class Location(val repo: String, val rev: String, val path: String)

    fun locate(url: String): Location {
        val seg = URI(url).path.trimStart('/').split('/', limit = 5)
        require(seg.size == 5 && seg[2] == "resolve") { "URL inattendue : $url" }
        return Location("${seg[0]}/${seg[1]}", seg[3], seg[4])
    }

    private fun encodePath(path: String) = path.split('/').joinToString("/") { URI(null, null, it, null).rawPath }

    private fun info(repo: String, rev: String, paths: List<String>, expand: Boolean): Map<String, Info> =
        paths.chunked(100).fold(emptyMap()) { acc, chunk ->
            val form = chunk.map { "paths" to it } + if (expand) listOf("expand" to "true") else emptyList()
            acc + parseInfo(Net.post("https://huggingface.co/api/models/$repo/paths-info/$rev", form))
        }

    private fun hashSmall(url: String): String {
        val c = Net.get(url, timeout = 30_000)
        try {
            if (c.responseCode != 200) throw IOException(L("Hugging Face a répondu ${c.responseCode}", "Hugging Face answered ${c.responseCode}"))
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            c.inputStream.use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    total += n; if (total > SMALL) throw IOException(L("Fichier trop grand", "File too large"))
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        } finally {
            c.disconnect()
        }
    }

    /** Marque provisoire : empreinte à calculer en téléchargeant le petit fichier. */
    private const val SMALL_FILE = "?"
}
