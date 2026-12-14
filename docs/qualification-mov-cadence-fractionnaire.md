# MOV QuickTime proches de 29,97 images/s

Cette qualification historique documente la chronologie du raster et du rendu porté par les métadonnées. Le rendu actuel inscrit l’orientation dans le raster AV1. Utiliser le code et les outils du lot historique pour reproduire exactement les mesures ci-dessous. [Recette portrait actuelle](qualification-portrait-telephones.md)

La référence est `main` après la fusion de la PR #47 (`78a3f67`). Le dernier des six MOV remis est reconnu, puis refusé à l’analyse et à la conversion. Il cumule 90 durées de 20 ticks et deux de 21 ticks sur une horloge à 600 Hz. Le précédent contrôle compare les 35 ms des deux images longues au pas de 33,367 ms. L’écart de 1,633 ms entraîne le refus.

## Chronologie démontrée

Le pas `1001/30000` s vaut exactement `1001/50` ticks sur cette horloge. Pour ranger une frontière idéale sur un tick, il faut tenir compte de la phase de cette grille. Une phase de +0,04 tick et l’arrondi au plus proche avec les égalités au tick pair expliquent les 92 images du MOV et leur fin à 1 842 ticks, soit 3,070 s. Par exemple, à la frontière 23, 460,50 s’arrondit à 460, tandis qu’à la frontière 73, 1 461,50 s’arrondit à 1 462. L’écart se déduit de toutes les frontières et se vérifie également à la fin de la dernière image.

