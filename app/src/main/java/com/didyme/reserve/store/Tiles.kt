package com.didyme.reserve.store

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.zip.CRC32

/**
 * Contrôle d'une dalle de la carte (`.rd5` de BRouter). Elles sont refaites chaque semaine : pas d'empreinte à épingler,
 * mais chaque carré porte sa somme de contrôle, et le serveur annonce la taille. Copié dans la version autonome d'Alizée.
 */
object Tiles {
    private const val HEAD = 200
    private fun crc(b: ByteArray, n: Int) = CRC32().run { update(b, 0, n); value.toInt().inv() }

    /** Relit toute la dalle ; lève une exception si elle est abîmée, sinon rend sa date de fabrication, en millisecondes. */
    fun check(f: File): Long = RandomAccessFile(f, "r").use { r ->
        fun bad(): Nothing = throw IOException("dalle abîmée")
        val head = ByteArray(HEAD); if (r.length() < HEAD) bad(); r.readFully(head)
        val index = LongArray(25).also { x -> ByteBuffer.wrap(head).asLongBuffer().get(x) }.map { it and 0xffffffffffffL }
        val end = index[24]; if (end < HEAD || r.length() < end + 112) bad()
        val tail = ByteArray(112).also { r.seek(end); r.readFully(it) }.let(ByteBuffer::wrap); val made = tail.getLong()
        val side = when (tail.getInt()) { crc(head, HEAD) -> 80; crc(head, HEAD) xor 2 -> 32; else -> bad() }
        val sums = IntArray(25) { tail.getInt() }
        for (i in 0 until 25) {
            val from = if (i == 0) HEAD.toLong() else index[i - 1]; if (from == index[i]) continue
            if (from > index[i]) bad()
            val size = side * side * 4; val table = ByteArray(size); r.seek(from); r.readFully(table); if (crc(table, size) != sums[i]) bad()
            val pos = ByteBuffer.wrap(table).asIntBuffer(); var at = size
            // Un degré à la fois : les carrés se suivent, une seule lecture suffit.
            val all = ByteArray((index[i] - from - size).toInt()); r.readFully(all)
            for (k in 0 until side * side) {
                val next = pos.get(k); val n = next - at; if (n < 0 || next - size > all.size) bad()
                if (n > 0) { if (n < 4) bad(); val o = at - size
                    val c = CRC32().run { update(all, o, n - 4); value.toInt().inv() }; if (c xor 2 != ByteBuffer.wrap(all, o + n - 4, 4).getInt()) bad() }
                at = next
            }
        }
        made
    }
}
