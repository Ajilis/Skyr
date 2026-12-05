# Skyr

Notes de réunion privées sur Android : enregistrer, transcrire, résumer et interroger ses réunions **entièrement sur le
téléphone**, sans compte, sans serveur, sans bot dans l'appel.

Skyr porte sur Android les fonctionnalités et la philosophie de [Yogurt](https://github.com/FrigadeHQ/yogurt)
(Frigade, MIT). « Skyr » est un nom de travail.

> **État : jalon M4 en cours** (modèles de documents et partage PDF). L'enregistrement, l'import de fichiers, la transcription (whisper.cpp : Parakeet et
> Whisper) et les notes (llama.cpp : Gemma 4 ou Qwen3, selon la mémoire du téléphone) se font sur le téléphone.

## Principes

1. **Rien ne quitte le téléphone.** Le réseau ne sert qu'à télécharger les modèles (`ModelDownloader`, seule classe qui
   se connecte). Pas de télémétrie, et la sauvegarde cloud d'Android est désactivée.
2. **L'utilisateur décide.** Rien ne s'enregistre sans un geste ; l'appli rappelle de prévenir les participants.
3. **Modèles ouverts, choisis selon l'appareil.** Le catalogue reprend celui de Yogurt : mêmes fichiers, mêmes SHA-256.
4. **Des notes fiables plutôt que bavardes.** Les prompts de Yogurt sont repris mot pour mot.
5. **Petite à dessein.** Pas de framework d'injection, pas de bibliothèque de navigation, peu de dépendances.
6. **Données portables.** Une réunion = un dossier de fichiers lisibles (JSON, Markdown, WAV).

## Ce qui marche aujourd'hui

- Créer une note, écrire ses propres notes, enregistrer le micro en service de premier plan (WAV 16 kHz mono), reprendre
  un enregistrement, arrêter depuis l'appli ou la notification.
- Alerte quand Android coupe le micro (appel en cours) au lieu d'enregistrer du silence.
- Réparation d'un enregistrement interrompu par un plantage, reprise du traitement au redémarrage.
- Transcription sur le téléphone avec whisper.cpp : Parakeet TDT 0.6B v3 pour 25 langues européennes (et le mode
  automatique), Whisper small pour les autres. L'audio est lu par tranches de 30 s coupées dans les silences ; les
  passages muets sont sautés.
- Un service de premier plan garde en vie transcriptions, imports et téléchargements appli fermée, écran verrouillé.
  Un téléchargement coupé par le réseau reprend seul là où il s'était arrêté.
