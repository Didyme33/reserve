package com.didyme.reserve

import com.didyme.reserve.catalog.Adapt
import com.didyme.reserve.catalog.Catalog
import com.didyme.reserve.catalog.ModelFile
import com.didyme.reserve.catalog.ModelSpec
import com.didyme.reserve.store.Archive
import com.didyme.reserve.store.Copying
import com.didyme.reserve.store.Patch
import com.didyme.reserve.store.Progress
import com.didyme.reserve.store.Store
import com.didyme.reserve.store.Updates
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.DeflaterOutputStream

/** Les fichiers que Réserve adapte sur le téléphone (la voix d'Estelle). */
class PatchTest {
    private val hostLocale = Locale.getDefault()
    private lateinit var root: File
    @Before fun setUp() { Locale.setDefault(Locale.FRANCE); root = Files.createTempDirectory("reserve").toFile() }
    @After fun tearDown() { Locale.setDefault(hostLocale); root.deleteRecursively() }

    private val estelle = Catalog.parse(File("src/main/assets/catalog.json").readText()).first { it.id == "pocket-fr-estelle" }
    private val assets = { path: String -> File("src/main/assets/$path").inputStream() }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val quiet = object : Progress {
        var last = 0L
        override fun bytes(done: Long) { last = done }
        override fun verifying() {}
        override val stopped = false
    }

    private val original = ByteArray(700_000) { (it * 31 % 251).toByte() }
    /** « début », tout l'original sauf ses 10 premiers octets, puis « fin ». */
    private val wanted = "début".toByteArray() + original.copyOfRange(10, original.size) + "fin".toByteArray()
    private val patch = ByteArrayOutputStream().also { out ->
        DataOutputStream(DeflaterOutputStream(out)).use { d ->
            fun op(fresh: ByteArray, start: Long, n: Long) { d.writeInt(fresh.size); d.writeLong(start); d.writeLong(n); d.write(fresh) }
            op("début".toByteArray(), 10, original.size - 10L)
            op("fin".toByteArray(), 0, 0)
        }
    }.toByteArray()

    private fun model(result: ByteArray = wanted, from: ByteArray = original) = ModelSpec("essai", "Essai", "tts", "pocket", listOf("fr"), result.size.toLong(), listOf(
        ModelFile("model", "a.onnx", "https://huggingface.co/o/r/resolve/${"1".repeat(40)}/a.onnx", result.size.toLong(), sha(result), Adapt("a", from.size.toLong(), sha(from)))))

    /** L'original est déjà arrivé en entier : rien n'est demandé au réseau. */
    private fun arrived(store: Store) = File(store.dir("essai"), "a.onnx" + Store.PART).apply { parentFile!!.mkdirs(); writeBytes(original) }

    @Test fun anOriginalIsCheckedThenAdaptedThenChecked() {
        val store = Store(root) { ByteArrayInputStream(patch) }
        arrived(store)
        store.download(model(), quiet)
        assertArrayEquals(wanted, File(store.dir("essai"), "a.onnx").readBytes())
        assertTrue(store.isCurrent(model())); assertTrue(store.verify(model()).isEmpty())
        assertEquals(wanted.size.toLong(), quiet.last)
        assertEquals(setOf("a.onnx", Store.OK), store.dir("essai").list()!!.toSet())
    }

    @Test fun aWrongOriginalIsErased() {
        val store = Store(root) { throw AssertionError("la retouche ne doit pas être lue") }
        val part = arrived(store)
        val other = original.copyOf().also { it[5] = 99 }
        val e = runCatching { store.download(model(from = other), quiet) }.exceptionOrNull()
        assertTrue("$e", e is IOException && "original" in e.message!!)
        assertFalse(part.exists()); assertFalse(store.isInstalled("essai"))
    }

    @Test fun aWrongOrBrokenResultIsNeverLent() {
        // Le résultat n'est pas celui du catalogue ; puis la retouche est coupée.
        for (bytes in listOf(patch, patch.copyOf(patch.size / 2))) {
            val store = Store(root) { ByteArrayInputStream(bytes) }
            arrived(store)
            assertTrue(runCatching { store.download(model(result = wanted.reversedArray()), quiet) }.exceptionOrNull() is IOException)
            assertFalse(File(store.dir("essai"), "a.onnx").exists())
            assertFalse(File(store.dir("essai"), "a.onnx" + Store.MADE).exists())
            assertFalse(store.isInstalled("essai"))
        }
    }

    @Test fun estelleIsDescribed() {
        assertEquals("Voix française · Estelle", estelle.title)
        assertEquals("Pocket TTS · Kyutai", estelle.subtitle)
        assertEquals("stephvax/pocket-tts-onnx", estelle.source)
        assertEquals(listOf("lm-main", "lm-flow", "decoder", "text-conditioner", "encoder", "vocab", "token-scores"), estelle.files.map { it.role })
        assertTrue(Updates.check(estelle).isEmpty()) // sans réseau
    }

    @Test fun whatIsInTheApkGivesTheRightFiles() {
        for (f in estelle.files.filter { it.adapt?.size == 0L }) {
            val out = ByteArrayOutputStream()
            Patch.apply(null, assets(f.adapt!!.asset), out)
            assertEquals(f.path, f.sha256, sha(out.toByteArray()))
        }
    }

    @Test fun anotherVersionOfAnAdaptedModelIsRefused() {
        val base = model()
        val old = model(result = wanted.reversedArray())
        val m = Archive.parseManifest(Archive.manifestJson(old, "0.3.7", 0).toString())
        assertTrue(Archive.plan(m, base, base, false) is Archive.Plan.Mismatch)
        assertTrue(Archive.plan(Archive.parseManifest(Archive.manifestJson(base, "0.3.7", 0).toString()), base, base, false) is Archive.Plan.Same)
    }

    /** Pour de vrai, depuis Hugging Face (174 Mo) : `RESERVE_RESEAU=1 ./gradlew :app:testDebugUnitTest`. */
    @Test fun estelleForReal() {
        assumeTrue(System.getenv("RESERVE_RESEAU") == "1")
        val store = Store(root, assets)
        // Coupure au milieu du premier fichier, puis reprise.
        val cut = object : Progress {
            override fun bytes(done: Long) { if (done > 20_000_000) stopped = true }
            override fun verifying() {}
            override var stopped = false
        }
        assertTrue(runCatching { store.download(estelle, cut) }.isFailure)
        assertTrue(store.bytesPresent(estelle) in 20_000_000..70_000_000)
        store.download(estelle, quiet)
        assertTrue(store.verify(estelle).isEmpty())
        assertEquals(estelle.sizeBytes, quiet.last)
        // Exporté puis importé dans une autre Réserve, sans réseau.
        val tar = File(root, "e.tar")
        val none = object : Copying { override fun bytes(done: Long) {}; override val stopped = false }
        tar.outputStream().use { Archive.export(store, estelle, it, "", 0, none) }
        val other = Store(File(root, "autre"))
        tar.inputStream().use { Archive.import(other, estelle, it, none) }
        assertTrue(other.isCurrent(estelle)); assertTrue(other.verify(estelle).isEmpty())
    }
}
