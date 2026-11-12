# sherpa-onnx : le code natif lit les champs des configs et construit les résultats par JNI.
-keep class com.k2fsa.sherpa.onnx.** { *; }
# LiteRT-LM : le natif rappelle les classes Kotlin par JNI ; gson lit les messages par réflexion.
-keep class com.google.ai.edge.litertlm.** { *; }
# Couche de prêt : fonctions natives appelées par leur nom.
-keep class com.didyme.reserve.client.ReserveFs { *; }
