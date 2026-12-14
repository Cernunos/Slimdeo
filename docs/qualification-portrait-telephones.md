# Portrait encodé dans les pixels du MKV

La référence est `main` à `a1f4a05`, après fusion de la PR #49. Ajouter la source d’origine au brouillon, garder **Audio automatique** et **Rendu d’origine**, lancer **Analyser**, puis **Convertir** à VMAF 95. Pour rejouer une vidéo déjà convertie, choisir une destination libre.

## Périmètre et preuves

| Source | Traitement qualifié |
| --- | --- |
| MOV QuickTime H.264 SDR, raster 1 440 × 1 080, ouverture propre 1 308 × 980, −90° | L’AV1 encode directement les 980 × 1 308 pixels de l’image présentée. L’AAC mono et les deux pistes `mebx` suivent leur recette vérifiée. Le `moov` d’origine est conservé dans l’archive caméra. |
| MP4 H.264 `avc1` progressif, pixels carrés, 8 bits 4:2:0, SDR BT.709 en plage limitée, une piste AAC LC stéréo 48 kHz et une matrice exacte de +90° | La conversion encode le portrait directement. Les tables ISO et les images décodées corroborent la cadence variable. Le profil couvre la topologie simple exercée, sans recadrage ni pistes supplémentaires. |

Sur la sortie MOV de référence, l’orientation et le recadrage dépendaient de métadonnées Matroska. Le nouveau parcours applique les mêmes transformations aux extraits et à l’encodage. La preuve intégrale compare l’image présentée par la source et les pixels décodés du MKV. Les marges masquées sont retirées du raster de sortie. L’original est préservé.

Le MP4 témoin exposait 174 images à cadence variable sur une horloge à 90 kHz. Le `mdhd` dépasse d’un tick la somme `stts` corroborée par le décodage. Ce seul écart est accepté pour le profil qualifié lorsque les temps décodés, l’origine et toutes les durées concordent. Les variantes voisines restent refusées par les contrôles de matrice, de pistes et de chronologie.

Les sorties doivent préserver les couleurs, la chronologie et les données attendues, atteindre la cible VMAF sur toute la vidéo et rester strictement plus petites. La vérification contrôle les dimensions portrait et l’absence de transformation résiduelle susceptible de faire pivoter le rendu une seconde fois.

## Reproduction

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

Le système et le lecteur qui ont signalé le défaut doivent encore être exercés sur le candidat installé. Les autres variantes de la série MP4 demandent un média témoin pour être confirmées. La mise à jour Microsoft Store suit sa recette et sa décision de publication propres.
