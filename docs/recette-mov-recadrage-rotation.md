# Triage de six MOV refusés après la qualification `mebx`

Les mesures ci-dessous décrivent la qualification historique du recadrage avec métadonnées Matroska. Le rendu actuel inscrit l’orientation dans le raster AV1. Utiliser le code et les outils du lot historique pour reproduire exactement les mesures ci-dessous. [Recette portrait actuelle](qualification-portrait-telephones.md)

## Diagnostic

La recette de référence utilise `main` au merge de la PR #44 (`ffd516f`) et FFmpeg/ffprobe 8.1.4 embarqués. Les six sources privées ont été inspectées localement. Le lot manuel complet rapporté contient 32 fichiers, 6 publications, 26 refus et 645 Mio de gain. Le rejeu couvre les six MOV soumis, avec des résultats anonymisés.

Les six MOV contiennent du H.264 `avc1` 1 440 × 1 080, AAC LC mono à 44,1 kHz et deux `mebx`. Le contrôle des descriptions, paquets et chronologies `mebx` réussit sur les six entrées. Le refus initial `UNSUPPORTED_VIDEO_METADATA` se produit au précontrôle en 23,3 à 92,3 ms. Il est lié à une ouverture propre de 1 308 × 980 (66 px de recadrage de chaque côté et 50 px en haut et en bas) et à une matrice de rotation à −90°. Le contrôle isolé des pistes `mebx` prend 73 à 226 ms.

| Cadence des images décodées | Sources | Observation |
| --- | ---: | --- |
| Constante à 20 ou 15 images/s | 2 | Les deux sont compatibles avec une preuve intégrale de la chronologie à 1 ms. |
| Proche de 29,97 images/s | 1 | Les départs s’écartent d’au plus 0,900 ms du pas nominal. Deux durées s’en écartent de 1,633 ms sur une horloge dont le pas est de 1,667 ms. Le précontrôle existant conserve son plafond de 1 ms. |
| Variable | 3 | Les clips alternent entre 50 et 58,333 ms, ou entre 58,333 et 66,667 ms. Le `r_frame_rate` signalé de 120 images/s donnerait des écarts de présentation supérieurs à 2,5 s. |

## Prototype sur les deux sources à cadence constante

Le transcodage direct AV1/MKV testé avec `-apply_cropping codec -noautorotate` perd le recadrage et la rotation en sortie. Un prototype encode le raster complet en AV1 dans un MP4 de travail, applique la matrice à `tkhd` et ajoute la description `clap`, puis remultiplexe la vidéo en copie dans le MKV avec l’audio et la pièce jointe caméra. Le MKV porte les quatre valeurs de recadrage et la rotation restituée lors du décodage. Le raster de 1 440 × 1 080 et le rendu de 980 × 1 308 sont tous deux vérifiés. Le recadrage et la rotation explicites de la source donnent le même raster présenté que le décodage avec application automatique de ses métadonnées.

| Source privée | Images | Taille source → sortie (octets) | VMAF intégral du raster | VMAF intégral à l’affichage |
| --- | ---: | ---: | ---: | ---: |
| A, 20 images/s | 63 | 5 814 800 → 1 171 911 | 95,156987 | 95,147506 |
| B, 15 images/s | 47 | 5 891 855 → 1 599 188 | 95,962921 | 95,977985 |

Pour ces deux sorties de travail, le PCM décodé correspond à celui des sources, les paquets et chronologies `mebx` correspondent à l’archive et la mesure chromatique dépasse 46 dB. L’écart de départ, de durée et de fin des images reste au plus à 0,667 ms. Les six originaux et la destination occupée conservent leurs empreintes. L’essai de conversion vers cette destination renvoie `DESTINATION_EXISTS`.

Ce prototype a servi de référence au parcours intégré ci-dessous. Les quatre sources hors cadence constante stricte demandent une preuve adaptée à leur chronologie.

## Parcours intégré et périmètre

