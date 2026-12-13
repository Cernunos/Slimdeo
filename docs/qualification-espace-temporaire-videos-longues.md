# Espace temporaire des vidéos SDR longues

Base `f838133`, après intégration du [rapport d’espace disque](qualification-espace-temporaire.md). L’extension vise les deux familles déjà étudiées à 95 VMAF en sortie AV1/MKV. Le pic est consultable après **Analyser → Espace disque…**, pour les lignes dont la recette et les observations entrent dans le périmètre qualifié.

L’enveloppe longue couvre du H.264 SDR BT.709 en 4:2:0 8 bits, dans un MP4 sans audio ou un Matroska avec AAC LC stéréo à 32 kHz en copie. Les dimensions sont 1280 × 720 ou 1920 × 1080. La durée va de 30 à 180 s, la cadence moyenne du modèle de 10 à 25 images/s, avec au plus 1 800 images. Le plafond revient à 180 s à 10 images/s, 90 s à 20 images/s et 72 s à 25 images/s. Le corpus exerce des cadences constantes de 10, 20 et 25 images/s. Au-delà des limites, seul le rapport d’espace s’abstient pour cette ligne. Les critères de publication restent le gain strict et la preuve intégrale.

## Corpus et séparation des mesures

Le générateur déclare 8 scènes de calibration et 16 de réserve dans chaque famille. Les deux familles utilisent les mêmes séquences vidéo au sein d’une paire, en MP4 muet et en Matroska avec AAC LC stéréo à 32 kHz. Les graines et séquences de calibration diffèrent de celles de la réserve. Le corpus comprend des scènes calmes, des mouvements, de la texture et des ruptures de contenu, en 1280 × 720 et 1920 × 1080, entre 30 et 180 secondes et à 10, 20 ou 25 images/s. Avant les mesures, le plan du corpus a été scellé avec le SHA-256 `8206a41c8df8a2fd45f4d82b758028daf2cfeab512e55d4ef14a317f709ddd16`. Les manifestes de calibration et de réserve ont respectivement pour SHA-256 `2f3aa16d260d5474069e0e193407278c25fffa3e3e27992ea53a716f3275c2da` et `728b9eb15dcd35e64f05c6c78e3dc6aacbaf2f41c3a7e8b09af670f822e62d60`.

Le banc de la qualification courte mesure à nouveau une conversion complète du même média, à la même cible et avec la même recette. Un observateur indépendant relève les octets alloués dans le répertoire de destination, dédupliqués par inode, avec un intervalle demandé de 2 ms et des synchronisations aux frontières des phases et du lien de publication. Les pics peuvent échapper à cet échantillonnage, notamment sous charge. L’analyse des composants sépare le candidat, les références FFV1, les rapports XML vidéo, audio et VMAF et le reste du staging.

## Commandes de reproduction

Le rejeu utilise Temurin 25.0.5.1, Debian 13.7 sur ext4 avec blocs de 4 096 octets, et les FFmpeg et ffprobe 8.1.4 intégrés au DEB de la PR #35. Les sources sont générées avec FFmpeg `n8.1.4-18-g22b33bc196-20261210` et libx264 core 165. Elles occupent 3 834 796 215 octets. Utiliser des dossiers neufs et prévoir aussi la place pour les répertoires de travail.

```bash
./mvnw --batch-mode -DskipTests compile
mkdir -p target/long-workspace-bench
javac --release 25 -cp target/classes -d target/long-workspace-bench tools/MeasureWorkspacePeak.java
python3 tools/generate_long_workspace_corpus.py target/corpus-long \
  --ffmpeg /chemin/vers/le/generateur/ffmpeg --ffprobe /chemin/vers/ffprobe
python3 tools/measure_workspace_peak.py target/pics-longs-calibration calibration --workers 2 --timeout 1200 \
  --source silence=target/corpus-long --source aac-mkv-32000=target/corpus-long \
  --classpath target/classes:target/long-workspace-bench --media-dir /chemin/vers/media
python3 tools/measure_workspace_peak.py target/pics-longs-reserve reserve --qualify --workers 2 --timeout 1200 \
  --prune-published --min-free-gib 2 \
  --source silence=target/corpus-long --source aac-mkv-32000=target/corpus-long \
  --classpath target/classes:target/long-workspace-bench --media-dir /chemin/vers/media
python3 tools/summarize_workspace_peak_components.py target/pics-longs-reserve
```

