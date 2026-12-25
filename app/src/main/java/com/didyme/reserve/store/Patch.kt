package com.didyme.reserve.store

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.zip.InflaterInputStream

/**
 * La retouche d'un fichier d'origine, livrée dans l'APK : des morceaux neufs, et entre eux des
 * passages copiés de l'original. Elle évite d'héberger ailleurs que chez son auteur un modèle qui
 * demande une petite adaptation. Le résultat est toujours vérifié ensuite par son empreinte.
 *
 * Format (compressé par zlib), écrit par `outils/estelle/retouche.py` : une suite de
 * [longueur du morceau neuf : 4 octets] [début du passage : 8] [longueur du passage : 8] [morceau neuf],
 * nombres en gros-boutiste ; pour chacune, on écrit le morceau neuf puis le passage de l'original.
 * Kotlin pur : testé sur la JVM.
 */
object Patch {
    /** Écrit dans [out] l'[original] retouché ; [original] null : la retouche contient tout le fichier. */
    fun apply(original: File?, patch: InputStream, out: OutputStream) {
        val src = original?.let { RandomAccessFile(it, "r") }
        try {
            DataInputStream(InflaterInputStream(patch).buffered(1 shl 16)).use { p ->
                val buf = ByteArray(1 shl 18)
                while (true) {
                    val first = p.read()
                    if (first < 0) break
                    var fresh = (first shl 24 or (p.readUnsignedByte() shl 16) or p.readUnsignedShort()).toLong()
                    val start = p.readLong()
                    var copied = p.readLong()
                    while (fresh > 0) {
                        val n = p.read(buf, 0, minOf(fresh, buf.size.toLong()).toInt())
                        if (n < 0) throw EOFException()
                        out.write(buf, 0, n); fresh -= n
                    }
                    if (copied == 0L) continue
                    val s = src ?: throw EOFException()
                    s.seek(start)
                    while (copied > 0) {
                        val n = s.read(buf, 0, minOf(copied, buf.size.toLong()).toInt())
                        if (n < 0) throw EOFException()
                        out.write(buf, 0, n); copied -= n
                    }
                }
            }
        } finally {
            src?.close()
        }
    }
}
