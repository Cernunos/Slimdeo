# Mesures AV1 avant et après le lot 06

## Protocole

Comparaison du moteur du lot 05 (`567eea0`) et du lot 06 le 11 décembre 2026 sur un hôte Debian 13 x64, Intel Xeon Platinum 8573C, OpenJDK 25.0.2+10-69 et FFmpeg `n8.1.4-18-g22b33bc196-20261210`. Le parcours utilise la file durable avec audio automatique et un dossier d’état neuf à chaque exécution.

Trois exécutions séquentielles par vidéo et par version. Le temps écoulé inclut le démarrage de Java, les outils natifs, la conversion et l’écriture du journal. Le temps CPU cumule Java et ses processus natifs. Le temporaire est le maximum des tailles logiques observées dans le dossier de travail, relevé toutes les 100 ms. Des fichiers de courte durée peuvent échapper au relevé. Les nombres de préparations FFV1 et de lectures structurelles des images de la source proviennent des invocations natives. Les lectures d’images nécessaires au VMAF intégral s’ajoutent aux lectures structurelles.

- **Éléphant.** Extrait filmé CC0 de 4 s, FFV1 640 × 360 sans audio, préparé selon la [recette filmée](recette-video-filmee.md).
- **Mouvement et son.** `testsrc2` 480 × 270 à 25 images/s pendant 16 s dans MP4, H.264 `libx264` QP 8 et AAC 128 kbit/s à 48 kHz généré à partir d’un sinus de 350 Hz.
- **Grain.** `testsrc2` 320 × 180 à 25 images/s pendant 16 s, filtre `noise=alls=11:allf=t+u:all_seed=12631`, FFV1 dans Matroska.

Les vidéos synthétiques sont encodées en `yuv420p` avec primaires, matrice et transfert BT.709, plage limitée et position de chrominance à gauche. Les empreintes SHA-256 sont comparées avant et après chaque exécution. Le même fichier physique est utilisé dans les deux versions.

## Conversion et vérification intégrale

| Source | Cible VMAF | CRF | VMAF intégral avant et après | Octets en entrée | Octets publiés avant et après |
| --- | ---: | ---: | ---: | ---: | ---: |
| Éléphant | 95 | 32 | 96,054534 | 20 044 787 | 1 101 476 |
| Mouvement et son | 97 | 38 | 98,130311 | 3 672 641 | 1 794 406 |
| Grain | 99 | 32 | 99,518565 | 15 805 927 | 627 155 |

Les deux versions ont sélectionné les mêmes réglages et produit les mêmes mesures sur extraits et sur vidéo entière. Pour chaque source, les images des sorties ont la même empreinte SHA-256 après décodage en `yuv420p`. Les fichiers d’entrée ont conservé leur empreinte. Une destination préexistante a été laissée intacte dans les deux versions, et le traitement a signalé un conflit avant tout encodage.

Un essai distinct a repris comme entrée l’AV1 de l’extrait filmé, à la cible 99. Les deux versions ont mesuré **99,281050 points VMAF** au CRF 14, avec un candidat de 2 260 260 octets pour une source de 1 101 476 octets. Elles ont refusé de le publier et préservé l’entrée. Le lot 06 a préparé l’extrait une fois, contre cinq fois avec le lot 05.

## Coûts et lectures avant → après

Les durées et tailles sont les médianes de chaque série. Mo est exprimé en millions d’octets.

| Source | Temps écoulé | Temps CPU | Temporaire observé | Extraits FFV1 préparés | Lectures structurelles des images source |
| --- | ---: | ---: | ---: | ---: | ---: |
| Éléphant | 9,13 → 5,61 s | 22,29 → 18,77 s | 15,67 → 15,67 Mo | 2 → 1 | 2 → 1 |
| Mouvement et son | 8,37 → 6,02 s | 18,34 → 16,48 s | 1,96 → 3,62 Mo | 3 → 3 | 2 → 1 |
| Grain | 9,89 → 6,74 s | 22,17 → 19,02 s | 3,17 → 9,06 Mo | 6 → 3 | 2 → 1 |

Sur les vidéos de 16 s, Slimdeo conserve trois références FFV1 le temps de choisir le réglage. Ce stockage réduit les lectures lorsque plusieurs CRF sont essayés. Il augmente le volume temporaire observé, y compris lorsque le premier CRF convient. Les temps dépendent du corpus et de la charge de l’hôte.

## Analyse seule

L’analyse de l’extrait filmé à 95 points sur le lot 06 a donné **95,936244 points sur extraits**, un CRF de **32** et une taille vidéo estimée à **1 101 355 octets**. La conversion séparée a donné **96,054534 sur la vidéo entière** et **1 101 476 octets**. L’analyse a fourni des coûts pour l’inspection et les extraits. Le dossier de sortie prévu est resté absent et l’empreinte de l’entrée est restée identique.
