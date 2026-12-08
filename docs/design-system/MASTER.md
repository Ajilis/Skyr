# Système de design de Skyr

La référence pour tout écran de Skyr : ce qu'un nouvel écran reprend, ce qu'une revue vérifie. Écrit d'après le skill
[UI UX Pro Max](https://github.com/nextlevelbuilder/ui-ux-pro-max-skill) (règles par priorité, liste de vérification
finale, règles Jetpack Compose) et d'après ce que fait déjà l'appli. Le code qui l'applique : `ui/theme/Theme.kt`
(couleurs), `ui/theme/Dimens.kt` (tailles), `ui/SkyrIcons.kt` (icônes).

Le générateur du skill, interrogé pour « notes de réunion privées, hors ligne, appli Android », propose un style plat,
un turquoise en couleur principale (#0D9488), Roboto et des transitions de 150 à 200 ms. Skyr suit ces choix, avec un
turquoise plus foncé (#0F766E) pour qu'un texte blanc y reste lisible (5,5:1 au lieu de 3,7:1), et sans l'accent orange
proposé : une seule couleur d'action suffit à une appli d'outil.

## Principes

1. **Calme et sûr.** Une appli de travail qu'on ouvre en réunion : rien ne clignote, rien ne presse, la confidentialité
   se lit (« rien n'a quitté l'appareil »).
2. **Le contenu d'abord.** Les notes, la transcription et les réponses prennent la place ; l'interface s'efface.
3. **Material 3, sans fantaisie.** Composants standard d'Android, que l'on sait déjà utiliser ; pas de style maison qui
   demanderait un apprentissage.
4. **Tout le monde.** Lisible à 200 % de texte, au soleil comme dans le noir, avec TalkBack, d'une main.

## Style

Plat : surfaces tonales de Material 3, pas d'ombre décorative, pas de dégradé. Les cartes signalent un message
(modèles manquants, agenda, enregistreur), pas une décoration. Coins Material (`MaterialTheme.shapes`), 8 dp pour les
petits éléments dessinés à la main.

## Couleurs

Deux jeux, au choix dans Réglages : **Material You** (les couleurs du téléphone, par défaut) ou **Skyr by C-Cure**.
Chacun en clair et en sombre, selon le téléphone. Un écran ne connaît que les rôles de `MaterialTheme.colorScheme`,
jamais une couleur écrite en dur. Seule exception : le fond blanc derrière l'aperçu du logo du PDF, qui figure le
papier.

| Rôle | C-Cure clair | C-Cure sombre | Usage |
|---|---|---|---|
| `primary` / `onPrimary` | #0F766E / #FFFFFF | #5FD4C4 / #00382F | actions, liens, onglet choisi |
| `primaryContainer` / `on…` | #D5F2EE / #0B4F49 | #0B4F49 / #C8F2EC | puces choisies, mise en avant douce |
| `secondaryContainer` / `on…` | #E1E9E8 / #0F1A19 | #2A3533 / #D2DEDB | ligne marquée de la transcription |
| `surface` / `onSurface` | #F6F8F8 / #0F1A19 | #0F1514 / #DEE4E3 | fonds et texte principal |
| `onSurfaceVariant` | #4B5B59 | #BFC9C7 | texte secondaire (dates, aides) |
| `outline` / `outlineVariant` | #6F7F7D / #C9D6D4 | #899391 / #3F4947 | bords de champs / séparateurs |
| `error` / `onError` | défaut Material | défaut Material | corbeille, erreurs |

Contrastes mesurés (texte : 4,5:1 au moins ; éléments graphiques porteurs de sens : 3:1) :

| Paire | Clair | Sombre |
|---|---|---|
| texte principal sur fond | 16,7 | 14,3 |
| texte secondaire sur fond | 6,7 | 10,9 |
| texte secondaire sur carte (`surfaceContainerHigh`) | 5,9 | 8,5 |
| turquoise (lien, bouton texte) sur fond | 5,1 | 10,3 |
| turquoise sur carte | 4,5 | 8,0 |
| texte sur bouton turquoise | 5,5 | 7,3 |
| bord de champ (`outline`) sur fond | 3,9 | 5,8 |
| corbeille : icône sur rouge | 6,5 | 7,7 |

Les séparateurs (`outlineVariant`, 1,4 et 2,0) sont décoratifs : ils aèrent, ils ne portent aucune information.
Material You garantit lui-même ses contrastes.

La couleur n'est jamais seule à dire quelque chose : l'état d'une réunion est écrit (« Prête », « Échec »), la
corbeille a son icône, une erreur a son texte.

## Typographie

Roboto, la police du système, avec l'échelle de Material 3 sans retouche :

| Style | Usage |
|---|---|
| `titleMedium` | titres de section, enregistrement en cours |
| `titleSmall` | titre d'un modèle de document, d'un événement |
| `bodyLarge` / `bodyMedium` | texte courant, notes, transcription |
| `bodySmall` | dates, aides, sources (12 sp, le plus petit) |
| `labelLarge` | titres de carte |

Les tailles suivent le réglage de texte du téléphone, jusqu'à 200 % : les onglets défilent plutôt que de couper un mot,
les titres passent sur deux lignes, rien n'a de hauteur fixe qui rognerait le texte.

## Espacements et tailles

Grille de 4 dp : **4, 8, 12, 16, 24, 32**. Une valeur hors grille est une erreur (la revue de décembre 2026 en a ôté
dix-sept) ; seul le trait de 1 dp d'une bordure y échappe, un trait n'étant pas un espacement.

- Marges d'écran : 16 dp. Entre les blocs d'un écran : 16 dp. Dans une carte : 16 dp de marge, 8 à 12 dp entre lignes.
- Largeur de lecture : **640 dp** au plus, centrée (`Modifier.readingWidth()`) ; sur un téléphone en portrait rien ne
  change, en paysage et sur tablette les lignes restent lisibles.
- Zone de toucher : **48 dp** au moins (`Dimens.TouchTarget`), même quand l'élément visible est plus petit (ligne de
  date, ligne de case à cocher).
- Ligne de liste : celle de `ListItem` (56 dp et plus), séparée par un `HorizontalDivider`.

## Icônes

Une seule famille, `SkyrIcons` : trait de 2 dp arrondi, dessin de Lucide, 24 dp (`Dimens.Icon`). Jamais d'emoji, jamais
d'icône pleine à côté d'icônes au trait. 16 dp (`Dimens.IconSmall`) seulement pour une icône décorative à côté d'un
petit texte (le crayon de la ligne de date).

- Une icône à côté d'un texte qui dit la même chose est décorative : `contentDescription = null`.
- Un bouton qui n'est qu'une icône a toujours un libellé (`contentDescription`), lu par TalkBack.
- Nouvelle icône : un chemin de Lucide ajouté à `SkyrIcons`, rien d'autre.
- Type de rencontre : un pictogramme par type, en tête de chaque ligne de la liste (disque de 40 dp sur
  `secondaryContainer`), sur les puces du choix et devant la ligne de date d'une réunion. Réunion : deux personnes
  (`users`) ; visio : caméra (`video`) ; entretien : deux bulles (`messages-square`) ; appel : combiné (`phone`) ; note
  sans type : feuille (`file-text`), sur un disque plus discret. Dans la liste, où le type n'est écrit nulle part
  ailleurs, TalkBack lit son nom.

## Mouvement

Les animations de Material 3 et de Compose, à leurs durées par défaut (de 150 à 300 ms selon la distance) ; pas
d'animation maison sans raison. Une liste anime l'arrivée et le départ de ses lignes (`animateItem`). Compose suit le
réglage « Supprimer les animations » du téléphone.

## Composants et comportements

- **Barre du bas** : trois destinations (Réunions, Demander, Réglages). Le retour système revient toujours à
  Réunions, puis quitte.
- **Réglages** : un accueil de rubriques en deux cartes (l'usage courant, puis le reste), chaque ligne une icône dans un
  rond teinté (plus discret pour la seconde carte), un nom, un résumé de l'état et un chevron ; une page par rubrique,
  flèche retour en haut. Au-delà de 840 dp, les rubriques à gauche (360 dp, celle ouverte surlignée) et la page à droite.
  Un bandeau `tertiaryContainer` en tête tant qu'un modèle indispensable manque. Interrupteurs sur toute la ligne
  (`toggleable`), titres de groupe en `titleSmall` couleur primaire.
- **Modèles d'IA** : jamais leur nom (sauf À propos › Licences) ; un niveau, une jauge de puissance (5 barres de
  14 × 6 dp, lue « Puissance 4 sur 5 ») là où il y a un choix, le poids, et des pastilles d'état : Installé
  (`primaryContainer`), À télécharger (`tertiaryContainer`), Recommandé et Facultatif (fond clair et contour).
- **Liste de réunions** : titre, puis date, durée et état, puis, s'il y en a, les détails sur une ligne (suivi · client
  · projet, tronquée), et une ligne de pastilles d'étiquettes dans leurs couleurs (celles qui ne tiennent pas attendent la
  réunion). Au-dessus, une rangée défilante de `FilterChip` : les suivis utilisés (avec leur
  icône), puis les étiquettes de la plus fréquente à la plus rare ; une étiquette choisie porte une coche. Les filtres
  s'ajoutent (toutes les étiquettes choisies) ; rien ne correspond : une phrase et « Effacer les filtres ». Toucher ouvre ; **glisser vers la gauche** découvre la
  corbeille (88 dp, sur `error`) ; une seule ligne ouverte à la fois, et toucher n'importe quelle ligne la referme.
