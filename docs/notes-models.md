# Les modèles de notes de Skyr : puissance comparée

Mesuré en décembre 2026 avec `tools/model-check` (workflow « Model check »), pour fixer la jauge de puissance des
Réglages sur une seule échelle. Les chiffres publiés par chaque éditeur ne suffisent pas : ils ne portent ni sur des
notes de réunion, ni sur le français, ni sur le prompt de Skyr.

## Méthode

- Deux réunions inventées en français, dont on connaît chaque fait :
  - `reunion.txt` : 8 minutes, trois personnes nommées, un budget, des dates, une condition (diagnostic amiante) ;
  - `prospect.txt` : un appel commercial enregistré par « You », avec un chiffre corrigé en cours de route (6 caméras
    de parking ramenées à 4), un appel personnel à laisser de côté et le prix d'un concurrent.
- Pour chaque modèle, le prompt de notes de Skyr (`NotesWriter`), son format de conversation (`ChatFormat`) et ses
  réglages d'échantillonnage (`Sampling`), tels que l'appli les envoie.
- llama.cpp à la version de Skyr (sous-module), sur le processeur d'un serveur GitHub Actions (4 cœurs), graine fixe.
  Deux passages : les notes sont identiques d'un passage à l'autre, seules les vitesses changent avec la machine.
- Notes relues ligne par ligne contre la transcription : erreur = un fait faux, inventé ou attribué à la mauvaise
  personne. Les oublis comptent dans la complétude, pas dans les erreurs.

## Résultats

| Modèle | Fichier | Erreurs (réunion + appel) | Complétude | Écriture | Lecture | Notes de la réunion |
|---|---|---|---|---|---|---|
| Gemma 4 E4B | 5,15 Go | 3 (2 + 1) | bonne, concise | 0,5 × | 0,3 × | 65 s |
| Gemma 4 E2B | 3,35 Go | 4 (2 + 2) | très bonne | 1 × | 1 × | 39 s |
| Ministral 3 3B (4 bits) | 2,15 Go | 7 (6 + 1) | très bonne | 0,5 × | 0,2 × | 85 s |
| Qwen3 1.7B | 1,83 Go | 6 (3 + 3) | faible, notes courtes | 0,6 × | 0,3 × | 50 s |
| LFM3 1.7B | 1,05 Go | 9 (4 + 5) | bonne | 1,45 × | 0,5 × | 33 s |

Vitesses relatives à Gemma 4 E2B (moyenne des deux passages) ; temps : premier passage, 2 400 jetons de transcription
lus et 400 à 760 écrits. Sur téléphone les temps sont plus longs, l'ordre devrait rester le même.

Ce que les erreurs veulent dire :

- **Gemma 4 E4B** : une tâche attribuée à « You » au lieu de Claire, l'option de formation mal comprise.
- **Gemma 4 E2B** : « bâtiment B » au lieu de C une fois, l'option de formation ; il oublie la visite du 7 janvier.
  Le plus complet sur l'appel commercial. Lit la transcription deux à cinq fois plus vite que les autres.
- **Ministral 3 3B** : sur la réunion, des années inventées (« 16 mars 2024 », « 21 décembre 2023 »), un prix
  attribué au mauvais poste, une acceptation du client qui n'a pas eu lieu ; sur l'appel, presque parfait sauf le
  total de caméras (15 au lieu de 22). Le plus lent à lire.
- **Qwen3 1.7B** : la date limite du diagnostic fausse, la proposition envoyée par la cliente au lieu de « You » ;
  titres en anglais (« Next steps »). Sur un Pixel 6a, il avait écrit tout en anglais.
- **LFM3 1.7B** : sur l'appel, une décision inventée (« Choix retenu : 33 000 € ») et la correction 6 → 4 caméras
  ratée ; avec le prompt court des petits modèles, un devis à 45 500 € au lieu de 48 500 €. Le plus rapide à écrire.

Les indices publics ne départagent pas ces modèles : Artificial Analysis leur donne des scores voisins (6 pour Gemma 4
E2B sans raisonnement, 7 pour Ministral 3 3B, 6 pour LFM3 1.7B en raisonnant), et Liquid AI annonce pour LFM3 un
meilleur suivi d'instructions que Gemma 4 E4B (IFEval 96,7 contre 90,0). Aucun ne mesure des notes de réunion en
français ni la fidélité aux faits, ce qui compte ici.

