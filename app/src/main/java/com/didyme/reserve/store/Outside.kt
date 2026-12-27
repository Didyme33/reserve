package com.didyme.reserve.store

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipInputStream

/**
 * Ce qu'Alizée ne peut pas trouver sur le téléphone : une émission et ses épisodes dans le catalogue public de Deezer,
 * le fichier public des stations-service, et les commerces dans l'annuaire public des entreprises. Trois hôtes, en HTTPS, sans redirection, sans compte ni cookie.
 * Copie identique dans la version autonome d'Alizée (engine/Outside.kt), au paquet près.
 */
object Outside {
    const val DEEZER = "api.deezer.com"
    const val FUEL = "donnees.roulez-eco.fr"
    const val FIRMS = "recherche-entreprises.api.gouv.fr"
    /** L'ordre des carburants dans le fichier rangé. */
    val FUELS = listOf("Gazole", "SP95", "E10", "SP98", "E85", "GPLc")

    fun isAllowed(url: URL) = url.protocol == "https" && (url.host == DEEZER || url.host == FUEL || url.host == FIRMS) && url.port == -1 && url.userInfo == null

    private fun <T> get(address: String, agent: String, timeout: Int, f: (InputStream) -> T): T {
        val url = URL(address); if (!isAllowed(url)) throw IOException("Hôte refusé : ${url.host}")
        val c = url.openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false; c.connectTimeout = 6_000; c.readTimeout = timeout; c.setRequestProperty("User-Agent", agent)
            if (c.responseCode != 200) throw IOException("${url.host} a répondu ${c.responseCode}")
            return c.inputStream.use(f)
        } finally { c.disconnect() }
    }

    /** Au plus [max] octets : une réponse sans fin ne remplit ni la mémoire ni le téléphone. */
    private class Capped(s: InputStream, private var left: Long) : FilterInputStream(s) {
        private fun took(n: Int) = n.also { if (it > 0) { left -= it; if (left < 0) throw IOException("Réponse trop longue") } }
        override fun read(): Int = super.read().also { if (it >= 0) took(1) }
        override fun read(b: ByteArray, off: Int, len: Int) = took(super.read(b, off, len))
    }

    private fun data(address: String, agent: String): JSONArray {
        val o = JSONObject(get(address, agent, 8_000) { Capped(it, 2_000_000).readBytes().decodeToString() })
        // Deezer répond 200 même en cas d'erreur.
        o.optJSONObject("error")?.let { throw IOException("Deezer : ${it.optString("message")}") }
        return o.optJSONArray("data") ?: JSONArray()
    }

    /** Les émissions qui répondent à [words] : `[{id, title, fans}]`. */
    fun shows(words: String, agent: String): String = shows(data("https://$DEEZER/search/podcast?limit=10&q=" + URLEncoder.encode(words.take(120), "UTF-8"), agent))
    internal fun shows(a: JSONArray) = JSONArray().apply {
        for (i in 0 until a.length()) a.getJSONObject(i).let { x -> if (x.optBoolean("available", true)) put(JSONObject().put("id", x.getLong("id")).put("title", x.getString("title")).put("fans", x.optLong("fans"))) }
    }.toString()

    /** Les derniers épisodes de l'émission [show] : `[{id, title, date, seconds}]`, du plus récent au plus ancien. */
    fun episodes(show: Long, agent: String): String = episodes(data("https://$DEEZER/podcast/$show/episodes?limit=20", agent))
    internal fun episodes(a: JSONArray): String {
        val l = (0 until a.length()).map { a.getJSONObject(it) }.sortedByDescending { it.optString("release_date") }
        return JSONArray(l.map { JSONObject().put("id", it.getLong("id")).put("title", it.getString("title")).put("date", it.optString("release_date")).put("seconds", it.optInt("duration")) }).toString()
    }

    /** Les commerces ouverts qui répondent à [words] (nom et ville) : `[{names, town, line, lat, lon}]`. Seuls ces mots partent. */
    fun firms(words: String, agent: String): String = firms(JSONObject(get("https://$FIRMS/search?per_page=25&minimal=true&include=siege,matching_etablissements&q=" + URLEncoder.encode(words.take(120), "UTF-8"), agent, 8_000) { Capped(it, 2_000_000).readBytes().decodeToString() }))
    internal fun firms(o: JSONObject) = JSONArray().apply {
        val l = o.optJSONArray("results") ?: JSONArray()
        for (i in 0 until l.length()) { val f = l.getJSONObject(i); val all = f.optJSONArray("matching_etablissements") ?: continue
            fun JSONObject.word(k: String) = if (isNull(k)) "" else optString(k)
            for (j in 0 until all.length()) { val e = all.getJSONObject(j); val la = e.word("latitude").toDoubleOrNull(); val lo = e.word("longitude").toDoubleOrNull()
                if (e.word("etat_administratif") != "A" || la == null || lo == null) continue
                val signs = e.optJSONArray("liste_enseignes"); val names = ((0 until (signs?.length() ?: 0)).map { signs!!.optString(it) } + e.word("nom_commercial")).filter { it.isNotBlank() }
                    // Sans enseigne, c'est l'entreprise qui donne le nom : « SAVEURS YL (SULTAN GRILL) (SYL) » en porte trois.
                    .ifEmpty { f.word("nom_complet").split('(', ')').map { it.trim() }.filter { it.isNotEmpty() } }.distinct()
                val a = e.word("adresse"); val at = Regex("\\b\\d{5} ").findAll(a).lastOrNull()
                put(JSONObject().put("names", JSONArray(names)).put("town", e.word("libelle_commune").ifEmpty { at?.let { a.substring(it.range.last + 1) }.orEmpty() }).put("line", (if (at == null) a else a.substring(0, at.range.first)).trim()).put("lat", la).put("lon", lo)) } }
    }.toString()

    /** Télécharge le fichier des stations et le range dans [to], une ligne par station ; rend leur nombre. */
    fun stations(to: File, agent: String): Int = get("https://$FUEL/opendata/instantane", agent, 20_000) { stations(it, to) }
    internal fun stations(zip: InputStream, to: File): Int {
        val part = File(to.path + ".part"); var n = 0
        try {
            ZipInputStream(Capped(zip, 20_000_000)).use { z ->
                var e = z.nextEntry; while (e != null && !e.name.endsWith(".xml")) e = z.nextEntry
                if (e == null) throw IOException("Fichier des stations illisible")
                val s = BufferedInputStream(Capped(z, 80_000_000)); s.mark(200); val top = ByteArray(100); s.read(top); s.reset()
                val code = if (top.toString(Charsets.ISO_8859_1).contains("utf-8", true)) Charsets.UTF_8 else Charsets.ISO_8859_1
                part.bufferedWriter().use { w -> read(s.reader(code)) { w.write(it); w.write("\n"); n++ } }
            }
            // Un fichier vide ou tronqué ne remplace pas le bon.
            if (n < 1000) throw IOException("Fichier des stations incomplet")
            if (!part.renameTo(to)) throw IOException("Écriture impossible")
        } finally { part.delete() }
        return n
    }

    /**
     * `latitude|longitude|autoroute (A)|adresse|code postal|ville|` puis, par carburant de [FUELS], `prix@jour` ou rien.
     * Une lecture au fil de l'eau, sans analyseur XML : celui d'Android est lent sur ces 12 Mo, et se trompe d'encodage.
     */
    internal fun read(from: java.io.Reader, line: (String) -> Unit) {
        val price = arrayOfNulls<String>(FUELS.size); val out = HashSet<Int>(); var head = ""; var road = ""; var town = ""; var whole = false
        fun attr(tag: String, k: String): String { val i = tag.indexOf(" $k=\""); if (i < 0) return ""; val a = i + k.length + 3; val b = tag.indexOf('"', a); return if (b < 0) "" else tag.substring(a, b) }
        fun tag(t: String, before: StringBuilder) {
            when {
                t.startsWith("prix ") -> FUELS.indexOf(attr(t, "nom")).let { if (it >= 0) price[it] = attr(t, "valeur") + "@" + attr(t, "maj").take(10) }
                // En panne en ce moment : le prix affiché ne sert à rien.
                t.startsWith("rupture ") -> if (attr(t, "fin").isEmpty()) FUELS.indexOf(attr(t, "nom")).let { if (it >= 0) out += it }
                t.startsWith("pdv ") -> { head = t; road = ""; town = ""; price.fill(null); out.clear() }
                t == "/adresse" -> road = clean(before); t == "/ville" -> town = clean(before)
                t == "/pdv_liste" -> whole = true
                t == "/pdv" -> {
                    // Les positions du fichier sont en cent-millièmes de degré.
                    val la = attr(head, "latitude").toDoubleOrNull(); val lo = attr(head, "longitude").toDoubleOrNull()
                    fun deg(x: Double) = (Math.round(x) / 100_000.0).toString()
                    if (la != null && lo != null) line(listOf(deg(la), deg(lo), if (attr(head, "pop") == "A") "A" else "", road, clean(attr(head, "cp")), town).joinToString("|") + "|" + price.withIndex().joinToString("|") { (i, p) -> if (i in out) "" else p.orEmpty() })
                }
            }
        }
        val b = CharArray(32_768); val cur = StringBuilder(); val text = StringBuilder(); var inside = false
        while (true) {
            val n = from.read(b); if (n < 0) break
            var i = 0
            while (i < n) {
                val stop = if (inside) '>' else '<'; var j = i; while (j < n && b[j] != stop) j++
                val s = if (inside) cur else text; if (s.length < 4_000) s.append(b, i, minOf(j - i, 4_000))
                if (j < n) { if (inside) { tag(cur.toString(), text); cur.setLength(0); text.setLength(0) }; inside = !inside }
                i = j + 1
            }
        }
        if (!whole) throw IOException("Fichier des stations incomplet")
    }

    /** Une ligne propre : ni barre ni retour, et les signes que le XML écrit en code (« &#8217; »). */
    private val CODE = Regex("&(#x?[0-9a-fA-F]{1,6}|amp|lt|gt|quot|apos);"); private val GAP = Regex("[|\\s]+")
    private fun clean(s: CharSequence) = (if ('&' !in s) s.toString() else CODE.replace(s) { m ->
        val c = m.groupValues[1]
        when (c) { "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"
            else -> (if (c.startsWith("#x")) c.drop(2).toIntOrNull(16) else c.drop(1).toIntOrNull())?.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) }.orEmpty() }
    }).let { if ('|' in it || '\n' in it || "  " in it || '\t' in it) GAP.replace(it, " ") else it }.trim()
}
