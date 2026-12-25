package com.didyme.reserve.store

import com.didyme.reserve.L
import com.didyme.reserve.catalog.ModelSpec
import com.didyme.reserve.catalog.ReplacedFile
import com.didyme.reserve.catalog.Replacement
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Où en est une copie : octets traités ; vrai quand il faut s'arrêter. */
interface Copying {
    fun bytes(done: Long)
    val stopped: Boolean
}

/**
 * Un modèle dans un seul fichier, pour le garder hors du téléphone ou le passer à un autre, sans
 * Hugging Face. C'est une archive tar : d'abord `reserve.json` (le manifeste : chaque fichier avec
 * sa taille, son empreinte et son URL d'origine), puis les fichiers sous `<id>/`. À l'import, chaque
 * fichier est vérifié contre l'empreinte attendue avant d'être rangé, comme un téléchargement.
 * Kotlin pur : testé sur la JVM.
 */
object Archive {
    const val MANIFEST = "reserve.json"
    const val FORMAT = "reserve-model"

    /** Ce que dit le manifeste d'un fichier ; [commit], [date], [title] si c'est une version remplacée. */
    data class Item(val path: String, val size: Long, val sha256: String, val url: String,
                    val commit: String? = null, val date: String? = null, val title: String? = null)

    data class Manifest(val id: String, val title: String, val exported: Long, val app: String, val files: List<Item>) {
        val size get() = files.sumOf { it.size }
    }

    fun fileName(model: ModelSpec) = "${model.id}.tar"

    // --- Export ------------------------------------------------------------------------------------

    /** Écrit [model] (installé, dans sa version actuelle) dans [out]. Chaque fichier est relu et vérifié en route. */
    fun export(store: Store, model: ModelSpec, out: OutputStream, app: String, now: Long, progress: Copying) {
        if (!store.isCurrent(model)) throw IOException(L("${model.title} n'est pas installé dans cette version", "${model.title} is not installed in this version"))
        val tar = TarWriter(out)
        val manifest = manifestJson(model, app, now).toString(1).toByteArray()
        tar.entry(MANIFEST, manifest.size.toLong(), now) { it.write(manifest) }
        var done = 0L
        val buf = ByteArray(1 shl 20)
        for (f in model.files) {
            val src = store.file(model, f.path) ?: throw IOException(L("Chemin refusé : ${f.path}", "Path refused: ${f.path}"))
            if (src.length() != f.size) throw IOException(L("${f.path} : taille inattendue, lancez « Vérifier à nouveau »", "${f.path}: unexpected size, run “Verify again”"))
            val md = MessageDigest.getInstance("SHA-256")
            tar.entry("${model.id}/${f.path}", f.size, src.lastModified()) { o ->
                FileInputStream(src).use { input ->
                    while (true) {
                        if (progress.stopped) throw StoppedException()
                        val n = input.read(buf); if (n < 0) break
                        md.update(buf, 0, n); o.write(buf, 0, n)
                        done += n; progress.bytes(done)
                    }
                }
            }
            if (hex(md.digest()) != f.sha256) throw IOException(L("${f.path} : empreinte incorrecte sur le téléphone, lancez « Vérifier à nouveau »", "${f.path}: wrong checksum on the phone, run “Verify again”"))
        }
        tar.finish()
    }

    fun manifestJson(model: ModelSpec, app: String, now: Long) = JSONObject().apply {
        put("format", FORMAT); put("version", 1)
        put("id", model.id); put("title", model.title)
        put("exported", now); put("app", app)
        val replaced = model.replacement?.files.orEmpty().associateBy { it.path }
        put("files", JSONArray().apply {
            model.files.forEach { f ->
                put(JSONObject().apply {
                    put("path", f.path); put("size", f.size); put("sha256", f.sha256); put("url", f.url)
                    replaced[f.path]?.let { r -> r.commit?.let { put("commit", it) }; r.date?.let { put("date", it) }; r.title?.let { put("title", it) } }
                })
            }
        })
    }

    // --- Import ------------------------------------------------------------------------------------

    /** Lit le manifeste (en tête d'archive d'ordinaire ; sinon on parcourt l'archive jusqu'à lui). */
    fun readManifest(input: InputStream): Manifest {
        val tar = TarReader(input)
        while (true) {
            val e = tar.next() ?: throw IOException(L("Ce fichier n'est pas une archive de Réserve (pas de $MANIFEST)", "This file is not a Réserve archive (no $MANIFEST)"))
            if (e.name == MANIFEST) {
                if (e.size > 4 shl 20) throw IOException(L("Manifeste trop grand", "Manifest too large"))
                return parseManifest(tar.body.readBytes().decodeToString())
            }
        }
    }

    fun parseManifest(json: String): Manifest {
        val o = try { JSONObject(json) } catch (e: Exception) { throw IOException(L("Manifeste illisible", "Unreadable manifest")) }
        if (o.optString("format") != FORMAT) throw IOException(L("Ce fichier n'est pas une archive de Réserve", "This file is not a Réserve archive"))
        if (o.optInt("version") > 1) throw IOException(L("Archive faite par une version plus récente de Réserve", "Archive made by a newer version of Réserve"))
        val fs = o.getJSONArray("files")
        return Manifest(o.getString("id"), o.optString("title"), o.optLong("exported"), o.optString("app"), (0 until fs.length()).map { i ->
            val f = fs.getJSONObject(i)
            val sha = f.getString("sha256")
            if (!sha.matches(Regex("[0-9a-f]{64}"))) throw IOException(L("Empreinte illisible dans le manifeste", "Unreadable checksum in the manifest"))
            Item(f.getString("path"), f.getLong("size"), sha, f.optString("url"),
                f.optString("commit").ifEmpty { null }, f.optString("date").ifEmpty { null }, f.optString("title").ifEmpty { null })
        })
    }

