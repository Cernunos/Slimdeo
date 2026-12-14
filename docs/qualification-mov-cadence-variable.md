# MOV QuickTime à cadence variable

Cette qualification historique documente la chronologie du raster et du rendu porté par les métadonnées. Le rendu actuel inscrit l’orientation dans le raster AV1. Utiliser le code et les outils du lot historique pour reproduire exactement les mesures ci-dessous. [Recette portrait actuelle](qualification-portrait-telephones.md)

La référence est `main` après fusion de la PR #46 (`43e6f788`). Dans le parcours habituel, ajouter le MOV, garder **Audio automatique** et **Rendu d’origine**, lancer **Analyser**, puis approuver la conversion. La recherche sur extraits utilise l’horloge des images décodées et mesure le raster et l’image affichée. La conversion ne publie qu’un MKV strictement plus petit dont les deux VMAF intégraux atteignent la cible.

## Matrice du profil

| Élément | Périmètre et preuve |
| --- | --- |
| Vidéo | H.264 `avc1` SDR 4:2:0 sur 8 bits, progressif, raster de 1 440 × 1 080 et géométrie du profil #46. Le MKV conserve ce raster, les quatre marges de 66/66/50/50 px et le quart de tour de −90°. Le rendu vérifié mesure 980 × 1 308. |
| Chronologie source | Une piste vidéo QuickTime non fragmentée. `stts` couvre le nombre d’échantillons et la durée média. `ctts` et, s’il est présent, `cslg` établissent les temps de composition. La qualification exige une variation de plus d’un tick source dans les durées déclarées et dans les durées de présentation. Les PTS de présentation sont uniques et aucun intervalle ne dépasse la plus grande durée déclarée. |
| Éditions | Sans édition, la présentation couvre la durée média depuis zéro. Une liste d’édition doit se limiter à un segment à vitesse normale qui couvre exactement la présentation du premier PTS jusqu’à la fin de la dernière image. La preuve confronte les tables aux PTS, durées déclarées et nombre d’images décodées par FFprobe. |
| Chronologie MKV | Chaque image a un PTS et une durée positive. Le début, la durée et la fin de chaque image, ainsi que l’intervalle entre deux PTS, sont comparés séparément à la source, avec une tolérance plafonnée à 1 ms. L’arrondi séparé des PTS et des durées au tick Matroska peut créer un écart de raccord de 1 ms sans dépasser ces seuils. |
| Audio et données | AAC LC mono à 44,1 kHz et deux pistes `mebx` du profil #46. En automatique, le FLAC conserve le PCM décodé. Le calage audio est mesuré depuis la première image. Le départ du MKV est rapproché du départ de la vidéo éditée dans l’archive, à 1 ms près. L’archive contient les métadonnées et les paquets `mebx` avec leurs horodatages avant et après application des éditions. |
| Qualité et taille | Décodage complet, VMAF intégral `vmaf_v0.6.1` du raster et du rendu, contrôle chromatique, gain strict, revalidation et empreintes des fichiers protégés. |

## Durée de la dernière image

