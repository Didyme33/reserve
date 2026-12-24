package com.didyme.reserve

import com.didyme.reserve.catalog.Catalog
import com.didyme.reserve.catalog.ModelFile
import com.didyme.reserve.catalog.ModelSpec
import com.didyme.reserve.catalog.ReplacedFile
import com.didyme.reserve.catalog.Replacement
import com.didyme.reserve.catalog.Replacements
import com.didyme.reserve.store.Archive
import com.didyme.reserve.store.Copying
import com.didyme.reserve.store.Store
import com.didyme.reserve.store.TarReader
import com.didyme.reserve.store.TarWriter
import com.didyme.reserve.store.Updates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

class VersionsArchiveTest {
    private val catalog = Catalog.parse(File("src/main/assets/catalog.json").readText())

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val none = object : Copying { override fun bytes(done: Long) {}; override val stopped = false }

    /** Un petit modèle factice de deux fichiers, dont un dans un sous-dossier. */
    private val a = "poids du modèle".repeat(100).toByteArray()
    private val b = "vocabulaire".toByteArray()
    private fun spec(aBytes: ByteArray = a) = ModelSpec("essai", "Essai", "asr", "x", listOf("fr"), (aBytes.size + b.size).toLong(), listOf(
        ModelFile("model", "model.onnx", "https://huggingface.co/o/r/resolve/${"1".repeat(40)}/model.onnx", aBytes.size.toLong(), sha(aBytes)),
        ModelFile("tokens", "data/tokens.txt", "https://huggingface.co/o/r/resolve/${"1".repeat(40)}/data/tokens.txt", b.size.toLong(), sha(b)),
    ))

    private fun install(store: Store, m: ModelSpec, aBytes: ByteArray = a) {
        File(store.dir(m.id), "model.onnx").apply { parentFile.mkdirs(); writeBytes(aBytes) }
        File(store.dir(m.id), "data/tokens.txt").apply { parentFile.mkdirs(); writeBytes(b) }
        store.markInstalled(m)
    }

    private fun tmp() = Store(Files.createTempDirectory("reserve").toFile())

    // --- tar -------------------------------------------------------------------------------------

    @Test fun tarRoundTripWithLongNamesAndEmptyFiles() {
        val long = "espeak-ng-data/" + "voices/".repeat(14) + "un-nom-de-voix-assez-long-pour-depasser-cent-octets.bin"
        assertTrue(long.length > 100)
        val out = ByteArrayOutputStream()
        TarWriter(out).apply {
            entry("court.txt", 3, 0) { it.write("abc".toByteArray()) }
            entry(long, 600, 0) { it.write(ByteArray(600) { i -> i.toByte() }) }
            entry("vide", 0, 0) {}
            finish()
        }
        assertEquals(0, out.size() % 512)
        val r = TarReader(ByteArrayInputStream(out.toByteArray()))
        assertEquals("court.txt", r.next()!!.name)
        // On peut sauter une entrée sans la lire.
        val e = r.next()!!
        assertEquals(long, e.name); assertEquals(600L, e.size)
        assertEquals("vide", r.next()!!.name)
        assertNull(r.next())
    }

    @Test fun readsArchivesMadeByGnuTar() {
        val dir = Files.createTempDirectory("tar").toFile()
        val deep = File(dir, "essai/" + "dossier-au-nom-long/".repeat(8) + "fichier.bin").apply { parentFile.mkdirs(); writeText("contenu") }
        File(dir, "essai/autre.txt").writeText("x")
        val tarFile = File(dir, "a.tar")
        val ok = runCatching { ProcessBuilder("tar", "--format=gnu", "-cf", tarFile.path, "-C", dir.path, "essai").start().waitFor() }.getOrNull() == 0
        assumeTrue("tar absent", ok)
        val names = HashMap<String, String>()
        tarFile.inputStream().use { input ->
            val r = TarReader(input)
            while (true) { val e = r.next() ?: break; names[e.name] = r.body.readBytes().decodeToString() }
        }
        assertEquals("contenu", names[deep.relativeTo(dir).path])
        assertEquals("x", names["essai/autre.txt"])
        dir.deleteRecursively()
    }

    // --- archives --------------------------------------------------------------------------------

