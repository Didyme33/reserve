package com.didyme.reserve.catalog

import com.didyme.reserve.L
import com.didyme.reserve.Lang
import org.json.JSONArray

/** Un fichier d'un modèle : rôle (pour le moteur), chemin relatif, URL, taille et empreinte attendues. */
data class ModelFile(val role: String, val path: String, val url: String, val size: Long, val sha256: String, val adapt: Adapt? = null) {
    /** Ce qu'il faut télécharger pour l'avoir : lui-même, son original, ou rien (tout est dans l'APK). */
    val fetchSize: Long get() = adapt?.size ?: size

    /** Refait chaque semaine par son auteur (la carte) : taille indicative, et contrôle par les sommes que porte le fichier. */
    val loose: Boolean get() = sha256.isEmpty()
}

/**
 * Un fichier que Réserve adapte sur le téléphone : on télécharge l'original ([size], [sha256] ; taille
 * nulle s'il n'y a rien à télécharger), puis on lui applique la retouche [asset], livrée dans l'APK.
 * La taille et l'empreinte du [ModelFile] sont celles du résultat.
 */
data class Adapt(val asset: String, val size: Long, val sha256: String)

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
    /** Fait pour une seule puce (« Tensor G6 ») ; null : pour tous les téléphones. */
    val soc: String? = null,
    /** Version acceptée à la place de celle du catalogue (null : la version vérifiée). */
    val replacement: Replacement? = null,
) {
    val group: Group get() = Group.of(kind)

    /** Adapté sur le téléphone : une autre version de l'original ne conviendrait pas à la retouche. */
    val adapted: Boolean get() = files.any { it.adapt != null }

    /** Des fichiers sans version épinglée : on les renouvelle quand on veut, ils ne s'exportent pas. */
    val loose: Boolean get() = files.any { it.loose }

    /** Le dépôt Hugging Face d'où vient le modèle (« litert-community/gemma-4-E2B-it-litert-lm »). */
    val source: String get() = if (kind == "map") "OpenStreetMap · BRouter" else files.firstOrNull()?.url?.let(Catalog::repoOf) ?: ""

    /** Nom affiché : les paires de traduction et les voix sont dites en clair. */
    val title: String get() = when (kind) {
        "mt" -> "${langName(languages[0])} → " + langName(languages[1]).let { if (Lang.french) it.lowercase() else it }
        "tts" -> L("Voix ${langAdj(languages.first())}", "${langName(languages.first())} voice") + " · ${name.substringBefore(" · ")}"
        "asr" -> if (id.startsWith("kroko")) L("Kroko · ${langName(languages[0]).lowercase()} en direct", "Kroko · live ${langName(languages[0])}") else name
        "map" -> L("Carte de France", "Map of France")
        else -> name
    }

    /** Moteur et précision, sous le nom. */
    val subtitle: String get() = when (kind) {
        "mt" -> "Bergamot"
        "tts" -> (if (engine == "pocket") "Pocket TTS" else "Piper") + " · ${name.substringAfter(" · ", "")}".trimEnd(' ', '·')
        "llm" -> if (soc != null) L("Tensor G6 · pour Glyphe, Touche, Verbatim et Alizée", "Tensor G6 · for Glyphe, Touche, Verbatim and Alizée") else when (engine) { "litert" -> "LiteRT-LM"; else -> "llama.cpp" } + L(" · ${languages.size} langues", " · ${languages.size} languages")
        "asr" -> if (id.startsWith("kroko")) L("dictée en direct", "live dictation") else if (languages.size == 1) langName(languages[0]) else L("${languages.size} langues", "${languages.size} languages")
        "map" -> L("routes hors ligne, pour Alizée", "offline routes, for Alizée")
        else -> ""
    }
}

/** Les rubriques de l'accueil, dans l'ordre. */
enum class Group(private val fr: String, private val en: String) {
    AI("IA", "AI"), SPEECH("Dictée et transcription", "Dictation and transcription"), TRANSLATION("Traduction", "Translation"), VOICE("Voix", "Voices"), MAP("Carte", "Map");

    val label: String get() = L(fr, en)

    companion object {
        fun of(kind: String) = when (kind) {
            "llm" -> AI
            "asr" -> SPEECH
            "mt" -> TRANSLATION
            "map" -> MAP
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
                    ModelFile(f.getString("role"), f.getString("path"), f.getString("url"), f.getLong("size"), f.getString("sha256"),
                        f.optJSONObject("adapt")?.let { a -> Adapt(a.getString("asset"), a.optLong("size"), a.optString("sha256")) })
                },
                soc = o.optString("soc").ifEmpty { null },
            )
        }
    }

    /** Sans les modèles faits pour une autre puce que [soc] (`Build.SOC_MODEL`) : ils n'y marcheraient pas. */
    fun forDevice(all: List<ModelSpec>, soc: String) = all.filter { it.soc == null || it.soc == soc }

    /** « https://huggingface.co/<owner>/<repo>/resolve/… » → « owner/repo ». */
    fun repoOf(url: String): String {
        val p = url.substringAfter("://").split('/')
        return if (p.size >= 3) "${p[1]}/${p[2]}" else ""
    }

    /** Seuls hôtes contactés pour les fichiers : Hugging Face et son réseau de distribution, et brouter.de pour la carte. */
    fun isAllowedHost(host: String) =
        host == "brouter.de" || host == "huggingface.co" || host.endsWith(".huggingface.co") || host.endsWith(".hf.co")
}

private val NAMES_EN = mapOf(
    "fr" to "French", "en" to "English", "es" to "Spanish", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
    "nl" to "Dutch", "pl" to "Polish", "cs" to "Czech", "sk" to "Slovak", "uk" to "Ukrainian", "ru" to "Russian", "zh" to "Chinese",
)
private val NAMES = mapOf(
    "fr" to "Français", "en" to "Anglais", "es" to "Espagnol", "de" to "Allemand", "it" to "Italien", "pt" to "Portugais",
    "nl" to "Néerlandais", "pl" to "Polonais", "cs" to "Tchèque", "sk" to "Slovaque", "uk" to "Ukrainien", "ru" to "Russe", "zh" to "Chinois",
)
private val ADJ = mapOf(
    "fr" to "française", "en" to "anglaise", "es" to "espagnole", "de" to "allemande", "it" to "italienne", "pt" to "portugaise",
    "nl" to "néerlandaise", "pl" to "polonaise", "cs" to "tchèque", "sk" to "slovaque", "uk" to "ukrainienne", "ru" to "russe", "zh" to "chinoise",
)

fun langName(code: String) = (if (Lang.french) NAMES else NAMES_EN)[code] ?: code
fun langAdj(code: String) = ADJ[code] ?: code