La référence du banc est `main` après la fusion de la PR #45 (`e913c58`). La branche de livraison repart de `main` à `653fb11` après l’intégration du correctif de volume à un bloc libre de la PR #41. Ajouter le MOV, garder **Audio automatique** et **Rendu d’origine**, lancer **Analyser**, puis approuver la conversion. La recherche d’un réglage mesure à la fois le raster et l’image affichée. La valeur de qualité présentée pour cette recette est la plus faible des deux mesures.

| Élément | Périmètre du profil |
| --- | --- |
| Source | QuickTime avec H.264 `avc1` SDR 4:2:0 sur 8 bits, progressif, cadence vérifiée, raster 1 440 × 1 080 et pixels carrés. L’absence de rapport d’aspect déclaré est traitée comme des pixels carrés. La réserve exerce P3 D65 pleine plage, transfert BT.709 et matrice SMPTE 170M. |
| Affichage | Quatre marges de 66 px à gauche et à droite et de 50 px en haut et en bas. La matrice affine complète doit correspondre au quart de tour de −90° utilisé par la source. |
| Pistes | AAC LC mono à 44,1 kHz et deux `mebx` au profil déjà qualifié. La recette automatique conserve le PCM décodé dans une piste FLAC mono. |
| Sortie | AV1/MKV avec raster 1 440 × 1 080, quatre `PixelCrop*` et rotation équivalente. Le décodage de recette et le comparatif de Slimdeo restituent une image orientée correspondant à 980 × 1 308. Les données `mebx` et leur chronologie restent vérifiables dans la pièce jointe caméra. |

