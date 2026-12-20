# Réserve

**Les modèles d'IA de mes apps Android, en un seul exemplaire.**

Verbatim (dictaphone) et Touche (clavier) ont besoin des mêmes modèles : Gemma 4 pour résumer et
reformuler, Parakeet et Kroko pour la dictée, Bergamot pour traduire, les voix Piper. Plutôt que
de les télécharger chacune de leur côté (2,6 Go rien que pour Gemma), elles les empruntent à
Réserve.

Réserve est **la seule** de la famille à avoir accès au réseau, et seulement à Hugging Face.
Verbatim et Touche peuvent donc perdre leur permission Réseau : le texte et le son qu'elles
traitent ne peuvent plus quitter le téléphone, même par erreur.

> État : **v0.2.1**. Téléchargement vérifié, prêt aux apps de la famille, reprise des modèles de
> Verbatim. Verbatim 0.8 emprunte ses modèles à Réserve et n'a plus de permission Réseau.
> Touche se branchera ensuite.

<p align="center">
  <img src="docs/captures/installes.png" width="270" alt="Les modèles installés, la place occupée et les apps qui empruntent chacun d'eux">
  <img src="docs/captures/catalogue.png" width="270" alt="Le catalogue : Gemma, Qwen, TranslateGemma, Kroko…">
  <img src="docs/captures/verbatim.png" width="270" alt="Les modèles que Verbatim emprunte à Réserve">
</p>

## Installer et recevoir les mises à jour

1. Installer [Obtainium](https://github.com/ImranR98/Obtainium/releases/latest) (`app-arm64-v8a-release.apk` sur presque tous les téléphones récents). Il suit les releases GitHub et propose chaque nouvelle version.
2. Sur le téléphone, ouvrir ce lien : **[ajouter Réserve à Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Didyme33/reserve)**, puis toucher ＋ et *Installer*.

Sans Obtainium : l'APK de la [dernière release](https://github.com/Didyme33/reserve/releases/latest), à installer à la main (et à refaire à chaque version).

Empreinte SHA-256 du certificat de signature, affichée par Obtainium sur la fiche de l'appli :
`B7:40:FE:EE:D7:AD:22:89:50:0B:9E:36:4A:0F:8E:DF:F1:C4:1A:1C:B6:E6:61:DB:0C:7F:3B:91:9E:ED:E8:B5`.
Les versions antérieures au 20/12/2026 étaient signées avec une autre clé : désinstaller une telle version avant d'installer la nouvelle.

## Ce que fait l'app

- **Catalogue** : 95 modèles (celui de Verbatim : transcription, traduction, voix, modèles de
  langage), rangés par usage. Chaque fichier a son URL, épinglée sur une révision
  précise du dépôt Hugging Face, sa taille et son empreinte SHA-256.
- **Téléchargement** : depuis `huggingface.co` et `*.hf.co` seulement ; les redirections sont
  suivies à la main pour vérifier chaque hôte. Reprise après coupure (`Range`), même après un
  redémarrage du téléphone. Empreinte vérifiée avant d'accepter un fichier : s'il ne correspond
  pas, il est effacé, jamais prêté. Wi-Fi seulement par défaut, avec exception possible.
- **Prêt** : une app de la famille demande un modèle et reçoit, en un seul appel, les
  descripteurs de tous ses fichiers, en lecture seule. Rien n'est copié.
- **Utilisé par** : chaque prêt note l'app et l'usage qu'elle déclare (« Verbatim · Résumé »).
  Supprimer un modèle encore utilisé demande confirmation en disant ce qui ne marchera plus.
- **Demande d'une app** : Verbatim ou Touche ouvrent une feuille de Réserve (« Verbatim demande un
  modèle… »). Rien ne se télécharge sans accord.
- **Reprendre les modèles de Verbatim** : une seule fois, sans rien retélécharger. Réserve vérifie
  d'abord que Verbatim sait emprunter un modèle (sinon rien ne bouge), puis, modèle par modèle,
  copie les fichiers que Verbatim lui montre en lecture seule, vérifie leur empreinte, et demande à
  Verbatim d'effacer sa copie. Il ne faut de place que pour le plus gros modèle.
- **Nouvelle version sur Hugging Face** : avant chaque installation, et à la demande depuis la fiche
  d'un modèle, Réserve compare la révision épinglée à la branche principale du dépôt (deux appels
  `paths-info`, sans rien télécharger des gros fichiers). Si un fichier a changé, elle le dit sans
  rien bloquer : date, message de l'auteur, taille et empreinte SHA-256 complète des deux versions.
  On garde la version vérifiée, ou on prend la nouvelle en connaissance de cause : elle est alors
  vérifiée contre l'empreinte annoncée par Hugging Face, la fiche affiche « Version remplacée », et
  on peut revenir à la version vérifiée. Pour un modèle installé, l'ancienne version reste prêtée
  jusqu'à ce que la nouvelle soit arrivée et contrôlée.