Le banc valide les SHA-256 des fichiers d’entrée, garde le verdict de conversion et enregistre le pic et les composants dans les relevés. Une qualification réussie demande au moins douze publications estimées par famille, au moins 90 % de pics alloués couverts et un ratio médian borne haute sur pic observé au plus égal à 1,5. Les refus et abstentions restent visibles dans les résultats. Pour la calibration initiale, les observations du pic et des composants sont indépendantes de la présence d’une prévision activée dans l’application.

## Nature du pic et invariants

L’analyse explicite prépare ses extraits sur le volume temporaire du système. La conversion crée ses extraits, ses références, ses rapports et ses candidats sur le volume de destination. Le pic par volume ajoute au travail courant les sorties que les lignes précédentes y ont conservées. Au moment du lien de publication, le candidat et la sortie partagent le même inode et leurs blocs sont mesurés une seule fois.

- Sur le MP4 muet `c05-mur` (1080p, 30 s, 25 i/s), la préparation des extraits porte le pic à 57 573 376 octets alloués, pour un MKV final de 932 857 octets. Pendant la vérification intégrale, le maximum est bien inférieur.
- Sur `c06-ombre` (1080p muet, 45 s), la vérification atteint le pic total de 15 323 136 octets. Le candidat y occupe 14 880 768 octets et les rapports XML 430 080 octets.
- Sur `c02-verriere` (720p, 40 s, AAC copié), la vérification atteint aussi le pic total. Les XML représentent 737 280 octets sur 1 183 744, dont 352 256 pour l’audio et 172 032 pour VMAF. Ce cas dépasse le pic de préparation des extraits.

Le modèle d’espace utilise les mesures produites par l’analyse existante. Il combine le coût des extraits et celui de l’encodage avec vérification intégrale, sans lancer de conversion supplémentaire pour afficher le rapport. Le code de qualification et la composition des pics restent dans le domaine. L’infrastructure fournit les observations vidéo et les volumes. Le vérificateur de complexité Maven mesure `WorkspaceForecastModel` à 70 lignes déclarées et huit opérations, avec une complexité maximale de méthode de 9, sous le plafond de 12. Les frontières ArchUnit passent sans changement de plafond.

## Calibration et gel du modèle

Les 16 conversions de calibration publiées sont couvertes. Le 13 décembre 2026 à 15 h 29 CET, avant de lancer les conversions de réserve, la formule et les coefficients de la PR #38 ont été conservés et gelés avec l’enveloppe longue candidate. Le SHA-256 de la source du modèle gelé est `fd16304e06ec81e96863a71515addbbb0cbcbd6e711310293be103e821304cd7`. Les observations de calibration étaient produites par le banc de `main`. Les prévisions ci-dessous appliquent le modèle candidat à ces observations.

| Famille | Pics alloués couverts | Ratio médian [étendue] | Analyse, médiane [étendue], en s | Conversion, médiane [étendue], en s |
| --- | ---: | ---: | ---: | ---: |
| MP4 H.264 sans audio | 8/8 | 1,019 [1,002–1,102] | 17,326 [6,952–29,350] | 41,572 [11,385–66,131] |
| Matroska H.264 avec AAC LC stéréo 32 kHz copié | 8/8 | 1,024 [1,002–1,490] | 22,030 [6,692–26,844] | 49,407 [14,140–69,048] |

Sur la calibration, 13 pics sont atteints pendant la préparation des extraits et trois pendant la vérification intégrale. Le plafond de préparation combine les octets préparés, les extraits encodés, 500 octets par image de la fenêtre d’extraits et 4 Kio. Le plafond de vérification combine la borne haute du MKV, 1 000 octets par image et 20 Kio par seconde pour la copie AAC. Le modèle prend le maximum, augmenté de 32 Kio. L’espace retenu est plafonné au gain strict, soit au plus un octet sous la taille de l’original.

Le microbanc du calcul seul chronomètre 33,5 ns par appel en médiane, entre 14,5 et 150,6 ns, sur quinze séries de 200 000 appels et 256 observations synthétiques après dix chauffes. Cette mesure est un ordre de grandeur. Les temps d’analyse du tableau sont les durées du parcours existant avec encodage sur extraits. Les outils et les lectures nécessaires au rapport d’espace sont identiques à ceux de la PR #38.

## Résultats sur la réserve

Les deux familles passent les seuils de qualification avec le modèle gelé. Tous les candidats publiés sont estimés et tous leurs pics alloués sont couverts. Les publications couvrent huit sources en 720p et sept en 1080p par famille, dont `r16-plan-long` de 180 s à 10 images/s. Le [relevé par source](mesures-espace-videos-longues.tsv) conserve les 48 résultats, les tailles, les empreintes, les composants des pics et les temps bruts.

