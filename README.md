# Skyr

Notes de réunion privées sur Android : enregistrer, transcrire, résumer et interroger ses réunions **entièrement sur le
téléphone**, sans compte, sans serveur, sans bot dans l'appel.

Skyr porte sur Android les fonctionnalités et la philosophie de [Yogurt](https://github.com/FrigadeHQ/yogurt)
(Frigade, MIT). « Skyr » est un nom de travail.

> **État : jalon M1 en cours.** L'enregistrement et l'import de fichiers fonctionnent ; la transcription et les notes
> passent par des moteurs factices, clairement signalés dans l'appli, en attendant whisper.cpp (M2) et llama.cpp (M3).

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
- Chaîne complète enregistrement → transcription → notes → titre, avec les moteurs factices.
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
  ask/          prompt d'Ask et découpage en extraits (jalon M4)
  catalog/      catalogue de modèles, choix selon la RAM, téléchargement vérifié
  engine/       interfaces Transcriber / Llm / Embedder + moteurs factices
  processing/   MeetingProcessor : transcription puis notes, reprise après plantage
  export/       export Markdown
app/    l'appli Android
  recording/    RecordingService (premier plan, micro) et son état
  importing/    AudioImporter : fichier audio → audio.wav 16 kHz
  tile/         tuile Réglages rapides
  ui/           écrans Compose : liste des réunions, réunion, rendu Markdown
```

## Construire

Prérequis : Android Studio récent (AGP 9.5, Gradle 9.6), JDK 17 ou plus.

```sh
./gradlew :core:test          # tests de la logique, sans téléphone
./gradlew :app:assembleDebug  # APK de debug
```

Ou ouvrir le dossier dans Android Studio et lancer la configuration `app`. Android 12 (API 31) minimum.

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
