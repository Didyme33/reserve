package com.didyme.reserve

import com.didyme.reserve.catalog.Catalog
import com.didyme.reserve.catalog.Group
import com.didyme.reserve.store.Store
import com.didyme.reserve.ui.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.After
import org.junit.Before
import java.io.File
import java.util.Locale
import java.net.URL
import java.nio.file.Files

class ReserveTest {
    private val hostLocale = Locale.getDefault()

    // Les textes suivent la langue du téléphone : les tests la fixent (français), quelle que soit la machine.
    @Before fun french() = Locale.setDefault(Locale.FRANCE)

    @After fun restore() = Locale.setDefault(hostLocale)
    private val catalog = Catalog.parse(File("src/main/assets/catalog.json").readText())

    @Test fun catalogIsSound() {
        assertEquals(106, catalog.size)
        assertEquals(catalog.size, catalog.map { it.id }.toSet().size)
        for (m in catalog) {
            assertEquals(m.id, m.sizeBytes, m.files.sumOf { it.size })
            for (f in m.files) {
                // La carte est refaite chaque semaine : elle seule n'a pas d'empreinte épinglée (voir MapTest).
                if (m.id == "carte-france") { assertTrue(f.loose); continue }
                assertTrue(f.path, f.sha256.matches(Regex("[0-9a-f]{64}")))
                assertFalse(f.path, f.path.startsWith("/") || ".." in f.path.split('/'))
                f.adapt?.let { a ->
                    assertTrue(a.asset, File("src/main/assets/${a.asset}").isFile)
                    // Rien à télécharger : tout est dans la retouche, et il n'y a pas d'URL.
                    assertEquals(f.path, a.size == 0L, f.url.isEmpty())
                    if (a.size > 0) assertTrue(f.path, a.sha256.matches(Regex("[0-9a-f]{64}")))
                }
                if (f.adapt?.size == 0L) continue
                val u = URL(f.url)
                assertTrue(f.url, u.protocol == "https" && Catalog.isAllowedHost(u.host))
                // Épinglé sur une révision : un fichier remplacé sur Hugging Face ne change pas ce qu'on télécharge.
                assertTrue(f.url, f.url.matches(Regex("https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/.+")))
            }
        }
    }

    @Test fun hostsAreOnlyHuggingFace() {
        assertTrue(Catalog.isAllowedHost("huggingface.co"))
        assertTrue(Catalog.isAllowedHost("cdn-lfs.hf.co"))
        assertTrue(Catalog.isAllowedHost("cas-bridge.xethub.hf.co"))
        assertFalse(Catalog.isAllowedHost("huggingface.co.evil.com"))
        assertFalse(Catalog.isAllowedHost("evilhf.co"))
        assertFalse(Catalog.isAllowedHost("github.com"))
    }

    @Test fun namesAreReadable() {
        fun m(id: String) = catalog.first { it.id == id }
        assertEquals("Français → anglais", m("bergamot-fr-en").title)
        assertEquals("Voix française · Siwis", m("piper-fr").title)
        assertEquals(Group.AI, m("gemma-4-e2b-litert").group)
        assertEquals(Group.VOICE, m("espeak-ng-data").group)
        assertEquals("litert-community/gemma-4-E2B-it-litert-lm", m("gemma-4-e2b-litert").source)
    }

    @Test fun chipModelsStayOnTheirChip() {
        val id = "gemma-4-e2b-g6"
        assertEquals("Tensor G6 · pour Glyphe, Touche, Verbatim et Alizée", catalog.first { it.id == id }.subtitle)
        assertTrue(Catalog.forDevice(catalog, "Tensor G6").any { it.id == id })
        for (other in listOf("Tensor G5", "SM8850", "")) {
            assertFalse(Catalog.forDevice(catalog, other).any { it.id == id })
            assertEquals(105, Catalog.forDevice(catalog, other).size)
        }
    }