En ordre de décodage, `stts` déclare un intervalle par échantillon. Après réordonnancement par PTS, l’intervalle visible d’une image se termine au PTS suivant. La dernière image garde sa durée déclarée lorsque les bornes de composition et d’édition la corroborent. Sur les trois sources variables privées, les tables et le décodage s’accordent sur les 161 PTS et durées déclarées. Sur six images intermédiaires, l’intervalle de présentation diffère de la durée déclarée de 8,333 ms (quatre et deux images sur deux MOV). [Apple, table des temps de décodage](https://developer.apple.com/documentation/quicktime-file-format/time-to-sample_atom) · [Apple, temps de composition](https://developer.apple.com/documentation/quicktime-file-format/composition_offset_atom)

L’encodage AV1 du raster conserve le départ des images dans le MP4 de travail, mais écrit une durée terminale d’environ 8,333 ms sur les trois sources. Le remux sans correction produit 8 ms dans le MKV face à 50 ou 58,333 ms dans les MOV. La régression reproductible de 24 images obtient 50 ms dans le MP4 de travail pour une dernière image source de 60 ms.

Slimdeo sonde les paquets du MP4 de travail avant le remux. Il exige un paquet par image prouvée, un premier PTS qui ouvre la présentation et un dernier PTS unique à la position attendue. Si la durée finale diffère, `setts` ajuste exclusivement la durée de ce paquet. Le filtre laisse les PTS, DTS et autres durées inchangés. La vérification contrôle ensuite tous les temps du MKV réel. [FFmpeg, filtre `setts`](https://ffmpeg.org/ffmpeg-bitstream-filters.html#setts)

| Cas limite | Résultat |
| --- | --- |
| Variation d’un tick, dont le MOV proche de 29,97 images/s | Contrôle de cadence constante existant. Le MOV privé et la mire quasi constante restent refusés. |
| Durée nulle, table incomplète ou budget dépassé | Refus de la preuve de durée ou de chronologie. La lecture est bornée à 100 000 échantillons VFR et à un `moov` de 16 Mio. |
| PTS répété, lacune ou bornes `cslg` incohérentes | Refus avec le motif des horodatages QuickTime. |
| Édition qui masque des images ou raccourcit la dernière | Refus avec le motif de la liste d’édition. |
| Troncature ou décalage d’une image du candidat | Refus de lecture ou de vérification. La régression décale le dernier départ de 1 ms et allonge sa durée de 1 ms. La fin à +2 ms fait échouer la preuve. |
| Gain nul malgré la qualité atteinte ou qualité intégrale sous la cible | Aucun fichier publié. Les originaux et la destination occupée conservent leurs empreintes. |
| Interruption en remux | Aucun candidat publié. Nettoyage, reprise du lot et de la ligne d’origine, puis nouvelle vérification avant publication. |

## Reproduction du banc

Le corpus sépare la mise au point, 14 sources réservées, les cas limites et une mire d’échantillonnage de 12,20 s à trois densités d’images. La réserve dure de 1,40 à 3,20 s et contient de 24 à 71 images par clip. Huit clips sont sans images B et six en utilisent, dont quatre avec des offsets signés `ctts` v0 corroborés par `cslg`. Le manifeste de génération a été figé avant le banc, SHA-256 `7206c3aa441e300ba460fd78dd3d90760cbd9588b78ee0664b5624dce9cb303c`. La sélection a porté sur les tables et les pistes d’entrée. La publication ou le niveau de VMAF n’ont pas servi à sélectionner la réserve.

Générer avec FFmpeg 7.1.6 et `libx264`, puis mesurer avec Java 25 et le couple FFmpeg/ffprobe 8.1.4 du DEB #40. Pour la référence, rejouer la mesure avec les classes de `43e6f788` et une destination distincte. Utiliser les mêmes fichiers et outils pour les deux mesures.

```bash
python3 tools/generate_quicktime_vfr_corpus.py corpus-vfr
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
python3 tools/measure_quicktime_remux_peak.py sorties-vfr pic-vfr.tsv -- \
  java -Dslimdeo.media.dir="$SLIMDEO_MEDIA" --class-path target/classes \
    tools/MeasureTimedMovProfiles.java corpus-vfr/reserve sorties-vfr > mesures-vfr.tsv
python3 tools/verify_quicktime_vfr_outputs.py corpus-vfr reserve sorties-vfr mesures-vfr.tsv \
  --ffmpeg "$SLIMDEO_MEDIA/ffmpeg" --ffprobe "$SLIMDEO_MEDIA/ffprobe"
```

La mire longue vérifie le parcours d’analyse à trois extraits après changement de densité d’images. La référence FFV1 contient exactement les images attendues, dans l’ordre et avec les mêmes empreintes raster SHA-256. Les trois fenêtres de 3 s démarrent à 0, 4,6 et 9,2 s et contiennent 46, 30 et 52 images. L’écart mesuré sur les PTS relatifs est nul. La même mire publie ses 174 images à 97,241526 VMAF intégral en 44,981 s, avec une analyse en 39,088 s et un pic de remux de 10 522 624 octets. La découverte bornée indique un résultat indéterminé sur cette mire avant et après, tandis que l’import par extension permet de l’analyser.

```bash
java -Dslimdeo.media.dir="$SLIMDEO_MEDIA" --class-path target/classes \
  tools/ExtractQuickTimeSampleReferences.java corpus-vfr/sampling/changing-density.mov references-vfr
python3 tools/verify_quicktime_vfr_samples.py corpus-vfr/sampling/changing-density.mov references-vfr \
  --ffmpeg "$SLIMDEO_MEDIA/ffmpeg" --ffprobe "$SLIMDEO_MEDIA/ffprobe"
```

Le banc Linux relève les blocs alloués sur le volume de destination avec un échantillonnage demandé toutes les 2 ms pendant la coexistence du raster MP4 et du candidat MKV. Les descripteurs de lecture retiennent la dernière allocation observée jusqu’à la fin du remux. Un remux entièrement passé entre deux relevés peut échapper à la mesure. L’analyse sur extraits, l’encodage du raster et les rapports intégraux interviennent aussi dans le délai de conversion. Les durées sur cette machine partagée et la destination sur tmpfs valent pour ces clips.

## Réserve synthétique indépendante

La référence refuse 14/14 lignes à la cadence. Le candidat réussit **14/14 précontrôles, 14/14 analyses à la cible et 14/14 publications**. Le gain médian est de 51,65 % [48,94–99,32 %]. Le minimum des deux VMAF s’étend de 96,117020 à 97,686846. Le contrôle indépendant retrouve les 594 images sans écart temporel, 1 319 472 échantillons mono identiques et 84 paquets `mebx` aux octets et aux temps attendus. Le PSNR chromatique minimal est de 30,000355 dB. [Mesures par source](mesures-mov-cadence-variable.tsv)

| Phase, médiane [étendue] en ms | Référence #46 | Candidat |
| --- | ---: | ---: |
| Découverte | 20,3 [7,9–58,7] | 28,4 [7,9–81,3] |
| Précontrôle | 304,8 [221,9–2 194,9] | 456,8 [280,8–3 273,9] |
| Analyse | 313,5 [242,2–2 203,8] | 9 085 [6 156–12 650] |
| Conversion | 320,2 [257,8–2 288,1] | 14 507 [10 509–23 215] |

Le pic du remux est de **2 510 848 octets alloués** en médiane [266 240–3 678 208]. L’ancien parcours s’arrête au refus. Le nouveau poursuit la recherche et la vérification intégrale. Les deux séries utilisent le même corpus sur la même machine partagée, avec une charge variable entre les séries.

Le témoin CFR publie à 96,229496 VMAF avec les deux versions. La mire compacte atteint 97,428043 VMAF intégral, mais le gain strict est refusé pour 9 529 → 86 775 octets. Un essai séparé à la cible 99 sur la première mire réservée donne 98,709934 en analyse et en vérification intégrale. Le candidat de 1 503 685 octets est plus petit que la source de 1 584 375 octets et reste refusé au seuil de qualité. Ces deux refus laissent la destination libre et préservent les empreintes des fichiers protégés.

## Rejeu des six MOV privés

Les six fichiers sont reconnus avant et après. Au VMAF demandé de 95, les analyses à la cible et les publications passent toutes deux de **2/6 à 5/6**. Les deux CFR produisent les mêmes nombres d’octets et scores qu’avec la référence. Le MOV quasi constant, avec 90 durées de 20 ticks et deux de 21 ticks sur une horloge à 600 Hz, conserve son refus. Il est compté séparément.

| Source anonymisée | Images | Précontrôle / analyse / conversion (s) | Source → MKV (octets) | VMAF raster / affiché | Pic remux (octets alloués) |
| --- | ---: | --- | ---: | ---: | ---: |
| VFR A | 58 | 0,762 / 21,778 / 25,812 | 5 692 141 → 1 155 616 | 95,341859 / 95,384747 | 2 154 496 |
| VFR B | 55 | 0,955 / 22,317 / 31,020 | 5 840 351 → 1 193 232 | 95,553976 / 95,469172 | 2 224 128 |
| VFR C | 48 | 0,680 / 26,554 / 35,965 | 5 846 513 → 1 171 010 | 95,955181 / 95,964397 | 2 162 688 |

La référence refuse ces trois lignes, avec un précontrôle de 0,562 à 0,612 s, une analyse de 0,741 à 0,810 s et une conversion de 0,661 à 0,683 s. Le candidat réduit leur taille de 79,57 à 79,97 %. Il retrouve 412 480 échantillons PCM mono et 164 paquets `mebx` dans les trois archives. Le PSNR chromatique minimal est de 45,466441 dB. La preuve indépendante compare les empreintes des trois sorties et des sources protégées. Les six originaux et la destination occupée ont gardé leurs empreintes. Le banc a refusé la destination occupée pour chacune des six lignes.

| Source anonymisée | Dernière durée du MOV → MKV (ms) | Écart maximal de PTS / durée / fin (ms) |
| --- | ---: | --- |
| VFR A | 50,000 → 50,000 | 0,333… / 0,333… / 0,667 |
| VFR B | 58,333… → 58,000 | 0,333… / 0,333… / 0,667 |
| VFR C | 58,333… → 58,000 | 0,333… / 0,333… / 0,667 |

Les trois PTS de départ sont identiques dans les sources, les sorties et les archives. L’intervalle entre deux PTS du MKV diffère de l’intervalle source d’au maximum 0,667 ms. La jonction entre la fin déclarée d’un bloc et le départ du suivant peut s’écarter d’un tick Matroska, soit 1 ms. Les fichiers, leurs noms d’origine et leurs empreintes restent hors du dépôt.

## Revalidation et récupération

Les tests décodent le PCM et vérifient son calage, l’archive des deux pistes temporisées et les empreintes des sources et de l’occupant. Ils exercent aussi le remplacement d’une source après approbation. Le test de reprise ralentit seulement la commande native du remux, annule après l’ouverture du candidat et vérifie l’arrêt de FFmpeg. Il reprend la même ligne du même lot. Un essai Linux séparé coupe la JVM pendant le remux. Le nettoyage attend la fin du processus natif, puis le même lot publie un MKV de 9 440 octets pour une source de 40 112 octets, à 97,410947 VMAF intégral. Les empreintes protégées restent identiques. La coupure forcée reste à exercer sur un poste Windows.

## Parcours clavier et accessibilité

Sous Linux/Xvfb avec JavaFX 25.0.2, les douze catalogues ont été exercés à 760 × 660. Au clavier, le test ouvre une collection, déclenche l’analyse, sélectionne un refus d’horodatage et lit puis copie son détail. F6 revient sur la même ligne et la navigation atteint la mire VFR dont l’analyse atteint la cible. Les noms accessibles et le texte du diagnostic sont vérifiés. La ligne sélectionnée reste visible sur 48 px, avec un détail de 64 à 99 px. Aucun lot n’est approuvé et aucune sortie n’est écrite. La recette graphique sur poste Windows et la lecture par une technologie d’assistance restent à exercer.

## Limites

Les estimations de taille vidéo, MKV et d’espace restent indisponibles pour ces MOV variables. Le comparatif du passage le plus faible utilise une fenêtre à cadence constante et reste indisponible pour cette recette VFR. Le score intégral exploite toutes les images. Les pistes `mebx` restent vérifiables dans la pièce jointe caméra. Le profil requiert la géométrie qualifiée, le jeu de pistes attendu et des durées variables corroborées. La cadence variable issue exclusivement de décalages `ctts` avec un `stts` uniforme, les MOV fragmentés, les éditions partielles et les grandes lacunes relèvent de qualifications distinctes. Les résultats privés concernent les six MOV remis.
