# Portrait encodé dans les pixels du MKV

Le correctif d’orientation de la PR #50 partait de `main` à `a1f4a05`. L’extension de chronologie MP4 part de `064135b` après fusion de la PR #50. Ajouter la source d’origine au brouillon, garder **Audio automatique** et **Rendu d’origine**, lancer **Analyser**, puis **Convertir** à VMAF 95. Pour rejouer une vidéo déjà convertie, choisir une destination libre.

## Périmètre et preuves

| Source | Traitement qualifié |
| --- | --- |
| MOV QuickTime H.264 SDR, raster 1 440 × 1 080, ouverture propre 1 308 × 980, −90° | L’AV1 encode directement les 980 × 1 308 pixels de l’image présentée. L’AAC mono et les deux pistes `mebx` suivent leur recette vérifiée. Le `moov` d’origine est conservé dans l’archive caméra. |
| MP4 H.264 `avc1` progressif, pixels carrés, 8 bits 4:2:0, SDR BT.709 en plage limitée, une piste AAC LC stéréo 48 kHz et une matrice exacte de +90° | La conversion encode le portrait directement. Les tables ISO et les images décodées corroborent la cadence variable. Le profil couvre la topologie simple exercée, sans recadrage ni pistes supplémentaires. |

Sur la sortie MOV de référence, l’orientation et le recadrage dépendaient de métadonnées Matroska. Le nouveau parcours applique les mêmes transformations aux extraits et à l’encodage. La preuve intégrale compare l’image présentée par la source et les pixels décodés du MKV. Les marges masquées sont retirées du raster de sortie. L’original est préservé.

Les deux MP4 utilisent une horloge vidéo à 90 kHz, sans édition ni réordonnancement. La table `stts` décrit les durées des échantillons, tandis que le `mdhd` donne la durée totale de la piste.

| Source | Cadence | Somme `stts` | `mdhd` | Durée de présentation de la dernière image |
| --- | --- | ---: | ---: | ---: |
| MP4 déjà accepté par la PR #50 | Variable, 174 images sur 12,676189 s | 1 140 857 | 1 140 858 | Durée du dernier échantillon |
| Nouveau MP4 Android | Proche de 30 i/s, 62 images sur 2,071400 s | 186 428 | 186 426 | 2 998 ticks sur les 3 000 déclarés par `stts` |

La tolérance historique d’un tick d’en-tête supplémentaire est conservée. Le profil qualifié admet aussi une fin d’en-tête plus courte d’un ou deux ticks, si elle tombe dans le dernier échantillon. Tous les PTS, le nombre d’images et la fin annoncée par le décodeur doivent concorder. FFprobe 7.1.6 peut exposer la dernière durée de présentation, tandis que la version 8.1.4 expose la durée brute du dernier échantillon. Seule cette dernière image peut présenter ces deux lectures cohérentes. Le candidat encode la durée présentée, puis la vérifie avec la tolérance de sortie habituelle d’au plus 1 ms. Les variantes voisines restent refusées par les contrôles de matrice, de pistes et de chronologie.

Les sorties doivent préserver les couleurs, la chronologie et les données attendues, atteindre la cible VMAF sur toute la vidéo et rester strictement plus petites. La vérification contrôle les dimensions portrait et l’absence de transformation résiduelle susceptible de faire pivoter le rendu une seconde fois.

## Reproduction

Dans **Inspecter une vidéo…**, comparer une source tournée de 90° et une vidéo encodée directement en portrait. Pour la première, le rapport expose les dimensions encodées, l’angle déclaré et les dimensions après rotation. Les tests exercent les deux formes du XML de ffprobe, dont les valeurs imbriquées produites par la version embarquée. Le rapport décrit les métadonnées déclarées. Le bilan de conversion fournit le verdict après vérification.