La table `stts` donne les durées des échantillons en ordre de décodage. La table `ctts` ramène chaque échantillon à son PTS en ordre de présentation. Sur le MOV privé, les deux intervalles longs sont aux images 23 et 72 en ordre de présentation, avec des indices commençant à zéro. Les échantillons qui portent la durée `stts` longue deviennent, eux, les images 24 et 71. La vérification distingue ces valeurs. L’unique édition vidéo commence à zéro, dure 1 842 ticks sur l’horloge du film à 600 Hz et joue à vitesse normale. Elle couvre tout l’intervalle de présentation. Les bornes `cslg` confirment les offsets de −21 à +21 ticks et la fin à 1 842 ticks. Le décodage FFprobe doit corroborer les PTS, les durées déclarées et le nombre d’images. [Table `stts`](https://developer.apple.com/documentation/quicktime-file-format/time-to-sample_atom) · [Offsets de composition `ctts`](https://developer.apple.com/documentation/quicktime-file-format/composition_offset_atom)

| Élément | Périmètre et preuve |
| --- | --- |
| Vidéo | QuickTime H.264 `avc1` SDR 4:2:0 sur 8 bits, progressif. Raster de 1 440 × 1 080, marges de 66/66/50/50 px et rotation −90°. Le rendu vérifié mesure 980 × 1 308. |
| Source | Horloge à 600 Hz et pas `1001/30000` s. Une même phase explique les frontières de décodage et de présentation, y compris la fin. Durées strictement de 20 ou 21 ticks, avec au moins deux intervalles longs. Le `moov` est borné à 16 Mio et la preuve à 100 000 échantillons. |
| Éditions | Sans édition, la présentation couvre depuis zéro la durée média. Si une édition existe, un seul segment à vitesse normale doit couvrir exactement toutes les images et la fin. Les bornes de composition et les offsets signés sont traités comme au lot #47. |
| Vidéo MKV | Le remux garde les temps réels et ajuste la durée terminale si nécessaire. Départ absolu, compte, début, durée, fin et intervalle entre PTS adjacents sont comparés avec le plafond de 1 ms. Les deux VMAF intégraux sur le raster et l’image affichée doivent atteindre la cible et le MKV doit être strictement plus petit. |
| Pistes | AAC LC mono à 44,1 kHz et deux `mebx` du profil #46. En automatique, le FLAC conserve le PCM décodé. Le calage audio est mesuré depuis la première image. L’archive caméra conserve les descriptions, les octets et les temps avant et après édition. |

L’analyse sur extraits et l’encodage réutilisent l’horloge de la source. La grille justifie l’admission. L’encodage préserve les PTS observés. Sur le MOV privé, le CRF 14, dernier cran de la recherche standard, donne 94,882602 VMAF intégral. Le cran supplémentaire **CRF 12** est réservé à la chronologie démontrée de ce profil. Il intervient après la recherche standard si sa cible reste à atteindre. Au CRF 12, la preuve expérimentale atteint 95,232591 VMAF sur le raster et 95,291133 sur l’image affichée. Un essai à CRF 10 atteint 95,652494 mais augmente la taille de 2 087 421 à 2 540 489 octets. L’estimation de taille et d’espace et la fenêtre du passage le plus faible demandent une qualification propre pour cette chronologie.

| Cas | Verdict |
| --- | --- |
| Dérive cumulative cachée dans des intervalles de 20/21 ticks | L’admission fractionnaire échoue. Le contrôle historique vérifie les autres cadences, et refuse cette dérive au motif de cadence non vérifiable. |
| PTS répété ou lacune | Horodatages QuickTime non vérifiables. |
| Dernière durée nulle, table tronquée ou compte incohérent | Durée, chronologie ou lecture QuickTime non vérifiable selon le contrôle en échec. |
| Édition partielle ou édition à une autre vitesse | Refus de la liste d’édition. |
| Source remplacée, destination occupée, candidate sous la cible ou sans gain | Refus de publication. Les fichiers protégés conservent leurs empreintes. |
| Interruption en remux | Arrêt du processus, retrait du candidat et de l’espace de travail, reprise des identités du lot et de la ligne. |

## Reproduction du banc

Le corpus conserve la géométrie et les pistes QuickTime qualifiées. Il sépare trois sources de mise au point et douze sources réservées, avec et sans images B, plusieurs variantes `ctts` et `cslg`, et des durées terminales de 20 et 21 ticks. La réserve a été gelée avant les mesures. Le manifeste SHA-256 est `ecdaaf5ed7907a63b03fef597aa643d79747442b3e4424b1aa846aa2299f734f`. Les sources nominales utilisent de 55 à 103 images. Leur cadence se prouve par les tables, y compris une mire où FFprobe indique `30/1` pour `r_frame_rate`. La preuve utilise les temps et les tables d’origine.

Générer avec FFmpeg 7.1.6 et `libx264`, puis mesurer avec Java 25 et le couple FFmpeg/ffprobe 8.1.4 du DEB #40. Pour la référence, rejouer la mesure avec les classes de `78a3f67` et une destination distincte. Utiliser les mêmes fichiers et outils pour les deux mesures.

```bash
python3 tools/generate_quicktime_fractional_corpus.py corpus-fractionnaire
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
python3 tools/measure_quicktime_remux_peak.py sorties-fractionnaires pic-fractionnaire.tsv -- \
  java -Dslimdeo.media.dir="$SLIMDEO_MEDIA" --class-path target/classes \
    tools/MeasureTimedMovProfiles.java corpus-fractionnaire/reserve sorties-fractionnaires > mesures-fractionnaires.tsv
python3 tools/verify_quicktime_vfr_outputs.py corpus-fractionnaire reserve sorties-fractionnaires mesures-fractionnaires.tsv \
  --ffmpeg "$SLIMDEO_MEDIA/ffmpeg" --ffprobe "$SLIMDEO_MEDIA/ffprobe"
```

Le banc Linux échantillonne les blocs alloués sur la destination toutes les 2 ms demandées pendant la coexistence du raster MP4 et du candidat MKV. Les valeurs sont des pics observés sur tmpfs. Les étapes se déroulent sur une machine partagée et les délais dépendent de sa charge. Les temps de la référence correspondant à un refus précoce ne mesurent pas l’équivalent d’une analyse ou d’une conversion achevée.

## Réserve synthétique indépendante

La référence refuse 12/12 lignes au motif de cadence non vérifiable. Les douze mires du candidat passent le précontrôle, atteignent la cible sur extraits et publient un MKV strictement plus petit. Le VMAF intégral limitant s’étend de **95,215876 à 97,667700**. En découverte par contenu, trois mires sont reconnues et neuf restent indéterminées avec le budget borné, avec les mêmes résultats sur les deux versions. L’ajout par extension ouvre les douze. Le gain de taille médian est de **50,66 %** [45,77–99,31 %]. Le pic observé du remux est de **4 263 936 octets** en médiane [180 224–5 849 088].

| Phase, médiane [étendue] en ms | Référence #47 | Candidat |
| --- | ---: | ---: |
| Découverte | 16,010 [6,233–96,905] | 14,217 [7,549–69,284] |
| Précontrôle | 732,788 [505,580–1 953,224] | 886,832 [419,688–1 784,726] |
| Analyse | 783,396 [542,783–1 772,604] | 11 495,936 [5 397,363–23 380,844] |
| Conversion | 694,888 [535,073–2 352,103] | 18 349,997 [10 309,965–35 192,347] |

La preuve indépendante couvre 912 images, 1 341 980 échantillons PCM mono identiques et 72 paquets `mebx` aux octets et aux temps attendus. L’écart temporel maximal est de 1 ms et le PSNR chromatique minimal de 31,157215 dB. Les deux mires à dernière durée de 21 ticks gardent 35 ms dans leur MKV. Les trois sources de mise au point publient également. Les empreintes des fichiers protégés sont comparées pour chaque ligne.

[Mesures par source](mesures-mov-cadence-fractionnaire.tsv)

## Rejeu du MOV privé

Le même MOV est reconnu avant et après. La référence refuse la chronologie. Le candidat analyse à 95,256548 sur les extraits et publie à **95,232591 VMAF intégral**, minimum du raster (95,232591) et de l’image affichée (95,291133). Le MKV passe de **5 550 498 à 2 087 421 octets**, pour un gain de **62,39 %**. Le remux atteint **4 050 944 octets alloués** sur le volume de destination.

| Phase ou contrôle | Référence | Candidat |
| --- | ---: | ---: |
| Précontrôle | 0,847 s | 0,900 s |
| Analyse | 0,909 s, refus | 54,607 s, cible atteinte |
| Conversion | 0,910 s, refus | 89,157 s, publiée |
| Images et fin | 92 images à la source, 3 070 ms | 92 images décodées, 3 070 ms |
| Durée terminale | 33,333… ms à la source | 33 ms |

Sur le MKV, le départ et la durée de chaque image s’écartent d’au plus 0,333… ms. La fin et l’intervalle entre deux PTS s’écartent d’au plus 0,667 ms. Le raccord entre fin de bloc et PTS suivant s’écarte d’au plus 1 ms. Le contrôle indépendant retrouve **136 128 échantillons PCM mono identiques** et **93 paquets `mebx`** aux octets et aux temps attendus. Le PSNR chromatique minimal sur les deux vues est de 50,434806 dB. Le décodage automatique et le crop suivi de la rotation explicite donnent les mêmes images de 980 × 1 308 pour chaque fichier. Les empreintes de l’original, du MKV publié et de la destination occupée sont vérifiées. Les mesures d’exécution proviennent du banc partagé, avec d’autres recettes en cours. Les médias, leurs noms et leurs empreintes privées restent hors du dépôt.

Le lot des six MOV passe de **5/6 à 6/6 analyses à la cible et publications**. Les deux CFR et les trois VFR déjà qualifiés gardent les mêmes tailles de sortie et les mêmes scores intégraux. Pour ces témoins, le candidat mesure un précontrôle entre 0,632 et 2,689 s, une analyse entre 19,079 et 58,249 s et une conversion entre 24,050 et 55,985 s. Les six originaux et la destination occupée sont inchangés. Les empreintes des six MKV correspondent à leurs relevés de conversion.

## Cas limites, récupération et clavier

Le banc natif confirme que les deux ticks longs groupés restent refusés. Les tests exercent les PTS répétés, la durée terminale nulle, l’édition partielle, la troncature et un candidat dont l’origine vidéo a été décalée de 3 ms. Le témoin à cadence constante de 117/4 images/s, à 600 Hz avec alternance 20/21, passe le précontrôle sur la référence et sur le candidat. Une modification de la source juste avant la publication, de même taille et avec la même date, provoque le refus `SOURCE_CHANGED`. La destination occupée et le fichier de remplacement conservent leurs empreintes.

Sous Linux, le processus natif est observé pendant le remux sur les mires VFR et fractionnaire, puis arrêté par l’annulation du lot. Les deux tests vérifient le nettoyage et les empreintes protégées. Les lots reviennent à l’état interrompu puis publient sur les mêmes identifiants de lot et de ligne après reprise. Cette recette de remux interrompu est spécifique à Linux.

Sous Linux/Xvfb avec JavaFX 25.0.2, la recette au clavier passe à 760 × 660 dans les douze catalogues. Une collection présente la mire admissible à la cible et la mire à dérive au motif de cadence non vérifiable. Les noms accessibles, le retour du focus au tableau, la sélection, la lecture et la copie du diagnostic sont vérifiés. Lors de la sélection du refus, la portion visible de la ligne mesure 48 px et le détail de 64 à 99 px. Les empreintes des mires sont conservées et l’analyse ne produit pas de MKV. La recette graphique sur poste Windows et la lecture avec une technologie d’assistance restent à exercer.