- **Exporter et importer un modèle** : chaque modèle s'exporte dans un fichier `.tar` (un manifeste
  `reserve.json`, puis ses fichiers), qui s'ouvre aussi avec `tar` sur un ordinateur. À l'import,
  sans réseau, chaque fichier est vérifié avant d'être rangé. Une archive d'une autre version que
  celle en usage demande accord, comme une nouvelle version.

## Comment une app emprunte un modèle

Android interdit à une app d'ouvrir par son chemin un fichier rangé chez une autre, même par
`/proc/self/fd/N` (SELinux, vérifié). L'app reçoit donc les **descripteurs** des fichiers, qu'elle
peut lire et projeter en mémoire. Mais les moteurs (LiteRT-LM, sherpa-onnx, Bergamot, llama.cpp)
veulent un chemin.

Une petite couche native, `essai/src/main/cpp/reserve_fs.c`, fait le lien : dans la bibliothèque
du moteur seulement, elle remplace les appels `open`, `fopen`, `stat`, `opendir`… (table
d'imports). Un chemin `/reserve/<modèle>/<fichier>` rend une copie du descripteur prêté ; les
autres chemins vont à la libc sans changement.

```kotlin
// Dans Verbatim ou Touche (code de essai/src/main/java/com/didyme/reserve/client)
val dir = Reserve.lend(context, "gemma-4-e2b-litert", "Résumé")   // « /reserve/gemma-4-e2b-litert »
// LiteRT-LM ≥ 0.20 (obligatoire pour le Gemma épinglé, à poids externes) : libLiteRt.so lit ces
// poids, elle se branche aussi.
for (lib in listOf("LiteRt", "litertlm_jni")) { System.loadLibrary(lib); ReserveFs.hook("lib$lib.so") }
Engine(EngineConfig(modelPath = "$dir/gemma-4-E2B-it.litertlm", …))
```

Vérifié sur émulateur : Gemma 4 E2B (2,59 Go, LiteRT-LM 0.18, version d’avant le 14/12/2026) répond, une voix Piper avec ses 355
fichiers de prononciation parle. Le cache de calcul de LiteRT reste propre à chaque app.

## Interface pour les apps

| Quoi | Comment |
|---|---|
| Permission | `com.didyme.reserve.permission.MODELS`, niveau signature : seules les apps signées avec la même clé |
| État des modèles | `query content://com.didyme.reserve.models/models` → `id, name, kind, size, installed, present, phase` (notifié à chaque changement) |
| Emprunter | `call("lend", id, {purpose})` → `paths[]`, `fds[]` (ou `error`) |
| Un seul fichier | `openFile content://com.didyme.reserve.models/files/<id>/<chemin>` |
| Demander un téléchargement | `Intent("com.didyme.reserve.action.INSTALL")` + `ids[]`, `purpose` |

Côté Verbatim (`com.didyme.verbatim.models`, même permission) : `query …/models` (modèles encore
chez Verbatim), `openFile …/files/<id>/<chemin>`, `call("check")`, `call("release", id)`.

## Essai de prêt

Le module `essai` est une petite app **sans permission Réseau** qui emprunte à Réserve la voix
française puis Gemma 4 (GPU ou CPU) et affiche ce qui marche, avec un rapport à copier. Elle sert
à vérifier le prêt sur le téléphone avant de brancher Verbatim et Touche.

## Architecture

```
app/src/main/java/com/didyme/reserve/
├── Reserve.kt            catalogue, magasin, file, réglages (partagés)
├── ModelsProvider.kt     prêt aux autres apps (permission signature)
├── catalog/              catalogue, versions acceptées à la place (Kotlin pur)
├── store/                Store (fichiers, registre des empreintes, usages), Net (seul accès réseau),
│                         Downloads (file), DownloadService, Updates (nouvelles versions),
│                         Archive + Tar (export/import), Archives (copie en arrière-plan)
└── ui/                   Accueil, Modèle, Téléchargements, Demande d'une app, Versions, Imports
essai/                    app d'essai + code client (ReserveFs.kt, Reserve.kt, reserve_fs.c)
```

Kotlin et vues Android, **aucune dépendance** pour Réserve elle-même (225 Ko).

## Compiler

```
./gradlew :app:assembleRelease                 # Réserve
./gradlew :essai:assembleRelease -Ppixel       # Essai de prêt, arm64 seulement
./gradlew :app:testDebugUnitTest               # tests JVM
```

Le catalogue `app/src/main/assets/catalog.json` est généré dans Verbatim (`bench-src/gen_catalog.py`).
Toutes ses URL pointent sur une révision vérifiée (`/resolve/<commit>/`), jamais sur `main` :
quand un auteur remplace un fichier, Réserve continue de télécharger celui dont l'empreinte est au
catalogue.

## Licence

GNU GPL v3 : voir `LICENSE`.