- **Supprimer** : toujours deux chemins, le glissement et la corbeille de la barre du haut d'une réunion ; avec TalkBack,
  l'action « Supprimer la note ». Jamais de « Êtes-vous sûr ? » : une barre « Annuler » de 10 s, puis l'effacement.
- **Barre « Annuler »** (`Snackbar`) : pour tout ce qui se rattrape. Une seule à la fois.
- **Dialogue** (`AlertDialog`) : pour ce qui ne se rattrape pas (supprimer un modèle téléchargé) ou demande une saisie
  (date et heures, nom d'une voix).
- **Cartes** : un message qui appelle une action (télécharger les modèles, utiliser l'événement de l'agenda).
- **Onglets** d'une réunion : défilants, chacun aussi large que son mot.
- **Détails d'une réunion** : des `AssistChip` sous la ligne de date (nature, suivi, client, projet, lieu,
  étiquettes), puis « Modifier les détails », qui ouvre une feuille du bas (`ModalBottomSheet`) : champs, étiquettes en
  `FilterChip`, nouvelle étiquette, suivi, « Découvrir » et « Enregistrer ». Icônes : `building-2` (client), `folder`
  (projet), `map-pin` (lieu), `tag` (étiquette), `sparkles` (découvrir), cercle, horloge, cercle coché (suivi).