    /** Ce que donnerait l'import d'une archive, face au catalogue ([base]) et à la version en usage ([current]). */
    sealed class Plan {
        /** Modèle inconnu de cette version de Réserve. */
        data class Unknown(val id: String) : Plan()
        /** Pas les mêmes fichiers que le modèle du catalogue. */
        data class Mismatch(val why: String) : Plan()
        /** Déjà installé, dans cette version-là. */
        data object AlreadyThere : Plan()
        /** Même version que celle en usage : importer sans rien demander. */
        data class Same(val target: ModelSpec) : Plan()
        /** Autre version : demander. [verified] vrai si c'est celle du catalogue (on revient à elle). */
        data class Other(val target: ModelSpec, val changed: List<Pair<Item, com.didyme.reserve.catalog.ModelFile>>, val verified: Boolean) : Plan()
    }

    fun plan(m: Manifest, base: ModelSpec?, current: ModelSpec?, installedCurrent: Boolean): Plan {
        if (base == null || current == null) return Plan.Unknown(m.id)
        val items = m.files.associateBy { it.path }
        if (items.size != m.files.size || items.keys != base.files.map { it.path }.toSet()) {
            return Plan.Mismatch(L("L'archive ne contient pas les mêmes fichiers que ${base.title} au catalogue.", "The archive does not contain the same files as ${base.title} in the catalog."))
        }
        val target = base.copy(
            files = base.files.map { f -> items.getValue(f.path).let { i -> f.copy(sha256 = i.sha256, size = i.size, url = i.url.ifEmpty { f.url }) } },
            replacement = null,
        ).let { it.copy(sizeBytes = it.files.sumOf { f -> f.size }) }
        val sameAsCurrent = current.files.all { f -> items.getValue(f.path).let { it.sha256 == f.sha256 && it.size == f.size } }
        if (sameAsCurrent) return if (installedCurrent) Plan.AlreadyThere else Plan.Same(current)
        if (base.adapted) return Plan.Mismatch(L("L'archive contient une autre version de ${base.title}. Réserve adapte ce modèle elle-même et ne garde que la version vérifiée.", "The archive contains another version of ${base.title}. Réserve adapts this model itself and only keeps the verified version."))
        val changed = current.files.mapNotNull { f -> items.getValue(f.path).takeIf { it.sha256 != f.sha256 || it.size != f.size }?.let { it to f } }
        val verified = base.files.all { f -> items.getValue(f.path).sha256 == f.sha256 }
        return Plan.Other(target, changed, verified)
    }

    /** La version remplacée qu'on enregistre en acceptant [m] (null : c'est celle du catalogue). */
    fun replacement(m: Manifest, base: ModelSpec, now: Long): Replacement? {
        val baseFiles = base.files.associateBy { it.path }
        val files = m.files.filter { it.sha256 != baseFiles.getValue(it.path).sha256 }.map { i ->
            ReplacedFile(i.path, baseFiles.getValue(i.path).sha256, i.sha256, i.size, i.url.ifEmpty { baseFiles.getValue(i.path).url }, i.commit, i.date, i.title)
        }
        return if (files.isEmpty()) null else Replacement(base.id, now, "fichier", files)
    }

    /**
     * Range les fichiers de l'archive pour [model] (la version qu'on importe, déjà acceptée).
     * Un fichier déjà là dans la bonne version est sauté ; chacun est vérifié avant d'être rangé.
     */
    fun import(store: Store, model: ModelSpec, input: InputStream, progress: Copying) {
        val tar = TarReader(input)
        val wanted = model.files.associateBy { "${model.id}/${it.path}" }
        val dir = store.dir(model.id).apply { mkdirs() }
        val ledger = store.ledger(model.id)
        val seen = HashSet<String>()
        var done = 0L
        val buf = ByteArray(1 shl 20)
        try {
            while (true) {
                val e = tar.next() ?: break
                val f = wanted[e.name] ?: continue // manifeste, ou fichier en trop : ignoré
                if (!seen.add(f.path)) continue
                if (e.size != f.size) throw IOException(L("${f.path} : taille différente du manifeste", "${f.path}: size differs from the manifest"))
                if (store.isDone(model, f, ledger)) { done += f.size; progress.bytes(done); continue }
                val part = File(dir, f.path + Store.PART).apply { parentFile?.mkdirs(); delete() }
                val md = MessageDigest.getInstance("SHA-256")
                part.outputStream().use { out ->
                    while (true) {
                        if (progress.stopped) throw StoppedException()
                        val n = tar.body.read(buf); if (n < 0) break
                        md.update(buf, 0, n); out.write(buf, 0, n)
                        done += n; progress.bytes(done)
                    }
                }
                store.accept(model, f, part, hex(md.digest()))
            }
        } finally {
            store.discardParts(model)
        }
        val missing = model.files.filterNot { store.isDone(model, it, ledger?.let { store.ledger(model.id) }) }
        if (missing.isNotEmpty()) throw IOException(L("Archive incomplète : ${missing.size} fichier(s) manquant(s), dont ${missing.first().path}", "Incomplete archive: ${missing.size} missing file(s), including ${missing.first().path}"))
        store.markInstalled(model)
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}
