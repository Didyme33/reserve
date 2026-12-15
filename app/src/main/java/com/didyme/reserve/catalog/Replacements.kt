package com.didyme.reserve.catalog

import org.json.JSONArray
import org.json.JSONObject

/**
 * Un fichier dont on a accepté une autre version que celle du catalogue : son empreinte au
 * catalogue ([from]), la nouvelle ([sha256], [size]), d'où la prendre ([url], épinglée sur
 * [commit]) et ce que l'auteur en a dit ([date] ISO, [title]).
 */
data class ReplacedFile(
    val path: String,
    val from: String,
    val sha256: String,
    val size: Long,
    val url: String,
    val commit: String? = null,
    val date: String? = null,
    val title: String? = null,
)

/**
 * Une version acceptée en connaissance de cause, pour un modèle : le [source] est « huggingface »
 * (nouvelle version publiée) ou « fichier » (importée d'une archive), [accepted] la date du choix.
 */
data class Replacement(val model: String, val accepted: Long, val source: String, val files: List<ReplacedFile>) {
    /** Date de publication la plus récente des fichiers remplacés (« 2026-12-14 »), si connue. */
    val published: String? get() = files.mapNotNull { it.date?.take(10) }.maxOrNull()
    val note: String? get() = files.firstNotNullOfOrNull { it.title }
}

/** Les versions remplacées, rangées dans `replaced.json`, et leur application au catalogue. Kotlin pur. */
object Replacements {

    /**
     * Le catalogue tel qu'on s'en sert : chaque fichier remplacé prend sa nouvelle empreinte, taille
     * et URL. Un remplacement devenu sans objet est ignoré : le catalogue a changé depuis (l'empreinte
     * [ReplacedFile.from] n'y est plus), ou il contient déjà la nouvelle version.
     */
    fun apply(base: List<ModelSpec>, all: Map<String, Replacement>): List<ModelSpec> = base.map { m ->
        val r = all[m.id]?.takeIf { stillApplies(m, it) } ?: return@map m
        val byPath = r.files.associateBy { it.path }
        val files = m.files.map { f -> byPath[f.path]?.let { f.copy(sha256 = it.sha256, size = it.size, url = it.url) } ?: f }
        m.copy(files = files, sizeBytes = files.sumOf { it.size }, replacement = r)
    }

    fun stillApplies(m: ModelSpec, r: Replacement): Boolean {
        if (r.files.isEmpty()) return false
        val cat = m.files.associateBy { it.path }
        return r.files.all { rf -> cat[rf.path]?.sha256 == rf.from } && r.files.any { it.sha256 != it.from }
    }

    fun parse(json: String): Map<String, Replacement> {
        if (json.isBlank()) return emptyMap()
        val o = JSONObject(json)
        return o.keys().asSequence().associateWith { id ->
            val r = o.getJSONObject(id)
            val fs = r.getJSONArray("files")
            Replacement(id, r.getLong("accepted"), r.optString("source", "huggingface"), (0 until fs.length()).map { i ->
                val f = fs.getJSONObject(i)
                ReplacedFile(
                    f.getString("path"), f.getString("from"), f.getString("sha256"), f.getLong("size"), f.getString("url"),
                    f.optString("commit").ifEmpty { null }, f.optString("date").ifEmpty { null }, f.optString("title").ifEmpty { null },
                )
            })
        }
    }

    fun toJson(all: Map<String, Replacement>): String {
        val o = JSONObject()
        for ((id, r) in all) o.put(id, JSONObject().apply {
            put("accepted", r.accepted)
            put("source", r.source)
            put("files", JSONArray().apply { r.files.forEach { put(fileJson(it)) } })
        })
        return o.toString(1)
    }

    fun fileJson(f: ReplacedFile) = JSONObject().apply {
        put("path", f.path); put("from", f.from); put("sha256", f.sha256); put("size", f.size); put("url", f.url)
        f.commit?.let { put("commit", it) }; f.date?.let { put("date", it) }; f.title?.let { put("title", it) }
    }
}