    @Test fun exportThenImportGivesTheSameVerifiedModel() {
        val m = spec()
        val from = tmp().also { install(it, m) }
        val out = ByteArrayOutputStream()
        Archive.export(from, m, out, "0.2.3", 1_700_000_000_000, none)
        val bytes = out.toByteArray()

        val manifest = Archive.readManifest(ByteArrayInputStream(bytes))
        assertEquals("essai", manifest.id)
        assertEquals(m.files.map { it.sha256 }, manifest.files.map { it.sha256 })
        assertEquals("0.2.3", manifest.app)

        val to = tmp()
        assertTrue(Archive.plan(manifest, m, m, to.isCurrent(m)) is Archive.Plan.Same)
        Archive.import(to, m, ByteArrayInputStream(bytes), none)
        assertTrue(to.isCurrent(m))
        assertTrue(to.verify(m).isEmpty())
        assertTrue(File(to.dir("essai"), "data/tokens.txt").readBytes().contentEquals(b))
        assertEquals(Archive.Plan.AlreadyThere, Archive.plan(manifest, m, m, to.isCurrent(m)))
    }

    @Test fun anExportOpensWithGnuTar() {
        val m = spec()
        val dir = Files.createTempDirectory("export").toFile()
        val file = File(dir, Archive.fileName(m))
        file.outputStream().use { Archive.export(tmp().also { install(it, m) }, m, it, "0.2.3", 1_700_000_000_000, none) }
        val ok = runCatching { ProcessBuilder("tar", "-xf", file.path, "-C", dir.path).start().waitFor() }.getOrNull() == 0
        assumeTrue("tar absent", ok)
        assertTrue(File(dir, "essai/model.onnx").readBytes().contentEquals(a))
        assertTrue(File(dir, "essai/data/tokens.txt").readBytes().contentEquals(b))
        assertEquals("essai", Archive.parseManifest(File(dir, Archive.MANIFEST).readText()).id)
        dir.deleteRecursively()
    }

    @Test fun aTamperedArchiveIsRejectedAndLeavesNothing() {
        val m = spec()
        val out = ByteArrayOutputStream()
        Archive.export(tmp().also { install(it, m) }, m, out, "", 0, none)
        val bytes = out.toByteArray()
        // Change un octet au milieu du contenu de model.onnx.
        val at = String(bytes, Charsets.ISO_8859_1).indexOf("poids du modèle".toByteArray().decodeToString().take(5)) + 40
        bytes[at] = (bytes[at] + 1).toByte()
        val to = tmp()
        val e = runCatching { Archive.import(to, m, ByteArrayInputStream(bytes), none) }.exceptionOrNull()
        assertTrue(e is IOException && "empreinte" in e.message!!)
        assertFalse(to.isInstalled("essai"))
        assertFalse(File(to.dir("essai"), "model.onnx").exists())
        assertFalse(File(to.dir("essai"), "model.onnx" + Store.PART).exists())
    }

    @Test fun exportRefusesADamagedFile() {
        val m = spec()
        val store = tmp().also { install(it, m) }
        File(store.dir("essai"), "model.onnx").writeBytes(a.copyOf().also { it[3] = 0 })
        val e = runCatching { Archive.export(store, m, ByteArrayOutputStream(), "", 0, none) }.exceptionOrNull()
        assertTrue(e?.message, e is IOException && "empreinte" in e.message!!)
    }

    @Test fun importPlansAcrossVersions() {
        val base = spec()
        val newer = "nouveaux poids".repeat(80).toByteArray()
        val other = spec(newer)
        val out = ByteArrayOutputStream()
        Archive.export(tmp().also { install(it, other, newer) }, other, out, "", 0, none)
        val m = Archive.readManifest(ByteArrayInputStream(out.toByteArray()))

        assertTrue(Archive.plan(m, null, null, false) is Archive.Plan.Unknown)
        assertTrue(Archive.plan(m, base.copy(files = base.files.take(1)), base, false) is Archive.Plan.Mismatch)
        // Une autre version que celle du catalogue : on demande, et c'est une version remplacée.
        val plan = Archive.plan(m, base, base, false) as Archive.Plan.Other
        assertFalse(plan.verified)
        assertEquals(listOf("model.onnx"), plan.changed.map { it.first.path })
        val r = Archive.replacement(m, base, 5)!!
        assertEquals("fichier", r.source)
        assertEquals(base.files[0].sha256, r.files.single().from)
        val replaced = Replacements.apply(listOf(base), mapOf("essai" to r)).single()
        assertEquals(sha(newer), replaced.files[0].sha256)
        assertEquals(newer.size.toLong() + b.size, replaced.sizeBytes)
        assertTrue(Archive.plan(m, base, replaced, false) is Archive.Plan.Same)

        // Puis l'archive de la version vérifiée, alors qu'on utilise la remplacée : retour au catalogue.
        val out2 = ByteArrayOutputStream()
        Archive.export(tmp().also { install(it, base) }, base, out2, "", 0, none)
        val m2 = Archive.readManifest(ByteArrayInputStream(out2.toByteArray()))
        assertTrue((Archive.plan(m2, base, replaced, true) as Archive.Plan.Other).verified)
        assertNull(Archive.replacement(m2, base, 6))

        // L'import d'une autre version sur un modèle installé : chaque fichier vérifié, le registre suit.
        val store = tmp().also { install(it, base) }
        assertFalse(store.isCurrent(replaced))
        Archive.import(store, replaced, ByteArrayInputStream(out.toByteArray()), none)
        assertTrue(store.isCurrent(replaced))
        assertFalse(store.isCurrent(base))
    }