- **Couleurs des étiquettes** (`TagColors`, dans `:core`, et `TagLook`) : les mêmes que dans le PDF. Projet bleu,
  Commercial orange, Terrain vert, Client sarcelle, Prospect violet, Personnel rose ; les étiquettes de la personne
  prennent l'une de six autres teintes, toujours la même pour le même nom. Thème clair : fond pâle, texte foncé de la
  même teinte ; thème sombre : les deux inversés. Contraste d'au moins 6:1 entre fond et texte (vérifié par un test),
  et un contour de la teinte pour détacher la puce de la surface. Une étiquette de filtre non choisie n'a pas de fond :
  son mot et son contour sont dans sa teinte.
- **Champs** : toujours une étiquette visible (`label`), l'exemple en `placeholder`, l'erreur sous le champ.
- **Attente** : une barre de progression avec un pourcentage dès qu'on le connaît ; jamais d'écran figé.

## Accessibilité

- Ordre de lecture de TalkBack : celui de l'écran, de haut en bas.
- Chaque contrôle a un nom qui dit ce qu'il fait (« Supprimer la note », « Modifier la date et l'heure »).
- Les gestes ont une alternative : bouton ou action TalkBack.
- Rien ne repose sur la couleur seule ; contrastes ci-dessus.

## Vérifier

À chaque modification de l'interface, le workflow **Screenshots** dessine les écrans (`ScreenshotsTest`, Robolectric,
sans émulateur) et les publie sur la branche `shots/<branche>` : liste, réunion, transcription, glissement et barre
« Annuler », dialogue de date, Demander, Réglages ; en clair et en sombre, couleurs C-Cure et Material You, texte à
200 %, petit téléphone (360 dp), paysage et tablette. La revue regarde chaque image avec la liste ci-dessous.

- [ ] Aucune couleur en dur, aucune valeur hors de la grille de 4 dp.
- [ ] Zones de toucher de 48 dp au moins.
- [ ] Texte lisible et entier à 200 %, en clair et en sombre.
- [ ] Rien sous les barres du système, rien de caché derrière la barre du bas.
- [ ] Paysage et tablette : lignes de 640 dp au plus.
- [ ] Icônes de `SkyrIcons`, libellées quand elles sont seules.
- [ ] Chaque geste a son bouton ou son action TalkBack.

## Écarts assumés

Le skill recommande aussi Hilt pour l'injection de dépendances, la bibliothèque Navigation de Compose et des modules par
fonctionnalité. Skyr s'en passe : « petite à dessein » (README, principe 5) ; un `AppGraph` et un `enum` de
destinations suffisent à sa taille.
