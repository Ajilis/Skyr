# Skyr

Notes de réunion privées sur Android : enregistrer, transcrire, résumer et interroger ses réunions **entièrement sur le
téléphone**, sans compte, sans serveur, sans bot dans l'appel.

Skyr porte sur Android les fonctionnalités et la philosophie de [Yogurt](https://github.com/FrigadeHQ/yogurt)
(Frigade, MIT). « Skyr » est un nom de travail.

> **État : version 1.7.0** (jalons M0 à M6, passes d'ergonomie, bibliothèque de modèles, détails des réunions, plusieurs fichiers par réunion, Réglages réorganisés, cinq modèles de notes au choix). L'enregistrement, l'import de
> fichiers, la transcription (whisper.cpp : Parakeet et Whisper), la séparation des voix (sherpa-onnx : TitaNet), les
> notes et documents (llama.cpp : Gemma 4 ou Qwen3 selon la mémoire du téléphone, Ministral 3 ou LFM3 au choix), la recherche et les réponses aux
> questions se font sur le téléphone.

## Principes

1. **Rien ne quitte le téléphone.** Le réseau ne sert qu'à télécharger les modèles (`ModelDownloader`, seule classe qui
   se connecte). Pas de télémétrie, et la sauvegarde cloud d'Android est désactivée.
2. **L'utilisateur décide.** Rien ne s'enregistre sans un geste ; l'appli rappelle de prévenir les participants.
3. **Modèles ouverts, choisis selon l'appareil.** Le catalogue reprend celui de Yogurt : mêmes fichiers, mêmes SHA-256.
   Deux modèles de notes s'y ajoutent, épinglés de la même façon et comparés aux autres sur des réunions en français
   ([docs/notes-models.md](docs/notes-models.md)).
4. **Des notes fiables plutôt que bavardes.** Les prompts de Yogurt sont repris mot pour mot.
5. **Petite à dessein.** Pas de framework d'injection, pas de bibliothèque de navigation, peu de dépendances.
6. **Données portables.** Une réunion = un dossier de fichiers lisibles (JSON, Markdown, WAV).

## Ce qui marche aujourd'hui

- Créer une note, écrire ses propres notes, enregistrer le micro en service de premier plan (WAV 16 kHz mono), reprendre
  un enregistrement, arrêter depuis l'appli ou la notification.
- Supprimer une note en la faisant glisser vers la gauche dans la liste, puis en touchant la corbeille, ou par la
  corbeille en haut d'une réunion ; « Annuler » la rend pendant quelques secondes, ensuite elle est effacée pour de bon
  (audio compris). Pas pendant l'enregistrement ou le traitement.
- Modifier à la main le jour, l'heure de début et l'heure de fin d'une réunion, en touchant sa ligne de date.
- Alerte quand Android coupe le micro (appel en cours) au lieu d'enregistrer du silence.
- Réparation d'un enregistrement interrompu par un plantage, reprise du traitement au redémarrage.
- Transcription sur le téléphone avec whisper.cpp : Parakeet TDT 0.6B v3 pour 25 langues européennes (et le mode
  automatique), Whisper small pour les autres. L'audio est lu par tranches de 30 s coupées dans les silences ; les
  passages muets sont sautés.
- Un service de premier plan garde en vie transcriptions, imports et téléchargements appli fermée, écran verrouillé.
  Un téléchargement coupé par le réseau reprend seul là où il s'était arrêté.
- Réglages : un accueil de sept rubriques, chacune avec une ligne qui dit où elle en est (Modèles d'IA, Réunions,
  Modèles de documents, Partage et PDF, Sauvegarde, Apparence, À propos), puis une page par rubrique ; sur tablette ou
  en paysage, les rubriques restent à gauche. Un bandeau propose de télécharger un modèle qui manque à une réunion.
  « Réunions » regroupe ce que Skyr fait seul après chaque transcription (séparer les voix, trouver étiquettes et
  détails, documents écrits seuls). Les modèles se présentent par un niveau (reconnaissance vocale Précise ou
  Multilingue ; notes Compact, Équilibré ou Avancé ; recherche et voix Léger), une jauge de puissance et leur poids ;
  leurs noms techniques ne figurent que dans À propos › Licences. Téléchargement après accord, Wi-Fi seulement par
  défaut, vérification d'espace libre et du SHA-256, suppression. Les réunions qui attendaient un modèle repartent
  seules une fois celui-ci téléchargé.
- Après la transcription, « Que faire de cette transcription ? » : type de rencontre (réunion, visio, entretien,
  appel), puis un ou plusieurs documents à écrire : notes de réunion, compte rendu formel, compte rendu d'entretien,
  décisions, actions et responsables, mail de suivi, ou un modèle à vous (nom, consigne, sections). La
  transcription n'est lue qu'une fois pour tous. Les modèles réglés sur « Auto » s'écrivent seuls ; chaque document
  peut être modifié ou réécrit avec une consigne.
- Bibliothèque de 21 modèles de documents, en français, adaptés aux modèles du téléphone (deux tableaux au plus) :
  réunions (COPIL, CODIR, procès-verbal, réunion d'équipe), projet (lancement, suivi, réunion technique, bilan,
  risques), commercial (rendez-vous client, découverte des besoins, négociation, visite, suivi, cahier des charges) et
  terrain (intervention, chantier, audit, diagnostic, incident, procédure). Activés dans Réglages, ils sont proposés à
  chaque réunion ; les autres sont à un toucher, triés selon le type de rencontre, et un titre qui en nomme un
  (« COPIL », « chantier ») le coche. « Importer des modèles » lit un JSON ou une archive ZIP au format
  « Professional Document Generator » ; la bibliothèque est dans `core/src/main/resources/library-templates.json`.
- Détails de chaque réunion : étiquettes (Projet, Commercial, Terrain, Client, Prospect, Personnel proposées, plus les vôtres),
  client ou prospect, projet ou affaire, lieu et suivi (à traiter, en cours, terminé). Skyr les trouve seul, sans
  jamais remplacer ce que vous avez saisi : les mots du titre (« prospect », « chantier », « devis »…), le groupe des
  modèles de la bibliothèque écrits, le lieu de l'événement de l'agenda, et, juste après le titre, une question de plus
  au modèle de notes qui choisit parmi vos étiquettes et relève client, projet et lieu s'ils sont nommés.
  « Découvrir » fait de même pour une réunion déjà écrite ; un interrupteur dans Réglages coupe tout. Ils s'affichent
  sous la date d'une réunion et dans la liste, qui se filtre par suivi et par étiquette ; la recherche et « Demander »
  les trouvent, les documents les connaissent (un compte rendu de chantier connaît son lieu), le PDF les reprend.
- Partage au choix : quels documents (et vos notes, la transcription en annexe), sous forme de PDF mis en page
  (compte rendu A4 dessiné sur le téléphone), de texte ou de fichier .md, toujours par le menu de partage d'Android.
  Le PDF porte le logo de C-Cure Systems en haut à droite (une autre image ou aucune, au choix dans les Réglages).
  Son cartouche reprend les étiquettes de la réunion, chacune dans sa couleur, la même que dans l'appli (fond pâle, texte foncé, lisible même
  imprimé en noir et blanc).
