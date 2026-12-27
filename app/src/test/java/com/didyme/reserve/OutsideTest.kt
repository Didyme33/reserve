package com.didyme.reserve

import com.didyme.reserve.store.Outside
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OutsideTest {
    private val dir = File.createTempFile("outside", "").let { it.delete(); it.mkdirs(); it.deleteOnExit(); it }

    @Test fun hosts() {
        for (u in listOf("https://api.deezer.com/search/podcast?q=a", "https://donnees.roulez-eco.fr/opendata/instantane")) assertTrue(u, Outside.isAllowed(URL(u)))
        for (u in listOf("http://api.deezer.com/", "https://api.deezer.com.evil.com/", "https://api.deezer.com@evil.com/", "https://www.deezer.com/", "https://api.deezer.com:8443/", "https://huggingface.co/")) assertFalse(u, Outside.isAllowed(URL(u)))
    }

    private fun zip(stations: Int, body: String) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("Prix.xml")); z.write(("<?xml version=\"1.0\" encoding=\"ISO-8859-1\" standalone=\"yes\"?><pdv_liste>" + body.repeat(stations) + "</pdv_liste>").toByteArray(Charsets.ISO_8859_1)) }
    }.toByteArray()

    @Test fun stationsFile() {
        val one = """<pdv id="1" latitude="4482600.4" longitude="-55600" cp="33800" pop="R"><adresse>12 quai | de la  Souys &#8217;</adresse><ville>Bègles</ville><services><service>DAB</service></services>
            <prix nom="Gazole" id="1" maj="2026-12-26 07:45:06" valeur="1.919"/><prix nom="E10" id="5" maj="2026-12-20 07:45:06" valeur="1.831"/><prix nom="SP98" id="6" maj="2026-12-20 07:45:06" valeur="1.9"/>
            <rupture nom="SP98" id="6" debut="2026-12-25 07:00:00" fin="" type="temporaire"/><rupture nom="E10" debut="2026-12-01 07:00:00" fin="2026-12-02 07:00:00"/></pdv>"""
        val f = File(dir, "s.txt")
        assertEquals(1200, Outside.stations(ByteArrayInputStream(zip(1200, one)), f))
        assertEquals("44.826|-0.556||12 quai de la Souys ’|33800|Bègles|1.919@2026-12-26||1.831@2026-12-20|||", f.readLines().first())
        // Un fichier trop court, coupé ou illisible ne remplace pas le bon.
        val before = f.readText()
        for (b in listOf(zip(3, one), zip(1200, one).copyOf(400), "bonjour".toByteArray())) {
            try { Outside.stations(ByteArrayInputStream(b), f); fail() } catch (_: IOException) {}
            assertEquals(before, f.readText()); assertFalse(File(f.path + ".part").exists())
        }
    }

    @Test fun deezer() {
        val s = JSONArray(Outside.shows(JSONArray("""[{"id":48593,"title":"Affaires sensibles","fans":109391,"available":true},{"id":2,"title":"Retirée","available":false}]""")))
        assertEquals(1, s.length()); assertEquals(48593L, s.getJSONObject(0).getLong("id"))
        val e = JSONArray(Outside.episodes(JSONArray("""[{"id":1,"title":"Ancien","release_date":"2026-12-24 14:00:00","duration":5},{"id":2,"title":"Nouveau","release_date":"2026-12-25 14:00:00","duration":2897}]""")))
        assertEquals("Nouveau", e.getJSONObject(0).getString("title")); assertEquals(2897, e.getJSONObject(0).getInt("seconds"))
    }

    /** Les vrais sites : `RESEAU=1 ./gradlew test`. */
    @Test fun live() {
        assumeTrue(System.getenv("RESEAU") == "1")
        val f = File(dir, "vrai.txt"); val n = Outside.stations(f, "Reserve"); assertTrue("$n", n > 8000); println("$n stations, ${f.length()} octets")
        assertTrue(f.readLines().all { it.count { c -> c == '|' } == 11 })
        val s = JSONArray(Outside.shows("affaires sensibles", "Reserve")).getJSONObject(0); println(s)
        println(JSONArray(Outside.episodes(s.getLong("id"), "Reserve")).getJSONObject(0)); assertEquals(0, JSONArray(Outside.shows("zzqqxx", "Reserve")).length())
        try { Outside.episodes(1, "Reserve"); } catch (e: IOException) { println("émission inconnue : ${e.message}") }
    }

    @Test fun commerces() {
        assertTrue(Outside.isAllowed(java.net.URL("https://recherche-entreprises.api.gouv.fr/search?q=x"))); assertFalse(Outside.isAllowed(java.net.URL("http://recherche-entreprises.api.gouv.fr/search")))
        fun e(etat: String, signs: String, la: String) = """{"adresse":"36 AVENUE DE VERDUN 33500 LIBOURNE","etat_administratif":"$etat","liste_enseignes":$signs,"nom_commercial":null,"latitude":$la,"longitude":"-0.237"}"""
        fun r(vararg l: String) = org.json.JSONArray(Outside.firms(org.json.JSONObject("""{"results":[{"nom_complet":"SAVEURS YL (SULTAN GRILL) (SYL)","matching_etablissements":[${l.joinToString(",")}]}]}""")))
        val a = r(e("A", "[\"SULTAN GRILL RESTAURANT\"]", "\"44.9\""), e("F", "null", "\"44.9\""), e("A", "null", "null"), e("A", "null", "\"44.8\""))
        // Fermé, ou sans position : écarté.
        assertEquals(2, a.length()); val x = a.getJSONObject(0); assertEquals("""["SULTAN GRILL RESTAURANT"]""", x.getJSONArray("names").toString()); assertEquals("36 AVENUE DE VERDUN", x.getString("line")); assertEquals("LIBOURNE", x.getString("town")); assertEquals(44.9, x.getDouble("lat"), .0)
        assertEquals("""["SAVEURS YL","SULTAN GRILL","SYL"]""", a.getJSONObject(1).getJSONArray("names").toString())
        assertEquals("[]", Outside.firms(org.json.JSONObject("{}")))
    }
}