Sur les deux MP4 Android de référence, ffprobe 8.1.4 renvoie une matrice de +90° pour un flux de 1 920 × 1 080. Le rapport affiche aussi 1 080 × 1 920 après rotation. Sous Linux, la fenêtre JavaFX à 760 × 660 a été exercée en français et en allemand avec copie du rapport au clavier, contrôle du texte accessible, fermeture par Échap et retour du focus au bouton. Le rejeu du dialogue sur le poste Windows reste à effectuer.

Avec les outils de la CI et le JDK 25, les mires exercent la vidéo portrait, les chronologies MOV qualifiées et le MP4 Android. Les scénarios négatifs vérifient notamment une matrice hors périmètre, un écart de durée au-delà du profil et une destination occupée.

```bash
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
```

Les outils de contrôle indépendants `verify_quicktime_display_outputs.py` et `verify_quicktime_vfr_outputs.py` vérifient les pixels portrait sans autorotation, la chronologie, les échantillons audio et l’archive `mebx` sur les corpus générés. `verify_quicktime_vfr_samples.py` compare les extraits FFV1 au recadrage et au quart de tour explicites de la source.

## Rejeu des deux signalements

Les mesures suivantes utilisent FFmpeg et ffprobe 8.1.4 sous Linux x64. Le MOV a été reconverti depuis l’original, qui correspond à la sortie couchée jointe au signalement. Le MP4 était refusé dans **Analyser** et **Convertir** sur la PR #49 au motif de métadonnées vidéo hors profil. Avec le correctif, les deux originaux atteignent la cible dans **Analyser** puis publient avec les réglages par défaut.

| Source privée | Dimensions encodées du MKV | Images | Source → MKV (octets) | VMAF intégral | Écart vidéo maximal |
| --- | ---: | ---: | ---: | ---: | ---: |
| MOV lié à la sortie couchée | 980 × 1 308 | 58 | 5 692 141 → 1 111 220 | 95,733471 | 1 ms |
| MP4 auparavant refusé, audio automatique | 1 080 × 1 920 | 174 | 10 716 507 → 5 299 958 | 96,143471 | 0,956 ms |
| Même MP4, audio AAC en copie | 1 080 × 1 920 | 174 | 10 716 507 → 3 708 389 | 96,143471 | 0,956 ms |

Le contrôle indépendant retrouve les mêmes pixels en activant ou en désactivant l’autorotation dans FFmpeg. Il confirme 135 104 échantillons PCM mono identiques sur le MOV et 583 680 par canal sur le MP4 stéréo, sans écart de départ audio. Les 59 paquets `mebx` et le `moov` du MOV sont conservés dans l’archive. Les trois mesures de qualité couvrent toutes les images. Les originaux et sorties privées restent hors du dépôt.

Le rejeu sur le poste d’Alexandre avec le paquet de la PR #50 a confirmé que les MOV s’affichent directement en portrait et que le premier MP4 convertit. Un autre MP4 de sa série a permis de reproduire un refus différent.

## Rejeu de l’écart de fin de piste Android

Même couple FFmpeg/ffprobe 8.1.4 qualifié, même cible VMAF 95 et audio automatique. La base et le candidat utilisent les mêmes deux MP4 originaux, localement. Les options de la mire publique reproduisent les 62 images, l’écart de deux ticks et l’AAC qui se prolonge après la vidéo.

| Source privée | Résultat sur `064135b` | Résultat après correction | Source → MKV (octets) | VMAF intégral |
| --- | --- | --- | ---: | ---: |
| MP4 de 174 images, cadence variable | Analyse à la cible, publication | Analyse à la cible, publication | 10 716 507 → 5 299 958 | 96,143471 |
| MP4 de 62 images, cadence proche de 30 i/s | Analyse et conversion refusées pour durée incohérente | Analyse à la cible, publication | 4 749 222 → 1 281 567 | 95,677061 |