- Notes et titre écrits sur le téléphone avec llama.cpp, par le modèle que permet sa mémoire, comme Yogurt : Gemma 4
  E4B dès 12 Go, Gemma 4 E2B dès 6 Go, Qwen3 1.7B en dessous. Dans Réglages, on peut choisir aussi Ministral 3 3B
  en 8 bits (des notes détaillées et fidèles, mais lent, dès 8 Go) ou LFM3 1.7B (le plus rapide et le plus léger, mais moins fiable sur les
  chiffres ; licence gratuite pour le travail sous 10 M$ de chiffre d'affaires). Leur puissance, de 2 à 5, vient d'une
  comparaison sur deux réunions en français ([docs/notes-models.md](docs/notes-models.md)). Les notes s'affichent pendant
  qu'elles s'écrivent, avec un pourcentage (la lecture de la transcription par le modèle, mesurée, puis l'écriture,
  estimée) ; le titre suivant réutilise ce que le modèle a déjà lu de la transcription.
- Recherche dans les réunions depuis la liste : titres, détails, documents, notes et ce qui a été dit, sans tenir compte des
  accents ni des pluriels ; un résultat ouvre la réunion à l'endroit trouvé (la ligne de transcription marquée).
- « Demander à Skyr » : une question sur toutes ses réunions (« Qu'a-t-on décidé la semaine dernière ? », « Qu'a dit
  Claire sur le devis ? »). Les dates et les noms cités restreignent les réunions lues ; les passages sont trouvés par
  les mots et, si EmbeddingGemma 300M est téléchargé (facultatif, 0,33 Go), par le sens. La réponse, rédigée par le
  modèle de notes, cite ses sources : chaque citation ouvre l'extrait, puis la réunion à ce moment. Conversations
  gardées dans un historique.
- Onglet « Questions » d'une réunion : la même chose, sur cette réunion seule, à partir de sa transcription et de ses
  notes.
- Séparation des voix après la transcription, comme Yogurt (facultatif, TitaNet Large 0,1 Go) : fenêtres de 1,5 s,
  regroupement spectral sans connaître le nombre de personnes, puis « Personne 1 », « Personne 2 »… qu'un toucher
  renomme sur toutes leurs répliques. Les notes et documents utilisent ces noms.
- Agenda (facultatif) : l'événement du téléphone pendant lequel la réunion a eu lieu propose son titre et ses invités.
- Sauvegarde : un fichier ZIP (réunions, avec ou sans l'audio, modèles de documents, conversations) enregistré où l'on
  veut ; la restauration ajoute ce qui manque sans rien écraser.
- Écran « À propos » : promesse de confidentialité, code source, crédits et licences de chaque bibliothèque et modèle.
- Interface revue avec les règles du skill UI UX Pro Max : barre du bas (Réunions, Demander, Réglages), icônes d'une même
  famille avec leur nom pour les lecteurs d'écran, flèche de retour, champs avec un libellé visible, zones de toucher de
  48 dp ; couleurs du téléphone ou couleurs Skyr by C-Cure (contrastes d'au moins 4,5:1), en clair comme en sombre.
  Le système de design est écrit dans [`docs/design-system/MASTER.md`](docs/design-system/MASTER.md) ; à chaque
  modification de l'interface, le workflow `Screenshots` dessine les écrans (clair, sombre, texte à 200 %, petit
  téléphone, paysage, tablette) et les publie sur la branche `shots/<branche>`.
- Import d'un fichier audio (MP3, M4A, WAV…) par le bouton « Importer » ou par « Partager » depuis une autre appli :
  décodage par Android, conversion en mono et rééchantillonnage à 16 kHz sur le téléphone. La réunion prend la date
  de l'enregistrement, pas celle de l'import : date inscrite dans le fichier (la fin de l'enregistrement, moins sa
  durée), sinon date dans son nom, sinon date du fichier affichée par le sélecteur.
- Plusieurs fichiers d'une même réunion (une seconde partie, un second téléphone) : « Ajouter un enregistrement », en bas
  de la transcription, place un fichier à la suite de l'enregistrement de la réunion ou avant lui (sa date propose le
  choix). Seul ce fichier est transcrit ; ses lignes rejoignent celles de la réunion, les voix sont reconnues à nouveau
  sur l'ensemble (un nom donné à une voix la suit dans la nouvelle partie), puis les notes et les documents de la
  réunion sont réécrits : un seul compte rendu. Les heures de la réunion s'allongent d'autant.
- Tuile Réglages rapides : un geste ouvre une nouvelle note qui enregistre ; un second arrête l'enregistrement.
- Après 5 minutes sans son, l'appli et la notification proposent d'arrêter (sans jamais arrêter seules).
- Notes affichées en Markdown (titres, puces, gras).
- Dans `:core`, testé sur JVM : prompts de notes et d'Ask portés de Yogurt, découpage des longues réunions, nettoyage
  des réponses du modèle, index de recherche, dates et types de questions en français et en anglais, catalogue et
  téléchargement vérifié des modèles, stockage en fichiers.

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
  ask/          recherche et questions : index (search/), recherche par mots et par le sens, dates et noms,
                prompts d'Ask portés de Yogurt, citations, conversations (ask/)
  voices/       séparation des voix portée de Yogurt : fenêtres, regroupement spectral, noms des voix
  backup/       sauvegarde et restauration en ZIP
  catalog/      catalogue de modèles, choix selon la RAM, téléchargement vérifié
  transcript/   découpage de l'audio en tranches, assemblage des sous-mots de Parakeet en lignes
  engine/       interfaces Transcriber / Llm / Embedder, formats de dialogue, nettoyage des balises, moteurs factices (tests)
  processing/   MeetingProcessor : transcription puis notes, reprise après plantage
  export/       export Markdown
speech/ whisper.cpp par le NDK (arm64-v8a) : pont JNI (src/main/cpp), LocalTranscriber
speech-armv82/  la même bibliothèque native compilée pour ARMv8.2 (dotprod, fp16), choisie au lancement
                si le processeur la supporte ; bien plus rapide
llm/    llama.cpp par le NDK (ARMv8.2 uniquement) : pont JNI (src/main/cpp), LocalLlm (notes, réponses),
        LocalEmbedder (EmbeddingGemma, pour la recherche par le sens)
app/    l'appli Android
  recording/    RecordingService (premier plan, micro) et son état
  processing/   ProcessingService : garde la transcription en vie en arrière-plan
  importing/    AudioImporter : fichier audio → audio.wav 16 kHz
  tile/         tuile Réglages rapides
  sharing/      PDF compte rendu (PdfDocument d'Android) et partage par FileProvider
  voices/       LocalVoices : TitaNet par sherpa-onnx
  calendar/     CalendarLookup : l'événement de l'agenda du téléphone
  ui/           écrans Compose : liste des réunions et recherche, réunion, Demander à Skyr, réglages et modèles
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

La construction télécharge une fois l'AAR publié de sherpa-onnx (50 Mo) depuis GitHub et vérifie son SHA-256 ; seules
ses bibliothèques ARM 64 bits entrent dans l'appli. whisper.cpp et llama.cpp, eux, sont compilés depuis leurs sources.

Ou ouvrir le dossier dans Android Studio et lancer la configuration `app`. Android 12 (API 31) minimum ; la
transcription demande un processeur ARM 64 bits (pas d'émulateur x86).

## Versions et signature

Les versions publiées sont sur la page [Releases](https://github.com/Ajilis/Skyr/releases) : un APK signé avec la clé de
C-Cure et son empreinte SHA-256. Le workflow `release` les construit à partir d'une étiquette `v1.0.0` (ou depuis
Actions › Release › Run workflow) et les signe avec la clé de C-Cure, celle de C-Cure Store, rangée dans les secrets
du dépôt sous les mêmes noms que dans `Ajilis/c-cure-store` : `STORE_KEYSTORE_BASE64`, `STORE_KEYSTORE_PASSWORD`,
`STORE_KEY_ALIAS` et `STORE_KEY_PASSWORD`. La clé n'est jamais dans le dépôt ; le workflow refuse de publier un APK
dont le certificat n'est pas celui de C-Cure (`85e87b6a…d38e`, épinglé dans le catalogue C-Cure).

La signature (`scripts/sign-release.sh`) place la clé de développement (`app/debug.keystore`) avant celle de C-Cure
(rotation de clé du schéma de signature APK v3) : un téléphone qui avait une version de test passe à la version publiée
sans rien perdre. Ensuite, les versions de test signées avec la clé de développement ne s'installent plus par-dessus.

Une version 1.2.3 porte le numéro interne 10203 ; les versions de test, le numéro de leur construction sur GitHub.

## Feuille de route

| Jalon | Contenu |
| --- | --- |
| M0 | Squelette : enregistrement, stockage, prompts portés, moteurs factices |
| M1 | Enregistreur fiable sur vrais téléphones, import de fichiers audio, tuile Réglages rapides |
| M2 | Transcription locale : whisper.cpp (Parakeet + Whisper) compilé avec le NDK, téléchargement des modèles |
| M3 | Notes locales : llama.cpp, Gemma 4 E2B / E4B, mesures de vitesse et de mémoire |
| M4 | Modèles de documents (notes, compte rendu, décisions, actions…), partage au choix, PDF compte rendu |
| M5 | Recherche et questions : index, EmbeddingGemma, citations |
| M6 | Séparation des voix, agenda, sauvegarde ZIP, écran « À propos » |

Publication (F-Droid ou autre) : pas prévue pour l'instant. Pour F-Droid, il faudrait aussi compiler ONNX Runtime
depuis ses sources au lieu de prendre l'AAR publié de sherpa-onnx.

## Licence

MIT (voir `LICENSE`). Le code porté de Yogurt garde la notice de Frigade : voir `NOTICE.md`.