| Famille | Sources réservées | Publiées et estimées | Pics alloués couverts | Ratio médian [étendue] | Pic observé min–max, en octets |
| --- | ---: | ---: | ---: | ---: | ---: |
| MP4 H.264 sans audio | 16 | 15 | 15/15 | 1,027 [1,001–1,108] | 1 363 968–54 525 952 |
| Matroska H.264 avec AAC LC stéréo 32 kHz copié | 16 | 15 | 15/15 | 1,031 [1,001–1,167] | 1 359 872–54 525 952 |

`r12-eau` est refusé pour qualité dans les deux familles, à 89,190089 en VMAF intégral. Le score sur extraits est déjà sous la cible et l’analyse s’abstient pour ces deux sources. Leur pic de tentative est de 49 778 688 octets alloués. Aucun MKV n’est publié pour ces refus. Sur les autres sources, le VMAF intégral est compris entre 95,074336 et 99,612573. Vingt-six pics sont atteints pendant la préparation des extraits et quatre pendant la vérification. Pour les 30 publications, les relevés indépendants capturent le maximum logique enregistré dans les diagnostics, confirment un seul inode lors du lien et conservent le SHA-256 du résultat et celui de l’original.

| Famille publiée | Analyse explicite, médiane [étendue], en s | Conversion intégrale, médiane [étendue], en s |
| --- | ---: | ---: |
| Sans audio | 12,010 [6,404–49,378] | 41,251 [12,380–85,223] |
| AAC 32 kHz copié | 11,089 [4,716–40,157] | 31,066 [12,056–77,634] |

Ces durées ont été relevées avec des traitements concurrents sur l’hôte. Elles incluent le coût de l’analyse sur extraits existante et le contrôle de publication intégral. L’écart maximal entre deux relevés de pic sur les publications de réserve est de 387,089 ms.

## Séquences avec sorties conservées

Le rejeu suit le même ordre dans deux dossiers sur ext4 puis sur deux montages tmpfs distincts de 128 Mio. Il prend les sources `c01-atelier` puis `c02-verriere`, d’abord en MP4 muet puis en Matroska AAC. Une ligne à la fois, le banc conserve les sorties et ajoute leurs blocs alloués au pic de la conversion courante sur le même volume.

```bash
python3 tools/measure_workspace_peak.py target/pics-longs-sequence calibration \
  --source silence=target/corpus-long --source aac-mkv-32000=target/corpus-long \
  --classpath target/classes:target/long-workspace-bench --media-dir /chemin/vers/media \
  --limit 2 --workers 1 --timeout 600 --volume /chemin/vers/a --volume /chemin/vers/b
```

| Disposition | Lignes couvertes | Pic alloué observé, en octets | Borne haute, en octets | Sorties retenues, en octets alloués |
| --- | ---: | ---: | ---: | ---: |
| Deux dossiers sur le même ext4 | 4/4 | 24 850 432 | 27 724 963 | 17 489 920 |
| Deux volumes, tmpfs A | 2/2 | 24 735 744 | 27 547 616 | 16 953 344 |
| Deux volumes, tmpfs B | 2/2 | 1 282 048 | 1 941 612 | 536 576 |

Les bornes concordent avec `VolumeWorkspaceBudget.sequential` appliqué aux prévisions et à l’ordre des lignes. Les quatre sorties de chaque rejeu ont été relues après la dernière conversion, avec leurs tailles, blocs alloués et SHA-256 inchangés. Chaque publication réduit strictement la taille et atteint un VMAF intégral de 97,580633 ou 98,970517. Les deux séries utilisent le même manifeste d’ordre, de SHA-256 `722983649e31dba6da6e26ba340aba6481790daa147295c8a3d96de54c1797eb`. Sous charge, l’écart maximal entre deux relevés atteint 355,479 ms sur ext4 et 367,405 ms sur tmpfs. Les tableaux rapportent les maxima observés et concordants avec les maxima de phase enregistrés par la conversion.

## Parcours clavier et reprise

Sous JavaFX à 760 × 660, les douze catalogues passent par l’ouverture d’une collection, le raccourci d’analyse, Tab puis Espace sur **Espace disque…** et Échap. Le nom et le détail accessibles du volume sont présents, le focus revient au bouton et les lignes sélectionnées sont conservées. Selon la langue, 36 à 121 px de lignes sont effectivement visibles sous l’en-tête. En français et en allemand, F6 et les flèches permettent d’atteindre la ligne suivante et de lire le détail synchronisé. Sur le cas mixte, le rapport donne une ligne couverte sur deux. Un changement de cible de 95 à 97 invalide le rapport au clavier, et l’annulation ou la livraison tardive d’un résultat annulé ne rend aucun rapport périmé consultable. Ces contrôles utilisent JavaFX sous Xvfb et ses noms et états accessibles.