## Écarté : LFM2.5-8B-A1B (Liquid AI)

Le plus gros modèle de Liquid AI qui tienne sur un téléphone (il n'existe pas de LFM3 plus gros que 1.7B) : 8,3
milliards de paramètres dont 1,5 actif par mot, 4,84 Go en 4 bits, même licence que LFM3. Testé sur les deux mêmes
réunions, au même format que LFM3 (pensée donnée vide), puis avec son raisonnement.

- **Il raisonne toujours** : même avec la pensée donnée vide, il rouvre une réflexion de 1 300 à 1 800 jetons avant les
  notes. Son modèle de conversation n'a pas d'interrupteur.
- **Notes coupées** : avec la limite de Skyr (2 048 jetons écrits), les notes de l'appel commercial s'arrêtent avant
  les prochaines étapes.
- **Lent** : environ 2 minutes par réunion sur le serveur de test, où Gemma 4 E2B en met de 40 à 80 ; il lit la
  transcription à 61 jetons par seconde, trois à sept fois moins vite que Gemma 4 E2B.
- **Pas plus fidèle** : 24 portes au lieu de 34, une « option application mobile à 600 € » inventée, les travaux
  « démarrés le 7 janvier » (c'est la visite), la correction 6 → 4 caméras ratée ; et une fois, des notes entièrement
  en anglais.

Il n'entre pas dans le catalogue. `ChatFormat` garde son format (`lfm2moe`) pour refaire la mesure.

## Ministral 3 : le 3B moins compressé, et le 8B

Même prompt, même format, même échantillonnage que le 3B (le modèle de conversation des quatre fichiers est le même).
Gemma 4 E2B et le 3B en 4 bits ont tourné sur la même machine pour comparer les vitesses : leurs notes sont
identiques à celles des passages précédents.

| Modèle | Fichier | Erreurs (réunion + appel) | Temps, réunion (E2B : 86 s) | Écriture | Lecture |
|---|---|---|---|---|---|
| Ministral 3 3B, 4 bits (Q4_K_M, Mistral) | 2,15 Go | 7 (6 + 1) | 196 s | 0,48 × | 0,24 × |
| Ministral 3 3B, 8 bits (Q8_0, Mistral) | 3,65 Go | 4 (2 + 2) | 314 s | 0,36 × | 0,15 × |
| Ministral 3 8B, 4 bits (Q4_0, Bartowski) | 4,94 Go | 5 (4 + 1) | 470 s | 0,26 × | 0,09 × |
| Ministral 3 8B, 3 bits (IQ3_M, Bartowski) | 3,99 Go | 3 (3 + 0) | 613 s | 0,14 × | 0,17 × |

- **Le 3B en 8 bits** fait deux fois moins d'erreurs qu'en 4 bits : plus d'attribution inventée ni de prix au mauvais
  poste. Il garde les années ajoutées (« 16 mars 2024 ») et compte 22 caméras sans détailler les 3 de la zone
  pharmaceutique.
- **Le 8B** écrit les notes les plus complètes (prochaine réunion, appel au client, délai des ventouses), mais il est
  de 5 à 7 fois plus lent que Gemma 4 E2B. En 4 bits, il ajoute aussi les années et se trompe sur le devis initial.
- Aucun ne fait mieux que Gemma 4 E4B (3 erreurs), qui est deux fois plus rapide que le meilleur d'entre eux.
- **Retenu : le 3B en 8 bits**, avec une phrase de plus dans le message système de Skyr pour Ministral (« n'ajoute
  jamais une année qui n'a pas été dite »). Repassé sur les deux réunions : plus aucune année inventée (la seule,
  2028, a été dite), le planning rendu à Claire, et 2 erreurs en tout (la formation à 600 € pour deux sessions au
  lieu d'une, la proposition « envoyée au comité d'achat » au lieu de la cliente). Ses notes oublient un peu plus
  (le comité du 8 janvier, la vérification des alarmes Arcan).
- Les trois remettent à « You » le planning de Claire, comme Gemma 4 E4B.

## Écarté : Luciole (LINAGORA, OpenLLM-France)

La famille de modèles français ouverts (Apache 2.0), version Instruct 1.1 : 1B (Transformer, `nemotron`) et 8B
(hybride Mamba/Transformer, `nemotron_h`) ; le 23B est trop gros pour un téléphone. Son propre message système et
l'échantillonnage de son Modelfile (température 0,2, top-k 20, top-p 0,95, min-p 0,1). Qwen3 1.7B et Gemma 4 E2B ont
tourné sur la même machine (E2B : 84 s pour la réunion).

| Modèle | Fichier | Erreurs (réunion + appel) | Temps, réunion | Écriture | Lecture |
|---|---|---|---|---|---|
| Luciole 1B, 4 bits (Q4_K_M) | 1,02 Go | 18 environ (10 + 8) | 119 s | 0,86 × | 0,62 × |
| Luciole 1B, 8 bits (Q8_0) | 1,68 Go | 15 et plus (7 + 8), appel coupé | 92 s | 0,74 × | 0,49 × |
| Luciole 8B, 4 bits (Q4_K_M) | 4,96 Go | 6 (4 + 2) | 336 s | 0,34 × | 0,10 × |

- **Luciole 1B** invente : Géodis devient un fournisseur, un devis à 48 200 €, une visite le 14 janvier, des années
  (« octobre 2024 », « 15 février 2025 »), « 4 caméras par quai ». En 8 bits, les notes de l'appel tournent en boucle
  jusqu'à la limite de longueur. Inutilisable pour des notes, au-dessous de Qwen3 1.7B et de LFM3 1.7B.
- **Luciole 8B** écrit des notes complètes et en bon français, mais avec 6 erreurs (une année inventée, « 2025 », des
  prix par session, une marge de 4 jours) ; il lit la transcription dix fois moins vite que Gemma 4 E2B et pèse
  autant que Gemma 4 E4B, plus fidèle et deux fois plus rapide.
- Sa fiche le dit elle-même : l'entraînement à suivre des consignes s'est fait presque entièrement en anglais, et le
  modèle hallucine facilement. Une prochaine version plus française pourra être remesurée (`ChatFormat` garde son
  format).

Les notes varient d'une machine à l'autre (de petits écarts de calcul font diverger le texte) : sur ce passage, Gemma 4
E2B a écrit d'autres notes, avec environ 3 erreurs au lieu de 4. Les comptes sont donc des ordres de grandeur, mais le
classement tient.

## Échelle retenue (Réglages › Modèles d'IA › Notes)

| Niveau affiché | Modèle | Puissance | Mémoire conseillée |
|---|---|---|---|
| Avancé | Gemma 4 E4B | 5 | 12 Go |
| Équilibré | Gemma 4 E2B | 4 | 6 Go |
| Détaillé | Ministral 3 3B, 8 bits | 4 | 8 Go |
| Compact | Qwen3 1.7B | 2 | — |
| Rapide | LFM3 1.7B | 2 | 4 Go |

Le choix automatique ne change pas (Gemma 4 E4B, E2B ou Qwen3 selon la mémoire). LFM3 n'est pas proposé d'office :
il invente plus que Qwen3, et sa licence (LFM Open License v1.0) ne couvre l'usage commercial que pour les
organisations de moins de 10 millions de dollars de chiffre d'affaires annuel. Ministral 3 3B est livré en 8 bits,
deux fois plus fidèle qu'en 4 bits pour 1,6 fois plus de temps : aussi fidèle qu'Équilibré, d'où la même puissance,
mais près de quatre fois plus lent que lui. Il demande 8 Go : ses 3,65 Go de poids sont tous en mémoire, plus environ
0,9 Go de cache à 8 000 jetons.

## Refaire la mesure

Ajouter le modèle à `tools/model-check/models.txt` (le workflow donne URL, taille, SHA-256 et format de conversation),
régénérer `tools/model-check/prompts/` avec `NotesWriter` et `ChatFormat`, pousser : le workflow écrit les notes de
chaque modèle et ses vitesses dans son journal.
