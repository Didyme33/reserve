package com.didyme.reserve

import java.util.Locale

/**
 * La langue de l'interface : français si le téléphone est en français, anglais sinon. Android 13
 * et plus permet aussi de la choisir pour Réserve seule (Paramètres › Langues des applis), ce qui
 * change la même valeur. Relue à chaque texte : un changement de langue recrée les écrans.
 */
object Lang {
    val french: Boolean get() = Locale.getDefault().language == "fr"

    /** La locale des nombres et des dates (« 2,59 Go » ou « 2.59 GB »). */
    val locale: Locale get() = if (french) Locale.FRANCE else Locale.US
}

/** Le texte dans la langue de l'interface. */
fun L(fr: String, en: String): String = if (Lang.french) fr else en
