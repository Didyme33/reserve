package com.didyme.reserve.client

/**
 * Couche native (`reserve_fs.c`) : présente aux moteurs les fichiers prêtés par Réserve sous
 * `/reserve/<modèle>/<chemin>`. Android interdit d'ouvrir par son chemin un fichier rangé chez une
 * autre app ; on remplace donc, dans la bibliothèque du moteur seulement, ses appels à open, fopen,
 * stat… : un chemin `/reserve/…` rend une copie du descripteur reçu de Réserve.
 */
object ReserveFs {
    init { System.loadLibrary("reservefs") }

    /** Branche la couche sur une bibliothèque déjà chargée (« liblitertlm_jni.so ») ; renvoie le nombre d'imports remplacés. */
    @JvmStatic external fun hook(lib: String): Int

    /** Enregistre un fichier prêté (le descripteur est copié : l'original peut être fermé). */
    @JvmStatic external fun add(path: String, fd: Int): Boolean
}