Le transcodage encode le raster complet dans un MP4 AV1 intermédiaire. Slimdeo vérifie la structure de ce MP4 et complète sa dernière boîte `moov`. Les octets des données médias et leurs positions restent en place. Le remux copie les paquets AV1 dans le MKV, enregistre l’audio et joint l’archive reconstruite depuis le MOV. Le MKV restitue l’orientation canonique à l’origine du repère d’affichage. La translation QuickTime d’origine reste disponible dans le `moov` de l’archive. Les fichiers de remux sont créés directement dans l’espace privé de la destination. [Apple, ouverture propre](https://developer.apple.com/documentation/quicktime-file-format/clean_aperture) · [RFC 9559, valeurs de recadrage Matroska](https://www.rfc-editor.org/rfc/rfc9559.html#name-pixelcropbottom-element)

Le précontrôle compare les fractions déclarées dans `clap` et les dimensions `tapt` lorsqu’elles existent. Il refuse un décalage fractionnaire même quand la lecture des bords entiers donne les mêmes quatre marges. Le vérificateur contrôle le raster, les marges, la matrice du candidat et l’orientation portée par les images décodées. Le comparatif de passage affiche l’image recadrée et tournée. Les rapports de cadence, de couleurs, d’audio et de pistes couvrent les images et pistes attendues. La tolérance de temps reste plafonnée à une milliseconde. Le modèle VMAF `vmaf_v0.6.1` exige la même couverture intégrale du raster et du rendu. Le contrôle chromatique utilise le résultat le plus faible par plan sur ces deux mesures. La publication exige le gain de taille strict, la cible VMAF demandée et les revalidations existantes. Les estimations de taille et d’espace restent indisponibles pour cette recette.

| Cas | Verdict attendu |
| --- | --- |
| Marges différentes ou description absente | Motif de recadrage QuickTime hors profil. |
| Matrice voisine, rotation différente ou matrice incohérente entre piste et images | Motif de géométrie ou de matrice d’affichage. |
| Combinaison de pistes, raster ou rendu hors profil | Motif de profil, de piste ou de format selon le premier contrôle en échec. |
| Cadence quasi constante hors tolérance ou cadence variable | Motif de durée ou d’horodatage des images incompatible avec une cadence constante vérifiée. |
| Troncature ou preuve de piste incomplète | Refus de lecture, de preuve ou des pistes concernées. |
| Interruption avant publication ou sortie trop grande ou sous la cible | Aucune publication. Les fichiers protégés conservent leurs empreintes. |

## Reproduction du banc

Les trois sources de mise au point, la réserve et les cas limites sont générés séparément. Utiliser FFmpeg 7.1.6 avec `libx264` pour la génération, Java 25 et le couple FFmpeg/ffprobe 8.1.4 du DEB #40 pour le rejeu. Le manifeste SHA-256 du corpus est `8568e1b0cd98fa6d6d2993fca08785947e3e4cfcf0b293358300ef1530810e7a`. Les mêmes entrées sont présentées au banc de référence et au candidat. Le sous-répertoire `reserve` contient 14 sources distinctes de 1,20 à 3,20 s, à 15 ou 20 images/s.

```bash
python3 tools/generate_quicktime_display_corpus.py corpus-mov-neuf
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
python3 tools/measure_quicktime_remux_peak.py sorties-mov pic-mov.tsv -- \
  java -Dslimdeo.media.dir="$SLIMDEO_MEDIA" --class-path target/classes \
    tools/MeasureTimedMovProfiles.java corpus-mov-neuf/reserve sorties-mov > mesures-mov.tsv
python3 tools/verify_quicktime_display_outputs.py corpus-mov-neuf reserve sorties-mov mesures-mov.tsv \
  --ffmpeg "$SLIMDEO_MEDIA/ffmpeg" --ffprobe "$SLIMDEO_MEDIA/ffprobe"
```

Le banc de référence se rejoue avec les classes de `e913c58` et un autre dossier de sorties. Le banc de pic observe les blocs alloués aux fichiers de travail lorsque le MP4 raster et le candidat MKV coexistent. Le relevé utilise un intervalle demandé de 2 ms. Il relève aussi l’allocation finale au moyen de descripteurs de lecture maintenus jusqu’à la fin du remux. Un remux entièrement passé entre deux observations resterait non mesuré. La mesure porte sur le volume de destination. L’analyse sur extraits et la vérification intégrale ont aussi leurs propres fichiers temporaires.

## Rejeu des six MOV privés

Sur `main` à `e913c58`, la découverte reconnaît six vidéos. L’analyse et la conversion refusent 6/6 à la déclaration de géométrie. Avec le profil intégré, les six géométries sont admises. Deux analyses atteignent la cible et les deux conversions publient. Les quatre autres lignes refusent la chronologie. Leur répartition reste d’un clip proche de la cadence nominale et de trois clips à cadence variable.

| Source anonymisée | Résultat | Précontrôle (s) | Analyse (s) | Conversion (s) | Source → MKV (octets) | VMAF raster / affiché | Pic remux (octets alloués) |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| A, 20 images/s | Publiée | 0,766 | 23,427 | 31,213 | 5 814 800 → 1 171 856 | 95,156987 / 95,147506 | 2 183 168 |
| B, 15 images/s | Publiée | 0,721 | 24,808 | 31,253 | 5 891 855 → 1 599 133 | 95,962921 / 95,977985 | 3 031 040 |
| Quasi constante, proche de 29,97 images/s | Cadence refusée | 1,126 | 1,128 | 1,077 | — | — | — |
| Trois clips à cadence variable, étendue | Cadence refusée | 0,789–1,119 | 0,739–1,197 | 0,853–1,046 | — | — | — |

Le contrôle indépendant a décodé 63 et 47 images, 139 200 et 138 176 échantillons mono, et comparé 64 et 48 paquets `mebx` aux octets originaux sur les deux chronologies. Le rendu automatique FFmpeg et le crop suivi de la rotation explicite correspondent image par image pour chaque MOV et MKV. Les valeurs de départ, de durée et de fin sont identiques pour A et s’écartent d’au plus 0,667 ms pour B. Le PSNR chromatique minimal est de 46,226240 dB et 46,749930 dB. Les six originaux et la destination occupée ont gardé leurs empreintes. Les mesures d’exécution proviennent du poste de test chargé, avec destination sur tmpfs. Les fichiers privés, leurs noms et leurs empreintes restent hors du dépôt.

La fenêtre JavaFX a été exercée au clavier à 760 × 660 dans les douze catalogues sous Linux/Xvfb. La recette ouvre une collection, analyse un MOV qualifié et un MOV à matrice refusée, lit et copie le détail, revient à la sélection avec F6 et change de ligne. Elle contrôle les noms accessibles et la place visible du détail. Sur la mire d’intégration, le comparatif de passage affiche deux PNG de 270 × 360. La recette avec un lecteur d’écran et le rendu dans d’autres lecteurs restent à exercer sur poste.

Le test de reprise Linux ralentit uniquement la commande native du remux pour déclencher l’annulation après l’ouverture du candidat. Il vérifie l’arrêt de FFmpeg, l’absence du candidat et de sa fiche, la reprise des mêmes identifiants de lot et de ligne, la publication après reprise et les empreintes des fichiers protégés. Un essai local séparé arrête la JVM alors que le remux natif reste vivant. La récupération préserve d’abord l’espace de travail encore utilisé, puis le nettoie après la fin du processus et permet la reprise du même lot. La coupure forcée à ce point reste à exercer sur Windows.

## Mesures sur la réserve indépendante

Sur les mêmes 14 MOV, la référence refuse 14 pistes vidéo au motif de métadonnées d’affichage. Le candidat réussit **14/14 précontrôles, 14/14 analyses à la cible et 14/14 publications**. Les sorties passent de 72 593 227 à 14 648 081 octets cumulés. Le gain médian par fichier est de 51,79 %. La preuve intégrale limitante va de 95,980207 à 97,595120 VMAF. Deux sources restent indéterminées lors de la recherche approfondie à cause de leur `moov` tardif. Elles publient après l’import par extension. [Relevé de la réserve](mesures-mov-recadrage-rotation.tsv)

| Phase, médiane et étendue (ms) | Avant | Après |
| --- | ---: | ---: |
| Découverte | 44,056 [14,528–70,834] | 23,573 [8,116–57,610] |
| Précontrôle | 29,390 [18,997–93,306] | 396,202 [240,190–2 328,089] |
| Analyse | 94,115 [48,627–169,373] | 7 104,917 [4 786,056–9 701,746] |
| Conversion | 108,358 [43,814–269,887] | 10 155,706 [7 796,214–14 237,189] |

Le pic alloué observé pendant le remux est de **2 103 296 octets** en médiane [262 144–3 465 216] sur les 14 lignes. Les mesures comparent les mêmes outils et médias sous Debian 13.7 x64 avec Temurin 25.0.5.1+2 et une destination tmpfs. Les temps d’avant correction sont ceux d’un refus précoce. Après correction, le banc effectue le décodage, la recherche d’un réglage et les deux mesures de qualité intégrale. Les délais s’appliquent aux clips courts et à la machine partagée de ce banc.

La preuve indépendante couvre 524 images, 1 314 180 échantillons mono et 84 paquets `mebx`. Sur les sorties, le VMAF raster varie de 96,349113 à 97,595120, le VMAF affiché de 95,980207 à 97,693818 et leur minimum par fichier correspond au score du candidat. L’écart temporel maximal est de 1 ms et le PSNR chromatique minimal de 29,978627 dB. Les empreintes des sources et de l’occupant sont vérifiées pour chaque ligne. Les cas limites reproduisent les refus de matrice, de recadrage et de cadence, ainsi qu’un candidat de 74 083 octets face à 8 663 octets à l’entrée malgré un VMAF intégral de 97,428043. Un témoin avec `clap` et sans `tapt` publie également. Une copie déplacée d’un quart de pixel est refusée par la lecture des fractions alors que FFprobe signale les mêmes marges entières que sur l’original.

## Qualification de la cadence variable

Un encodage de travail a été réalisé sur les trois vrais MOV à cadence variable, en appelant l’encodeur isolément. L’AV1 garde les nombres d’images et des PTS à 0,334 ms près. Le MKV porte des `BlockDuration` variables. La dernière image de chaque sortie dure cependant 8 ms au lieu de 50,000 ou 58,333 ms dans la source. Pour certaines images avant la fin, l’écart provient de la différence entre la durée déclarée et l’intervalle jusqu’au PTS suivant. Un témoin vidéo seul de 55 images retrouve une durée terminale de 58 ms avec une correction `setts` ciblée sur le dernier PTS. Ses PTS et ses autres durées restent identiques. La qualification de cette chronologie et les mesures de la durée terminale, de l’audio et des pistes `mebx` sont documentées dans la [recette de cadence variable](qualification-mov-cadence-variable.md).
