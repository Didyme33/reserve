package com.didyme.reserve

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException

/**
 * Ce que Réserve offre aux autres apps (Verbatim, Touche), toutes signées avec la même clé :
 * la permission [Reserve.PERMISSION] est de niveau « signature ».
 *
 * - `query(…/models)` : le catalogue et l'état de chaque modèle.
 * - `call("lend", id, {purpose})` : les descripteurs de TOUS les fichiers d'un modèle installé, en
 *   lecture seule, en un seul appel (« paths » et « fds », dans le même ordre). Android interdit à
 *   l'app de rouvrir ces fichiers par leur chemin ; elle lit les descripteurs (sa couche native
 *   ReserveFs les présente aux moteurs sous `/reserve/<id>/<chemin>`). L'usage est noté pour
 *   l'écran « Utilisé par ».
 * - `openFile(…/files/<id>/<chemin>)` : un seul fichier, même règle.
 */
class ModelsProvider : ContentProvider() {

    override fun onCreate() = true

    private fun ctx() = context ?: throw IllegalStateException()

    /** `call` n'est pas couvert par les permissions déclarées du fournisseur : on vérifie ici. */
    private fun enforce() = ctx().enforceCallingOrSelfPermission(Reserve.PERMISSION, "Réservé aux apps de la même famille")

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        enforce()
        return when (method) {
            "lend" -> lend(arg ?: return error("Modèle manquant"), extras?.getString("purpose") ?: "")
            else -> error("Méthode inconnue : $method")
        }
    }

    private fun lend(id: String, purpose: String): Bundle {
        val c = ctx()
        val model = Reserve.model(c, id) ?: return error("Modèle inconnu : $id")
        val store = Reserve.store(c)
        if (!store.isInstalled(id)) return error("Modèle non installé : $id")
        val paths = ArrayList<String>()
        val fds = ArrayList<ParcelFileDescriptor>()
        try {
            for (f in model.files) {
                val file = store.file(model, f.path) ?: return error("Chemin refusé : ${f.path}")
                fds += ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                paths += f.path
            }
        } catch (e: FileNotFoundException) {
            fds.forEach { it.close() }
            return error("Fichier manquant : ${e.message}")
        }
        callingPackage?.let { store.recordUse(id, it, purpose, System.currentTimeMillis()) }
        return Bundle().apply {
            putStringArray("paths", paths.toTypedArray())
            putParcelableArray("fds", fds.toTypedArray())
        }
    }

    private fun error(msg: String) = Bundle().apply { putString("error", msg) }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        if (uri.pathSegments.firstOrNull() != "models") return null
        val c = ctx()
        val store = Reserve.store(c)
        val jobs = Reserve.downloads(c).snapshot().associateBy { it.model.id }
        val cursor = MatrixCursor(arrayOf("id", "name", "kind", "size", "installed", "present", "phase"))
        for (m in Reserve.catalog(c)) {
            val installed = store.isInstalled(m.id)
            val job = jobs[m.id]
            cursor.addRow(arrayOf<Any?>(m.id, m.title, m.kind, m.sizeBytes, if (installed) 1 else 0,
                if (installed) m.sizeBytes else job?.done ?: 0L, job?.phase?.name))
        }
        cursor.setNotificationUri(c.contentResolver, Reserve.MODELS_URI)
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Lecture seule")
        val seg = uri.pathSegments
        if (seg.size < 3 || seg[0] != "files") throw FileNotFoundException(uri.toString())
        val c = ctx()
        val model = Reserve.model(c, seg[1]) ?: throw FileNotFoundException(seg[1])
        if (!Reserve.store(c).isInstalled(model.id)) throw FileNotFoundException("${model.id} non installé")
        val file = Reserve.store(c).file(model, seg.drop(2).joinToString("/")) ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "application/octet-stream"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
