# Réserve

<p align="center">
  <img src="docs/captures/installes.png" width="270" alt="Les modèles installés, la place occupée et les apps qui empruntent chacun d'eux">
  <img src="docs/captures/catalogue.png" width="270" alt="Le catalogue : Gemma, Qwen, TranslateGemma, Kroko…">
  <img src="docs/captures/verbatim.png" width="270" alt="Les modèles que Verbatim emprunte à Réserve">
</p>

[English](#english) · [Français](#français)

## English

**The AI models of my Android apps, stored once.**

Verbatim (voice recorder), Touche (keyboard) and Glyphe (text in images) need the same models:
Gemma 4 to summarize and rewrite, Parakeet and Kroko for dictation, Bergamot to translate, the
Piper voices. Rather than each downloading its own copy (2.6 GB for Gemma alone), they borrow them
from Réserve.

Réserve is **the only one** in the family with network access: to Hugging Face, for the models, and to `brouter.de` for the map of France.
The other apps can therefore drop their network permission: the text and audio they handle cannot
leave the phone, not even by mistake.

**Lookups for Alizée.** The voice assistant has no network either, so Réserve looks up four
things for it, and for no other app: an address (the phone's own address service receives the name
of the place), a shop or restaurant when that service only knows the town (the French public business
directory, `recherche-entreprises.api.gouv.fr`, receives its name and town), a show and its episodes (`api.deezer.com` receives the name of the show, without
account or key), and the public file of French fuel stations (`donnees.roulez-eco.fr`, the same
file for everyone: your position is not sent). Only the stations file is kept. The ⋮ menu turns
these lookups off.

The interface is in English or French: French on a phone set to French, English otherwise. On
Android 13 and later, it can also be chosen for this app alone (Settings › System › Languages ›
App languages).

### Install and get updates

1. Install [Obtainium](https://github.com/ImranR98/Obtainium/releases/latest) (`app-arm64-v8a-release.apk` on almost every recent phone). It follows GitHub releases and offers each new version.
2. On the phone, open this link: **[add Réserve to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Didyme33/reserve)**, then tap ＋ and *Install*.

Without Obtainium: the APK from the [latest release](https://github.com/Didyme33/reserve/releases/latest), installed by hand (again for every version).

SHA-256 fingerprint of the signing certificate, shown by Obtainium on the app's page:
`B7:40:FE:EE:D7:AD:22:89:50:0B:9E:36:4A:0F:8E:DF:F1:C4:1A:1C:B6:E6:61:DB:0C:7F:3B:91:9E:ED:E8:B5`.
Versions older than 20 December 2026 were signed with another key: uninstall such a version before installing the new one.

### What it does

- **Catalog**: 104 models (transcription, translation, voices, language models), sorted by use. A phone
  with a Tensor G6 also gets the Gemma made for it.
  Chinese is included for transcription, translation and voices.
  Each file has its URL, pinned to a precise revision of the Hugging Face repository, its size
  and its SHA-256 checksum.
- **Download**: from `huggingface.co` and `*.hf.co` only; redirects are followed by hand so that
  every host is checked. Resumes after a dropped connection (`Range`), even after a reboot. The
  checksum is verified before a file is accepted: if it does not match, the file is deleted,
  never lent. Wi-Fi only by default, with a possible exception.
- **Map of France** (951 MB, for Alizée): OpenStreetMap tiles prepared by [BRouter](https://brouter.de), from
  `brouter.de`. They are rebuilt every week, so there is no checksum to pin: the server gives the size, and
  each tile is checked with the sums it carries. *Update* fetches the current ones; the old ones stay lent until
  each new tile is verified. © OpenStreetMap contributors (ODbL).
- **Estelle, adapted on the phone**: this French voice (Pocket TTS, by Kyutai) needs a small change
  before the apps' speech engine can read it. Réserve downloads the public original, checks it,
  applies the change shipped in the app, then checks the result: if it is not exactly the expected
  file, it is never lent. This version speaks only with Estelle's voice and cannot imitate another.
- **Lending**: an app of the family asks for a model and receives, in a single call, read-only
  descriptors of all its files. Nothing is copied.
- **Used by**: each loan records the app and the use it declares (“Verbatim · Summary”). Deleting
  a model still in use asks for confirmation and says what will stop working.
- **Requests from an app**: Verbatim or Touche open a Réserve sheet (“Verbatim is asking for a
  model…”). Nothing downloads without your consent.
- **Take over Verbatim's models**: once, without downloading anything again. Réserve first checks
  that Verbatim can borrow a model (otherwise nothing moves), then, model by model, copies the
  files Verbatim shows it read-only, verifies their checksums, and asks Verbatim to delete its
  copy. Only the space of the largest model is needed.
- **New version on Hugging Face**: before each install, and on request from a model's page,
  Réserve compares the pinned revision with the repository's main branch (two `paths-info`
  calls, without downloading the large files). If a file changed, it says so without blocking
  anything: date, author's message, size and full SHA-256 of both versions. You keep the verified
  version, or knowingly take the new one: it is then checked against the checksum announced by
  Hugging Face, the page shows “Version replaced”, and you can go back to the verified version.
  For an installed model, the old version stays lent until the new one has arrived and been
  checked.
- **Export and import a model**: each model exports to a `.tar` file (a `reserve.json` manifest,
  then its files), which also opens with `tar` on a computer. On import, offline, each file is
  verified before being stored. An archive of a different version than the one in use asks for
  consent, like a new version.

### License

The models are downloaded from their authors and keep their own licences;
SenseVoiceSmall is by FunAudioLLM / FunASR, Alibaba Group ([FunASR Model License](https://github.com/QwenAudio/SenseVoice/blob/main/MODEL_LICENSE.md)).
Estelle: [Pocket TTS](https://huggingface.co/kyutai/pocket-tts) by Kyutai (CC BY 4.0), converted by [stephvax](https://huggingface.co/stephvax/pocket-tts-onnx) (CC BY 4.0) and modified by Réserve; the voice comes from [kyutai/tts-voices](https://huggingface.co/kyutai/tts-voices) (CC0).

GNU GPL v3: see `LICENSE`. The technical documentation below (how lending works, architecture,
build) is in French.

---

## Français

**Les modèles d'IA de mes apps Android, en un seul exemplaire.**

Verbatim (dictaphone) et Touche (clavier) ont besoin des mêmes modèles : Gemma 4 pour résumer et
reformuler, Parakeet et Kroko pour la dictée, Bergamot pour traduire, les voix Piper. Plutôt que
de les télécharger chacune de leur côté (2,6 Go rien que pour Gemma), elles les empruntent à
Réserve.

Réserve est **la seule** de la famille à avoir accès au réseau : à Hugging Face, pour les modèles, et à `brouter.de` pour la carte de France.
Les autres applis peuvent donc perdre leur permission Réseau : le texte et le son qu'elles
traitent ne peuvent plus quitter le téléphone, même par erreur.

**Recherches pour Alizée.** L'assistante vocale n'a pas de réseau non plus : Réserve cherche pour
elle, et pour aucune autre appli, quatre choses. Une adresse (le service d'adresses du téléphone
reçoit le nom du lieu), un commerce quand ce service ne connaît que la ville (l'annuaire public des
entreprises, `recherche-entreprises.api.gouv.fr`, reçoit son nom et la ville), une émission et ses épisodes (`api.deezer.com` reçoit le nom de l'émission,
sans compte ni clé), et le fichier public des stations-service (`donnees.roulez-eco.fr`, le même
pour tout le monde : la position n'est pas envoyée). Seul le fichier des stations est gardé. Le
menu ⋮ coupe ces recherches.

> État : **v0.2.1**. Téléchargement vérifié, prêt aux apps de la famille, reprise des modèles de
> Verbatim. Verbatim 0.8 emprunte ses modèles à Réserve et n'a plus de permission Réseau.
> Touche se branchera ensuite.

## Installer et recevoir les mises à jour

1. Installer [Obtainium](https://github.com/ImranR98/Obtainium/releases/latest) (`app-arm64-v8a-release.apk` sur presque tous les téléphones récents). Il suit les releases GitHub et propose chaque nouvelle version.
2. Sur le téléphone, ouvrir ce lien : **[ajouter Réserve à Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Didyme33/reserve)**, puis toucher ＋ et *Installer*.

Sans Obtainium : l'APK de la [dernière release](https://github.com/Didyme33/reserve/releases/latest), à installer à la main (et à refaire à chaque version).

Empreinte SHA-256 du certificat de signature, affichée par Obtainium sur la fiche de l'appli :
`B7:40:FE:EE:D7:AD:22:89:50:0B:9E:36:4A:0F:8E:DF:F1:C4:1A:1C:B6:E6:61:DB:0C:7F:3B:91:9E:ED:E8:B5`.
Les versions antérieures au 20/12/2026 étaient signées avec une autre clé : désinstaller une telle version avant d'installer la nouvelle.

## Ce que fait l'app

**Français ou anglais (v0.3.0)** : l'interface est en français sur un téléphone en français, en
anglais sinon. Depuis Android 13, on peut aussi choisir la langue de Réserve seule (Paramètres ›
Système › Langues › Langues des applis).

- **Catalogue** : 104 modèles, et sur un Tensor G6 le Gemma fait pour lui (celui de Verbatim : transcription, traduction, voix, modèles de
  langage), rangés par usage, avec le chinois pour la transcription, la traduction et les voix. Chaque fichier a son URL, épinglée sur une révision
  précise du dépôt Hugging Face, sa taille et son empreinte SHA-256.
- **Téléchargement** : depuis `huggingface.co` et `*.hf.co` seulement ; les redirections sont
  suivies à la main pour vérifier chaque hôte. Reprise après coupure (`Range`), même après un
  redémarrage du téléphone. Empreinte vérifiée avant d'accepter un fichier : s'il ne correspond
  pas, il est effacé, jamais prêté. Wi-Fi seulement par défaut, avec exception possible.
- **Carte de France** (951 Mo, pour Alizée) : dalles OpenStreetMap préparées par [BRouter](https://brouter.de), prises sur
  `brouter.de`. Elles sont refaites chaque semaine, donc sans empreinte à épingler : le serveur donne la taille, et
  chaque dalle est contrôlée par les sommes qu'elle porte. « Mettre à jour » prend celles du jour ; les anciennes
  restent prêtées jusqu'à ce que chaque neuve soit vérifiée. © les contributeurs d'OpenStreetMap (ODbL).
- **Estelle, adaptée sur le téléphone** : cette voix française (Pocket TTS, de Kyutai) demande une
  petite retouche avant que le moteur de voix des apps sache la lire. Réserve télécharge l'original
  public, le vérifie, applique la retouche livrée dans l'app, puis vérifie le résultat : si ce n'est
  pas exactement le fichier attendu, il n'est jamais prêté. Cette version ne parle qu'avec la voix
  d'Estelle et ne peut pas en imiter une autre.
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
├── store/                Store (fichiers, registre des empreintes, usages), Net (accès réseau pour les modèles), Outside (recherches d'Alizée),
│                         Downloads (file), DownloadService, Updates (nouvelles versions),
│                         Patch (retouche d'un fichier après téléchargement), Archive + Tar (export/import), Archives (copie en arrière-plan)
└── ui/                   Accueil, Modèle, Téléchargements, Demande d'une app, Versions, Imports
essai/                    app d'essai + code client (ReserveFs.kt, Reserve.kt, reserve_fs.c)
outils/estelle/           adapte.py (prépare la voix), retouche.py (écrit les retouches et le catalogue)
```

Kotlin et vues Android, **aucune dépendance** pour Réserve elle-même (environ 1 Mo, dont 0,75 Mo pour la voix d'Estelle).

## Compiler

```
./gradlew :app:assembleRelease                 # Réserve
./gradlew :essai:assembleRelease -Ppixel       # Essai de prêt, arm64 seulement
./gradlew :app:testDebugUnitTest               # tests JVM
RESERVE_RESEAU=1 ./gradlew :app:testDebugUnitTest   # avec le vrai téléchargement d'Estelle (174 Mo)
```

Le catalogue `app/src/main/assets/catalog.json` est généré dans Verbatim (`bench-src/gen_catalog.py`).
Toutes ses URL pointent sur une révision vérifiée (`/resolve/<commit>/`), jamais sur `main` :
quand un auteur remplace un fichier, Réserve continue de télécharger celui dont l'empreinte est au
catalogue.

## Licence

GNU GPL v3 : voir `LICENSE`.

Les modèles sont téléchargés chez leurs auteurs et gardent leur propre licence ; SenseVoiceSmall est de FunAudioLLM / FunASR, Alibaba Group ([FunASR Model License](https://github.com/QwenAudio/SenseVoice/blob/main/MODEL_LICENSE.md)).
Estelle : [Pocket TTS](https://huggingface.co/kyutai/pocket-tts) de Kyutai (CC BY 4.0), converti par [stephvax](https://huggingface.co/stephvax/pocket-tts-onnx) (CC BY 4.0) et modifié par Réserve ; la voix vient de [kyutai/tts-voices](https://huggingface.co/kyutai/tts-voices) (CC0).
