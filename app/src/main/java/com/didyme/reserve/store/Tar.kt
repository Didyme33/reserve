package com.didyme.reserve.store

import com.didyme.reserve.L
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Le strict nécessaire du format tar (ustar), pour les archives de modèles : on les ouvre aussi sur
 * un ordinateur (`tar xf`). À l'écriture, des fichiers ordinaires seulement ; à la lecture, on
 * accepte aussi les noms longs GNU et pax, et on saute dossiers et liens.
 */
class TarWriter(private val out: OutputStream) {
    private val block = ByteArray(512)

    /** Écrit un en-tête puis [size] octets fournis par [body], puis le bourrage. */
    fun entry(name: String, size: Long, mtime: Long, body: (OutputStream) -> Unit) {
        out.write(header(name, size, mtime))
        val counted = Counting(out)
        body(counted)
        if (counted.n != size) throw IOException(L("$name : ${counted.n} octets écrits au lieu de $size", "$name: ${counted.n} bytes written instead of $size"))
        val pad = ((512 - size % 512) % 512).toInt()
        if (pad > 0) out.write(block, 0, pad)
    }

    fun finish() {
        out.write(block); out.write(block)
        out.flush()
    }

    private class Counting(val out: OutputStream) : OutputStream() {
        var n = 0L
        override fun write(b: Int) { out.write(b); n++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); n += len }
    }

    companion object {
        fun header(name: String, size: Long, mtime: Long): ByteArray {
            val h = ByteArray(512)
            val bytes = name.toByteArray()
            val (prefix, short) = if (bytes.size <= 100) ByteArray(0) to bytes else {
                // Coupe au « / » le plus à droite qui laisse au plus 155 octets avant et 100 après.
                val cut = (bytes.indices).lastOrNull { i -> bytes[i] == '/'.code.toByte() && i <= 155 && bytes.size - i - 1 <= 100 }
                    ?: throw IOException(L("Nom trop long pour une archive : $name", "Name too long for an archive: $name"))
                bytes.copyOfRange(0, cut) to bytes.copyOfRange(cut + 1, bytes.size)
            }
            short.copyInto(h, 0)
            octal(h, 100, 8, 0b110_100_100)
            octal(h, 108, 8, 0); octal(h, 116, 8, 0)
            octal(h, 124, 12, size)
            octal(h, 136, 12, mtime / 1000)
            h[156] = '0'.code.toByte()
            "ustar".toByteArray().copyInto(h, 257); h[262] = 0
            "00".toByteArray().copyInto(h, 263)
            prefix.copyInto(h, 345)
            for (i in 148 until 156) h[i] = ' '.code.toByte()
            octal(h, 148, 7, h.sumOf { it.toInt() and 0xFF }.toLong())
            return h
        }

        private fun octal(h: ByteArray, at: Int, len: Int, v: Long) {
            val s = java.lang.Long.toOctalString(v).padStart(len - 1, '0')
            if (s.length > len - 1) throw IOException(L("Taille trop grande pour une archive", "Size too large for an archive"))
            s.toByteArray().copyInto(h, at)
            h[at + len - 1] = 0
        }
    }
}

/** Lecture séquentielle : [next] donne l'entrée suivante, puis on lit son contenu par [body]. */
class TarReader(private val input: InputStream) {
    class Entry(val name: String, val size: Long)

    private var remaining = 0L
    private var padding = 0L
    private val h = ByteArray(512)

    /** Le contenu de l'entrée courante, qui s'arrête à sa fin. */
    val body: InputStream = object : InputStream() {
        override fun read(): Int {
            if (remaining <= 0) return -1
            val b = input.read(); if (b < 0) throw EOFException(L("Archive tronquée", "Truncated archive"))
            remaining--; return b
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            val n = input.read(b, off, minOf(len.toLong(), remaining).toInt())
            if (n < 0) throw EOFException(L("Archive tronquée", "Truncated archive"))
            remaining -= n; return n
        }
    }

    /** L'entrée suivante (fichiers ordinaires seulement), ou null à la fin de l'archive. */
    fun next(): Entry? {
        skip(remaining + padding)
        remaining = 0; padding = 0
        var longName: String? = null
        while (true) {
            if (!readBlock()) return null
            if (h.all { it.toInt() == 0 }) return null
            val sum = (0 until 512).sumOf { if (it in 148 until 156) 32 else h[it].toInt() and 0xFF }
            if (sum.toLong() != number(148, 8)) throw IOException(L("Ce fichier n'est pas une archive tar valable", "This file is not a valid tar archive"))
            val size = number(124, 12)
            val type = h[156].toInt().toChar()
            var name = longName ?: (string(345, 155).let { if (it.isEmpty()) "" else "$it/" } + string(0, 100))
            longName = null
            when (type) {
                'L' -> { longName = String(readAll(size)).trimEnd('\u0000'); continue }
                'x' -> { pax(String(readAll(size)))?.let { longName = it }; continue }
                '0', '\u0000', '7' -> {
                    remaining = size; padding = (512 - size % 512) % 512
                    return Entry(name.removePrefix("./"), size)
                }
                else -> { skip(size + (512 - size % 512) % 512); name = "" }
            }
        }
    }

    private fun readAll(size: Long): ByteArray {
        if (size > 1 shl 20) throw IOException(L("En-tête d'archive trop long", "Archive header too long"))
        val b = ByteArray(size.toInt())
        var off = 0
        while (off < b.size) { val n = input.read(b, off, b.size - off); if (n < 0) throw EOFException(L("Archive tronquée", "Truncated archive")); off += n }
        skip((512 - size % 512) % 512)
        return b
    }

    /** Le chemin d'un en-tête pax (« 27 path=dossier/fichier\n »). */
    private fun pax(text: String): String? = text.lineSequence().map { it.substringAfter(' ', "") }
        .firstOrNull { it.startsWith("path=") }?.removePrefix("path=")

    private fun readBlock(): Boolean {
        var off = 0
        while (off < 512) {
            val n = input.read(h, off, 512 - off)
            if (n < 0) { if (off == 0) return false; throw EOFException(L("Archive tronquée", "Truncated archive")) }
            off += n
        }
        return true
    }

    private fun skip(n: Long) {
        var left = n
        val buf = ByteArray(8192)
        while (left > 0) {
            val r = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (r < 0) throw EOFException(L("Archive tronquée", "Truncated archive"))
            left -= r
        }
    }

    private fun string(at: Int, len: Int): String {
        var end = at
        while (end < at + len && h[end].toInt() != 0) end++
        return String(h, at, end - at)
    }

    private fun number(at: Int, len: Int): Long {
        if (h[at].toInt() and 0x80 != 0) { // base 256 (GNU, fichiers de plus de 8 Gio)
            var v = 0L
            for (i in at + 1 until at + len) v = (v shl 8) or (h[i].toLong() and 0xFF)
            return v
        }
        val s = string(at, len).trim()
        return if (s.isEmpty()) 0 else s.toLong(8)
    }
}
