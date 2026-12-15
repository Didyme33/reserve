package com.didyme.reserve.catalog

import org.json.JSONArray

/** Un fichier d'un modèle : rôle (pour le moteur), chemin relatif, URL, taille et empreinte attendues. */
data class ModelFile(val role: String, val path: String, val url: String, val size: Long, val sha256: String)

/**
 * Un modèle du catalogue (`assets/catalog.json`, généré par `gen_catalog.py` dans Verbatim).
 * [kind] : « asr » (transcription), « mt » (traduction : [languages] = source puis cible),
 * « tts » (voix), « tts-data » (prononciation commune aux voix), « llm » (modèle de langage).
 */
data class ModelSpec(
    val id: String,
    val name: String,
    val kind: String,
    val engine: String,
    val languages: List<String>,
    val sizeBytes: Long,
    val files: List<ModelFile>,
    /** Version acceptée à la place de celle du catalogue (null : la version vérifiée). */
    val replacement: Replacement? = null,
) {
    val group: Group get() = Group.of(kind)

    /** Le dépôt Hugging Face d'où vient le modèle (« litert-community/gemma-4-E2B-it-litert-lm »). */
    val source: String get() = files.firstOrNull()?.url?.let(Catalog::repoOf) ?: ""

    /** Nom affiché : les paires de traduction et les voix sont dites en clair. */
    val title: String get() = when (kind) {
        "mt" -> "${langName(languages[0])} → ${langName(languages[1]).lowercase()}"
        "tts" -> "Voix ${langAdj(languages.first())} · ${name.substringBefore(" · ")}"
        "asr" -> if (id.startsWith("kroko")) "Kroko · ${langName(languages[0]).lowercase()} en direct" else name
        else -> name
    }

    /** Moteur et précision, sous le nom. */
    val subtitle: String get() = when (kind) {
        "mt" -> "Bergamot"
        "tts" -> "Piper · ${name.substringAfter(" · ", "")}".trimEnd(' ', '·')
        "llm" -> when (engine) { "litert" -> "LiteRT-LM · 11 langues"; else -> "llama.cpp · 11 langues" }
        "asr" -> if (id.startsWith("kroko")) "dictée en direct" else if (languages.size == 1) langName(languages[0]) else "${languages.size} langues"
        else -> ""
    }
}

/** Les rubriques de l'accueil, dans l'ordre. */
enum class Group(val label: String) {
    AI("IA"), SPEECH("Dictée et transcription"), TRANSLATION("Traduction"), VOICE("Voix");

    companion object {
        fun of(kind: String) = when (kind) {
            "llm" -> AI
            "asr" -> SPEECH
            "mt" -> TRANSLATION
            else -> VOICE
        }
    }
}

object Catalog {
    fun parse(json: String): List<ModelSpec> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val langs = o.getJSONArray("languages")
            val files = o.getJSONArray("files")
            ModelSpec(
                id = o.getString("id"),
                name = o.getString("name"),
                kind = o.optString("kind", "asr"),
                engine = o.getString("engine"),
                languages = (0 until langs.length()).map { langs.getString(it) },
                sizeBytes = o.getLong("sizeBytes"),
                files = (0 until files.length()).map {
                    val f = files.getJSONObject(it)
                    ModelFile(f.getString("role"), f.getString("path"), f.getString("url"), f.getLong("size"), f.getString("sha256"))
                },
            )
        }
    }

    /** « https://huggingface.co/<owner>/<repo>/resolve/… » → « owner/repo ». */
    fun repoOf(url: String): String {
        val p = url.substringAfter("://").split('/')
        return if (p.size >= 3) "${p[1]}/${p[2]}" else ""
    }

    /** Seuls hôtes contactés : Hugging Face et son réseau de distribution. */
    fun isAllowedHost(host: String) =
        host == "huggingface.co" || host.endsWith(".huggingface.co") || host.endsWith(".hf.co")
}

private val NAMES = mapOf(
    "fr" to "Français", "en" to "Anglais", "es" to "Espagnol", "de" to "Allemand", "it" to "Italien", "pt" to "Portugais",
    "nl" to "Néerlandais", "pl" to "Polonais", "cs" to "Tchèque", "uk" to "Ukrainien", "ru" to "Russe",
)
private val ADJ = mapOf(
    "fr" to "française", "en" to "anglaise", "es" to "espagnole", "de" to "allemande", "it" to "italienne", "pt" to "portugaise",
    "nl" to "néerlandaise", "pl" to "polonaise", "cs" to "tchèque", "uk" to "ukrainienne", "ru" to "russe",
)

fun langName(code: String) = NAMES[code] ?: code
fun langAdj(code: String) = ADJ[code] ?: code