En français, l’ouverture d’une collection en mode extensions suivie d’une analyse du MP4 muet `c01-atelier` (720p, 30 s, 25 i/s) donne 17,24 Mio de pic, 5,2 Gio libres et 1 ligne couverte sur 1. Le résultat apparaît en 9,495 s sous charge. Le détail est accessible au clavier avec la ligne sélectionnée toujours visible, et le SHA-256 du MP4 est inchangé. Pour ce même MP4, la recherche par contenu bornée rend un résultat indéterminé lorsque l’atome `moov`, près de la fin du fichier, se trouve au-delà des 4 Mio de lecture. Le mode extensions permet l’analyse explicite après ouverture.

La recette Linux lance `tools/qualify_disk_space_linux.sh` avec les outils qualifiés disposant de libx264 pour la création de la mire. Sur des tmpfs de 2 Mio, huit tests sont passés, dont deux reprises du même plan sur un puis deux volumes. Après interruption à la vérification de la deuxième ligne, la reprise conserve l’ordre et la publication précédente, puis revalide les destinations devenues occupée et indisponible. Le staging de la ligne interrompue est nettoyé. Les SHA-256 des entrées, de la première sortie et de l’occupant sont stables. Ce test de reprise utilise un vérificateur déterministe.

Le scénario de capacité a également été rejoué avec les outils 8.1.4 du DEB et le seul appel de création de la mire confié au FFmpeg complet avec libx264. Avec 4 096 octets libres, la conversion échoue avec le diagnostic générique `Invalid ffprobe report` et nettoie sa zone de travail. À zéro octet libre, elle signale `INSUFFICIENT_SPACE`. Après libération, une vraie conversion est interrompue à l’entrée de `VERIFYING`, après l’encodage du candidat. Les 2 093 056 octets disponibles sont retrouvés, et les empreintes des fichiers protégés sont inchangées. La relance publie 141 778 octets à partir de 562 581, avec un VMAF intégral de 98,240284 sur 100 images.

## Non-régression de la découverte

Sur les classes de la branche, cinq ouvertures après chauffe retrouvent chacune un parcours, 192 sondes, trois empreintes et 46 167 octets vérifiés. Les 35 éditions et le démarrage restent à zéro parcours, zéro sonde et zéro lecture d’empreinte, mesures JFR comprises. Le scénario partiel retourne 270 lignes avec 256 sondes et 15 389 octets vérifiés en 3 202 ms. Le corpus comprend les mêmes 10 240 fichiers et le banc utilise le ffprobe 8.1.4 du DEB #35. Les délais ci-dessous ont été mesurés pendant des conversions concurrentes. [Commandes et corpus](qualification-sorties-verifiees.md#banc-de-10-240-fichiers)

| Étape | Médiane [étendue], en ms |
| --- | ---: |
| Démarrage | 0,644 [0,497–0,726] |
| Ouverture | 2 658,348 [2 584,636–3 618,572] |
| Recalcul | 9,629 [4,856–96,224] |
| Annulation du parcours | 2,195 [0,423–5,979] |
| Arrêt de la sonde | 3,363 [1,726–8,000] |

## Limites de qualification

- La réserve est synthétique. Les mesures d’allocation couvrent ext4 et tmpfs. NTFS, les volumes compressés, les quotas, les partages réseau et les cadences variables demandent des mesures dédiées. Le libre affiché reste celui que le processus voit au moment de l’analyse.
- Le pic d’une ligne et les blocs retenus ont des erreurs distinctes. Sur `r16-plan-long`, les bornes de pic de 18 447 402 octets sans audio et 18 446 658 octets avec AAC couvrent chacune les 18 432 000 observés. Les sorties occupent 6 529 024 et 8 044 544 octets alloués, contre des retenus projetés de 6 419 922 et 7 953 801 octets. Ces écarts peuvent se répercuter sur les lignes suivantes du volume. Les résultats des séquences physiques ci-dessus portent sur leur ordre et leurs quatre sources.
- L’intervalle demandé au banc est de 2 ms et le système peut différer des observations. La concordance avec les mesures logiques de la conversion renforce la lecture des maxima rencontrés. Le rapport reste une estimation et les contrôles de lancement restent en vigueur.