    @Test fun chineseIsInTheCatalog() {
        fun m(id: String) = catalog.first { it.id == id }
        assertEquals("Chinois → anglais", m("bergamot-zh-en").title)
        assertEquals("Anglais → chinois", m("bergamot-en-zh").title)
        assertEquals("Voix chinoise · Xiao Ya", m("piper-zh").title)
        assertEquals("LiteRT-LM · 13 langues", m("gemma-4-e2b-litert").subtitle)
        assertEquals("SenseVoiceSmall", m("sense-voice").title)
        assertEquals("Chinois", m("sense-voice").subtitle)
        // Vers le chinois, le vocabulaire d'arrivée n'est pas celui de départ.
        assertEquals(listOf("model", "shortlist", "vocab", "vocab-target"), m("bergamot-en-zh").files.map { it.role })
        // Les voix chinoises se prononcent avec un lexique et trois règles, sans espeak-ng.
        for (v in listOf("piper-zh", "piper-zh-chaowen"))
            assertEquals(listOf("model", "tokens", "lexicon", "fst-phone", "fst-date", "fst-number"), m(v).files.map { it.role })
    }

    @Test fun storeChecksPathsFingerprintsAndUses() {
        val root = Files.createTempDirectory("reserve").toFile()
        val store = Store(root)
        val voice = catalog.first { it.id == "espeak-ng-data" }
        assertFalse(store.isInstalled(voice.id))
        // Un chemin qui sort du dossier du modèle, ou qui n'est pas au catalogue, est refusé.
        assertNull(store.file(voice, "../uses.tsv"))
        assertNull(store.file(voice, "espeak-ng-data/inconnu"))
        assertTrue(store.file(voice, voice.files[0].path) != null)
        // Vérification : les fichiers absents ou différents sont signalés.
        val f = voice.files[0]
        File(store.dir(voice.id), f.path).apply { parentFile.mkdirs(); writeText("pas le bon contenu") }
        assertTrue(f.path in store.verify(voice))
        store.markInstalled(voice)
        assertTrue(store.isInstalled(voice.id))
        // Qui utilise quoi : une ligne par (modèle, app, usage), la plus récente gardée.
        store.recordUse(voice.id, "com.didyme.verbatim", "Voix", 1)
        store.recordUse(voice.id, "com.didyme.verbatim", "Voix", 5)
        store.recordUse(voice.id, "com.didyme.touche", "Lecture\tà voix haute", 3)
        val uses = Store(root).uses()
        assertEquals(2, uses.size)
        assertEquals(5L, uses.first { it.app == "com.didyme.verbatim" }.lastUsed)
        assertEquals("Lecture à voix haute", uses.first { it.app == "com.didyme.touche" }.purpose)
        store.delete(voice.id)
        assertFalse(store.isInstalled(voice.id))
        assertTrue(store.uses().isEmpty())
        root.deleteRecursively()
    }

    @Test fun frenchSizes() {
        assertEquals("2,59 Go", Format.size(2588147712))
        assertEquals("2,6 Go", Format.size(2_600_000_000))
        assertEquals("3 Go", Format.size(3_000_000_000))
        assertEquals("670 Mo", Format.size(670_000_000))
        assertEquals("63 Mo", Format.size(63_202_513))
        assertEquals("1,5 Mo", Format.size(1_500_000))
        assertEquals("28 s", Format.eta(28))
        assertEquals("4 min", Format.eta(230))
        assertEquals("1 h 10", Format.eta(4200))
    }

    @Test fun englishTexts() {
        Locale.setDefault(Locale.US)
        assertEquals("2.59 GB", Format.size(2588147712))
        assertEquals("3 GB", Format.size(3_000_000_000))
        assertEquals("670 MB", Format.size(670_000_000))
        assertEquals("1.5 MB", Format.size(1_500_000))
        val models = Catalog.parse(File("src/main/assets/catalog.json").readText())
        assertEquals("French → English", models.first { it.id == "bergamot-fr-en" }.title)
        assertEquals("French voice · Siwis", models.first { it.id == "piper-fr" }.title)
        assertEquals("Translation", Group.TRANSLATION.label)
    }
}
