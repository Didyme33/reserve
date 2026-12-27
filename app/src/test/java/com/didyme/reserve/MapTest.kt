package com.didyme.reserve

import com.didyme.reserve.catalog.Catalog
import com.didyme.reserve.catalog.Group
import com.didyme.reserve.catalog.ModelFile
import com.didyme.reserve.store.Progress
import com.didyme.reserve.store.Store
import com.didyme.reserve.store.StoppedException
import com.didyme.reserve.store.Tiles
import com.didyme.reserve.store.Updates
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.Locale
import java.util.zip.CRC32

/** La carte de France : des dalles sans empreinte épinglée, contrôlées par leurs propres sommes, et qu'on renouvelle sur place. */
class MapTest {
    private lateinit var root: File
    private val map by lazy { Catalog.parse(File("src/main/assets/catalog.json").readText()).first { it.id == "carte-france" } }
    private val quiet = object : Progress { override fun bytes(done: Long) {}; override fun verifying() {}; override val stopped = false }

    @Before fun setUp() { Locale.setDefault(Locale.FRANCE); root = Files.createTempDirectory("carte").toFile() }
    @After fun tearDown() { root.deleteRecursively() }

    private fun crc(b: ByteArray) = CRC32().run { update(b); value.toInt().inv() }
    /** Une dalle vide mais valable ; [salt] la distingue d'une autre. */
    private fun tile(salt: Long): ByteArray {
        val head = ByteBuffer.allocate(200).apply { repeat(25) { putLong(200) } }.array()
        return head + ByteBuffer.allocate(113).apply { putLong(salt); putInt(crc(head) xor 2); repeat(25) { putInt(0) } }.array()
    }
    private fun Store.receive(f: ModelFile, b: ByteArray) = acceptTile(map, f, File(dir(map.id).apply { mkdirs() }, f.path + Store.PART).apply { writeBytes(b) })

    @Test fun described() {
        assertTrue(map.loose); assertEquals(Group.MAP, map.group); assertEquals("Carte de France", map.title); assertEquals("OpenStreetMap · BRouter", map.source)
        assertEquals(8, map.files.size); assertEquals(map.sizeBytes, map.files.sumOf { it.size })
        assertTrue(map.files.all { it.url == "https://brouter.de/brouter/segments4/${it.path}" }); assertTrue(Catalog.isAllowedHost("brouter.de")); assertFalse(Catalog.isAllowedHost("www.brouter.de.evil.org"))
        // Les autres modèles gardent tous leur empreinte.
        assertEquals(listOf("carte-france"), Catalog.parse(File("src/main/assets/catalog.json").readText()).filter { it.loose }.map { it.id })
        assertTrue(Updates.check(map).isEmpty())
    }

    @Test fun installThenRenew() {
        val store = Store(root)
        map.files.forEachIndexed { i, f -> store.receive(f, tile(i.toLong())) }
        // Toutes les dalles sont là : rien ne se télécharge.
        store.download(map, quiet)
        assertTrue(store.isInstalled(map.id)); assertTrue(store.isCurrent(map)); assertTrue(store.verify(map).isEmpty()); assertEquals(map.sizeBytes, store.bytesPresent(map))
        store.outdate(map)
        assertTrue("l'ancienne reste prêtée", store.isInstalled(map.id)); assertFalse(store.isCurrent(map)); assertEquals(0L, store.bytesPresent(map))
        store.receive(map.files[0], tile(99))
        assertTrue(store.isDone(map, map.files[0])); assertFalse(store.isDone(map, map.files[1])); assertFalse(store.isCurrent(map))
        map.files.drop(1).forEach { store.receive(it, tile(100)) }; store.download(map, quiet)
        assertTrue(store.isCurrent(map)); assertTrue(store.verify(map).isEmpty())
        File(store.dir(map.id), map.files[2].path).appendText("x"); assertEquals(listOf(map.files[2].path), store.verify(map))
    }

    @Test fun damagedTileIsErased() {
        val store = Store(root)
        for (b in listOf(tile(1).also { it[7] = 1 }, tile(1).copyOf(150), "<html>".toByteArray())) {
            try { store.receive(map.files[0], b); fail() } catch (_: IOException) {}
            assertEquals(emptyList<String>(), store.dir(map.id).list()!!.toList())
        }
    }

    /** Le vrai serveur : la plus petite dalle, coupée puis reprise (65 Mo). */
    @Test fun forReal() {
        assumeTrue(System.getenv("RESERVE_RESEAU") == "1")
        val one = map.copy(files = listOf(map.files.minBy { it.size })); val store = Store(root); var cut = false
        try { store.download(one, object : Progress { override fun bytes(done: Long) { if (done > 3_000_000) cut = true }; override fun verifying() {}; override val stopped get() = cut }); fail() } catch (_: StoppedException) {}
        val part = File(store.dir(one.id), one.files[0].path + Store.PART); assertTrue(part.length() > 2_000_000)
        store.download(one, quiet)
        assertTrue(store.isCurrent(one)); assertTrue(Tiles.check(File(store.dir(one.id), one.files[0].path)) > 0); assertEquals(setOf(".ok", one.files[0].path), store.dir(one.id).list()!!.toSet())
    }
}