    // --- versions remplacées ---------------------------------------------------------------------

    /**
     * Gemma 4 E2B LiteRT tel qu'épinglé jusqu'à Réserve 0.2.3 (révision 0cf3bf1), avant que Google
     * ne publie la version du 14/12/2026, épinglée depuis 0.2.4 : les tests de remplacement partent de là.
     */
    private val oldGemma by lazy {
        val g = catalog.first { it.id == "gemma-4-e2b-litert" }
        g.copy(sizeBytes = 2588147712, files = listOf(g.files.single().copy(size = 2588147712,
            sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
            url = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/0cf3bf1bda4b23e529296ca85ea8ba97807e027c/gemma-4-E2B-it.litertlm")))
    }
    private val oldCatalog by lazy { catalog.map { if (it.id == oldGemma.id) oldGemma else it } }

    @Test fun catalogPinsTheGemmaOf14December() {
        val f = catalog.first { it.id == "gemma-4-e2b-litert" }.files.single()
        assertEquals("3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415", f.sha256)
        assertEquals(2481831936, f.size)
        assertTrue(f.url.contains("/resolve/ee5aff3ceb300961612fa38b314dd4ff8dfabea0/"))
    }

    @Test fun replacementsApplyOnlyWhileTheCatalogIsUnchanged() {
        val gemma = oldGemma
        val f = gemma.files.single()
        val r = Replacement(gemma.id, 1, "huggingface", listOf(ReplacedFile(f.path, f.sha256, "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415",
            2481831936, "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/ee5aff3ceb300961612fa38b314dd4ff8dfabea0/gemma-4-E2B-it.litertlm",
            "ee5aff3ceb300961612fa38b314dd4ff8dfabea0", "2026-12-14T23:16:54.000Z", "Update the .litertlm file")))
        val all = Replacements.parse(Replacements.toJson(mapOf(gemma.id to r)))
        assertEquals(r, all[gemma.id])
        val applied = Replacements.apply(oldCatalog, all)
        val g = applied.first { it.id == gemma.id }
        assertEquals(2481831936, g.sizeBytes)
        assertEquals(r.files[0].url, g.files[0].url)
        assertEquals("2026-12-14", g.replacement!!.published)
        assertEquals(oldCatalog.filter { it.id != gemma.id }, applied.filter { it.id != gemma.id })
        // Le catalogue a changé depuis (nouvelle version de Réserve) : le remplacement est oublié.
        val moved = oldCatalog.map { if (it.id == gemma.id) it.copy(files = listOf(f.copy(sha256 = "0".repeat(64)))) else it }
        assertNull(Replacements.apply(moved, all).first { it.id == gemma.id }.replacement)
    }

    @Test fun ledgerFollowsAnUpdateFileByFile() {
        val base = spec()
        val newer = "nouveaux poids".repeat(80).toByteArray()
        val next = spec(newer)
        val store = tmp().also { install(it, base) }
        assertTrue(store.isCurrent(base))
        assertEquals(base.sizeBytes, store.bytesPresent(base))
        // Même taille ou pas, l'ancien fichier ne compte pas comme fait pour la nouvelle version.
        assertFalse(store.isDone(next, next.files[0]))
        assertTrue(store.isDone(next, next.files[1]))
        assertEquals(b.size.toLong(), store.bytesPresent(next))
        val part = File(store.dir("essai"), "model.onnx" + Store.PART).apply { writeBytes(newer) }
        store.accept(next, next.files[0], part, sha(newer))
        assertTrue(store.isInstalled("essai"))
        assertTrue(store.isCurrent(next))
        // Une empreinte fausse : le partiel est effacé, l'ancienne version reste en place.
        val bad = File(store.dir("essai"), "model.onnx" + Store.PART).apply { writeBytes(a) }
        assertTrue(runCatching { store.accept(next, next.files[0], bad, sha(a)) }.isFailure)
        assertFalse(bad.exists())
        assertTrue(store.isCurrent(next))
        // Supprimer un modèle oublie la version acceptée pour lui.
        store.setReplacement("essai", Replacement("essai", 1, "fichier", listOf(ReplacedFile("model.onnx", base.files[0].sha256, sha(newer), 1, "u"))))
        assertEquals(1, store.replacements().size)
        store.delete("essai")
        assertTrue(store.replacements().isEmpty())
    }

    /** Une version acceptée sur le téléphone, puis reprise par le catalogue : à jour, sans rien retélécharger. */
    @Test fun anAcceptedVersionBecomesTheCatalogOne() {
        val base = spec()
        val newer = "nouveaux poids".repeat(80).toByteArray()
        val next = spec(newer)
        val store = tmp().also { install(it, next, newer) }
        store.setReplacement("essai", Replacement("essai", 1, "huggingface", listOf(ReplacedFile("model.onnx", base.files[0].sha256, sha(newer), newer.size.toLong(), "u"))))
        assertTrue(store.isCurrent(Replacements.apply(listOf(base), store.replacements()).single()))
        val updated = Replacements.apply(listOf(next), store.replacements()).single()
        assertNull(updated.replacement)
        assertTrue(store.isCurrent(updated))
        // Une autre version que celle du nouveau catalogue : elle reste prêtée, mais n'est plus à jour.
        val other = tmp().also { install(it, base) }
        assertTrue(other.isInstalled("essai"))
        assertFalse(other.isCurrent(updated))
    }

    // --- nouvelles versions sur Hugging Face -----------------------------------------------------

    /** Réponses réelles de `paths-info` du 15/12/2026 pour Gemma 4 E2B LiteRT. */
    private val mainInfo = """[{"type":"file","oid":"df7bd00a7a6e4d363c4ea13f1fc7ed4ce87ca248","size":2481831936,"lfs":{"oid":"3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415","size":2481831936,"pointerSize":135},"path":"gemma-4-E2B-it.litertlm","lastCommit":{"id":"ee5aff3ceb300961612fa38b314dd4ff8dfabea0","title":"Update the .litertlm file with the following changes in improve quality,  usability and portability","date":"2026-12-14T23:16:54.000Z"}}]"""
    private val pinnedInfo = """[{"type":"file","oid":"6ee39c6e26084e9e2933a64a2b92231d532df6f7","size":2588147712,"lfs":{"oid":"181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c","size":2588147712,"pointerSize":135},"path":"gemma-4-E2B-it.litertlm"}]"""

    @Test fun detectsTheNewGemmaFromPathsInfo() {
        val gemma = oldGemma
        val repo = { "litert-community/gemma-4-E2B-it-litert-lm" }
        val c = Updates.diff(gemma.files, Updates.parseInfo(pinnedInfo), Updates.parseInfo(mainInfo), repo).single()
        assertEquals("3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415", c.sha256)
        assertEquals(2481831936, c.size)
        assertEquals("https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/ee5aff3ceb300961612fa38b314dd4ff8dfabea0/gemma-4-E2B-it.litertlm", c.url)
        assertEquals("2026-12-14T23:16:54.000Z", c.date)
        // Rien n'a changé : même identifiant git à la révision épinglée et sur main.
        assertTrue(Updates.diff(gemma.files, Updates.parseInfo(mainInfo), Updates.parseInfo(mainInfo), repo).isEmpty())
        // Fichier retiré de main.
        assertTrue(Updates.diff(gemma.files, Updates.parseInfo(pinnedInfo), emptyMap(), repo).single().removed)
        // Accepter : la version remplacée porte l'empreinte du catalogue d'où l'on part.
        val r = Updates.replacement(gemma, gemma, listOf(c), 7)
        assertEquals(gemma.files[0].sha256, r.files.single().from)
        assertTrue(Replacements.stillApplies(gemma, r))
    }

    @Test fun locatesRepoRevisionAndPath() {
        val l = Updates.locate("https://huggingface.co/csukuangfj/vits-piper-fr_FR-siwis-medium/resolve/${"a".repeat(40)}/espeak-ng-data/voices/!v/Andy")
        assertEquals("csukuangfj/vits-piper-fr_FR-siwis-medium", l.repo)
        assertEquals("espeak-ng-data/voices/!v/Andy", l.path)
        assertEquals("a b.txt", Updates.locate("https://huggingface.co/o/r/resolve/main/a%20b.txt").path)
    }

    /** Contre le vrai Hugging Face : `RESERVE_LIVE=1 ./gradlew :app:testDebugUnitTest`. */
    @Test fun liveCheckAgainstHuggingFace() {
        assumeTrue(System.getenv("RESERVE_LIVE") == "1")
        val gemma = catalog.first { it.id == "gemma-4-e2b-litert" }
        // Épinglé sur la dernière révision : rien de neuf (tant que Google ne republie pas).
        assertTrue(Updates.check(gemma).isEmpty())
        // Un modèle aux nombreux petits fichiers, inchangé.
        assertTrue(Updates.check(catalog.first { it.id == "whisper-tiny" }).isEmpty())
        assertTrue(Updates.check(catalog.first { it.id == "espeak-ng-data" }).isEmpty())
    }
}