- Écran Réglages : langue des réunions, téléchargement des modèles de transcription (après accord, Wi-Fi seulement par
  défaut, vérification d'espace libre et du SHA-256), suppression. Les réunions qui attendaient un modèle repartent
  seules une fois celui-ci téléchargé.
- Après la transcription, « Que faire de cette transcription ? » : type de rencontre (réunion, visio, entretien,
  appel), puis un ou plusieurs documents à écrire : notes de réunion, compte rendu formel, compte rendu d'entretien,
  décisions, actions et responsables, mail de suivi, ou un modèle à vous (nom, consigne, sections). La
  transcription n'est lue qu'une fois pour tous. Les modèles réglés sur « Auto » s'écrivent seuls ; chaque document
  peut être modifié ou réécrit avec une consigne.
- Partage au choix : quels documents (et vos notes, la transcription en annexe), sous forme de PDF mis en page
  (compte rendu A4 dessiné sur le téléphone), de texte ou de fichier .md, toujours par le menu de partage d'Android.
  Le PDF porte le logo de C-Cure Systems en haut à droite (une autre image ou aucune, au choix dans les Réglages).
- Notes et titre écrits sur le téléphone avec llama.cpp, par le modèle que permet sa mémoire, comme Yogurt : Gemma 4
  E4B dès 12 Go, Gemma 4 E2B dès 8 Go, Qwen3 1.7B en dessous (modifiable dans Réglages). Les notes s'affichent pendant
  qu'elles s'écrivent ; le titre suivant réutilise ce que le modèle a déjà lu de la transcription.
- Partage de la réunion en Markdown par la feuille de partage Android.
- Import d'un fichier audio (MP3, M4A, WAV…) par le bouton « Importer » ou par « Partager » depuis une autre appli :
  décodage par Android, conversion en mono et rééchantillonnage à 16 kHz sur le téléphone.
- Tuile Réglages rapides : un geste ouvre une nouvelle note qui enregistre ; un second arrête l'enregistrement.
- Après 5 minutes sans son, l'appli et la notification proposent d'arrêter (sans jamais arrêter seules).
- Notes affichées en Markdown (titres, puces, gras).
- Dans `:core`, testé sur JVM : prompts de notes et d'Ask portés de Yogurt, découpage des longues réunions, nettoyage
  des réponses du modèle, catalogue et téléchargement vérifié des modèles, stockage en fichiers.

## Ce que le téléphone ne peut pas faire

Android interdit à une appli ordinaire de capter le son d'un appel passé **sur le téléphone** (VoIP ou téléphonique).
Skyr vise les réunions en salle, les appels passés sur un autre appareil avec le téléphone posé à côté, et les fichiers
audio importés. Détails dans le document de cadrage.

## Structure

```
core/   Kotlin pur (JVM), testé sans Android
  model/        Meeting, Segment, Notes
  store/        MeetingStore : un dossier par réunion
  audio/        WavWriter (WAV canonique, ajout, réparation), Resampler, SilenceDetector
  notes/        prompts, découpage et nettoyage portés de Yogurt ; NotesWriter ; Markdown
  documents/    modèles de documents (intégrés et personnels), leurs consignes, DocumentWriter
  ask/          prompt d'Ask et découpage en extraits (jalon M4)
  catalog/      catalogue de modèles, choix selon la RAM, téléchargement vérifié
  transcript/   découpage de l'audio en tranches, assemblage des sous-mots de Parakeet en lignes
  engine/       interfaces Transcriber / Llm / Embedder, formats de dialogue, nettoyage des balises, moteurs factices (tests)
  processing/   MeetingProcessor : transcription puis notes, reprise après plantage
  export/       export Markdown
speech/ whisper.cpp par le NDK (arm64-v8a) : pont JNI (src/main/cpp), LocalTranscriber
speech-armv82/  la même bibliothèque native compilée pour ARMv8.2 (dotprod, fp16), choisie au lancement
                si le processeur la supporte ; bien plus rapide
llm/    llama.cpp par le NDK (ARMv8.2 uniquement) : pont JNI (src/main/cpp), LocalLlm
app/    l'appli Android
  recording/    RecordingService (premier plan, micro) et son état
  processing/   ProcessingService : garde la transcription en vie en arrière-plan
  importing/    AudioImporter : fichier audio → audio.wav 16 kHz
  tile/         tuile Réglages rapides
  sharing/      PDF compte rendu (PdfDocument d'Android) et partage par FileProvider
  ui/           écrans Compose : liste des réunions, réunion, réglages et modèles, rendu Markdown
```

## Construire

Prérequis : Android Studio récent (AGP 9.5, Gradle 9.6), JDK 17 ou plus ; le NDK et CMake sont installés par Gradle.
whisper.cpp est un sous-module git :

```sh
git clone --recurse-submodules https://github.com/Ajilis/Skyr   # ou, dans un clone existant :
git submodule update --init
./gradlew :core:test          # tests de la logique, sans téléphone
./gradlew :app:assembleDebug  # APK de debug
```

Ou ouvrir le dossier dans Android Studio et lancer la configuration `app`. Android 12 (API 31) minimum ; la
transcription demande un processeur ARM 64 bits (pas d'émulateur x86).

## Feuille de route

| Jalon | Contenu |
| --- | --- |
| M0 | Squelette : enregistrement, stockage, prompts portés, moteurs factices |
| M1 | Enregistreur fiable sur vrais téléphones, import de fichiers audio, tuile Réglages rapides |
| M2 | Transcription locale : whisper.cpp (Parakeet + Whisper) compilé avec le NDK, téléchargement des modèles |
| M3 | Notes locales : llama.cpp, Gemma 4 E2B / E4B, mesures de vitesse et de mémoire |
| M4 | Ask et recherche : index, EmbeddingGemma, citations |
| M5 | Séparation des voix, calendrier, sauvegarde ZIP, écran « À propos », publication F-Droid |

## Licence

MIT (voir `LICENSE`). Le code porté de Yogurt garde la notice de Frigade : voir `NOTICE.md`.