Les deux MKV encodent un portrait de 1 080 × 1 920 sans matrice de rotation. Sur la nouvelle source, la dernière image se termine à 2,071400 s dans le MP4 et l’audio se termine à 2,112000 s. Le test vérifie la conservation de la piste audio complète. Les empreintes avant et après concordent pour les sources et pour la destination occupée. Les tests de mires exercent l’audio automatique et la copie AAC. Ils refusent trois ticks de réduction de durée, deux ticks d’extension et une fin qui effacerait la dernière image.

Pour reproduire le test de profil au niveau du moteur, utiliser `./mvnw -Dav1.integration=true -Dtest=Mp4PortraitIntegrationTest,QuickTimeVideoTimelineTest test`. Les variantes de la série sans témoin restent à classer lors du rejeu local avant publication. La mise à jour Microsoft Store suit sa recette et sa décision de publication propres.

## Quarts de tour et demi-tour des MP4 H.264

Base `0bae99f`, après fusion de la PR #51. Le profil accepte les matrices exactes de +90°, −90° et 180° sans translation, réflexion ni recadrage. Le contrôle confronte la matrice du `tkhd` et la matrice des images décodées, puis encode le rendu dans le MKV. Un quart de tour permute les deux dimensions. Un demi-tour conserve les dimensions. Une mire à 45° exerce le refus de matrice.

Le profil couvre les pixels carrés déclarés ou implicites et la plage H.264 limitée déclarée ou implicite. La matrice de couleur, le transfert et les primaires peuvent être intégralement déclarés en BT.709 ou tous absents. Une mire BT.709 partiellement déclarée exerce le refus de profil. Les tests de conversion couvrent les pistes et les échantillons audio, les horodatages, la qualité intégrale et la réduction stricte de taille. Le contrôle de rendu indépendant compare la vidéo AV1 aux pixels autorotés directement par FFmpeg.

Les mesures suivantes utilisent de l’audio automatique à VMAF 95 avec FFmpeg et ffprobe 8.1.4 sous Linux x64. Elles comparent le témoin Android de 62 images à deux copies dont seule la matrice du `tkhd` a été modifiée. Les trois sources mesurent 4 749 222 octets.

| Matrice | Conversion sur `0bae99f` | Résolution du MKV | Taille du MKV | VMAF intégral |
| --- | --- | ---: | ---: | ---: |
| +90° | Publiée | 1 080 × 1 920 | 1 281 567 octets | 95,677061 |
| −90° | Refus de métadonnées | 1 080 × 1 920 | 1 275 606 octets | 95,623532 |
| 180° | Refus de métadonnées | 1 920 × 1 080 | 1 281 619 octets | 95,639448 |

Les trois sorties ont été publiées par le candidat. Le contrôle indépendant retrouve les 62 images, un écart vidéo maximal de 0,755 ms et les 101 376 échantillons PCM identiques par canal. Le SSIM sur toutes les images par rapport à l’autorotation directe par FFmpeg est compris entre 0,98708 et 0,98713. Les empreintes des sources et de la destination occupée sont concordantes avant et après conversion.

Le relevé ffprobe du MP4 refusé sur le poste Windows confirme une seule matrice à −90°, avec les mêmes neuf coefficients que le témoin −90° du tableau. La piste est H.264 `avc1`, 1 920 × 1 080, 4:2:0 à pixels carrés, BT.709 en plage limitée, avec AAC LC stéréo à 48 kHz. Les autres paramètres connus correspondent au profil. Sur `0bae99f`, ce relevé échoue au contrôle de matrice qui exigeait +90°. Le relevé établit la cause du refus initial. Pour vérifier le résultat de bout en bout, le fichier original doit encore être soumis au candidat sur le poste Windows.

Dans le bilan, **Détail de la sélection** distingue le profil vidéo ou audio d’un MP4 tourné, sa matrice d’affichage ou son recadrage et les métadonnées supplémentaires des images. Les anciennes versions du bilan lisent ces nouveaux résultats avec le motif générique antérieur.
