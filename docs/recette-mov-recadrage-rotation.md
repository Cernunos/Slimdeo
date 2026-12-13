# Triage de six MOV refusés après la qualification `mebx`

## Diagnostic

La recette de référence utilise `main` au merge de la PR #44 (`ffd516f`) et FFmpeg/ffprobe 8.1.4 embarqués. Les six sources privées ont été inspectées localement. Le lot manuel complet rapporté contient 32 fichiers, 6 publications, 26 refus et 645 Mio de gain. Le rejeu couvre les six MOV soumis, avec des résultats anonymisés.

Les six MOV contiennent du H.264 `avc1` 1 440 × 1 080, AAC LC mono à 44,1 kHz et deux `mebx`. Le contrôle des descriptions, paquets et chronologies `mebx` réussit sur les six entrées. Le refus initial `UNSUPPORTED_VIDEO_METADATA` se produit au précontrôle en 23,3 à 92,3 ms. Il est lié à une ouverture propre de 1 308 × 980 (66 px de recadrage de chaque côté et 50 px en haut et en bas) et à une matrice de rotation à −90°. Le contrôle isolé des pistes `mebx` prend 73 à 226 ms.

| Cadence des images décodées | Sources | Observation |
| --- | ---: | --- |
| Constante à 20 ou 15 images/s | 2 | Les deux sont compatibles avec une preuve intégrale de la chronologie à 1 ms. |
| Proche de 29,97 images/s | 1 | Les départs s’écartent d’au plus 0,900 ms du pas nominal. Deux durées s’en écartent de 1,633 ms sur une horloge dont le pas est de 1,667 ms. Le précontrôle existant conserve son plafond de 1 ms. |
| Variable | 3 | L’écart cumulé de présentation dépasse 2,5 s par rapport à une cadence constante nominale. |

## Prototype sur les deux sources à cadence constante

Le transcodage direct AV1/MKV testé avec `-apply_cropping codec -noautorotate` perd le recadrage et la rotation en sortie. Un prototype encode le raster complet en AV1 dans un MP4 de travail, applique la matrice à `tkhd` et ajoute la description `clap`, puis remultiplexe la vidéo en copie dans le MKV avec l’audio et la pièce jointe caméra. Le MKV porte les quatre valeurs de recadrage et la rotation restituée lors du décodage. Le raster de 1 440 × 1 080 et le rendu de 980 × 1 308 sont tous deux vérifiés. Le recadrage et la rotation explicites de la source donnent le même raster présenté que le décodage avec application automatique de ses métadonnées.

| Source privée | Images | Taille source → sortie (octets) | VMAF intégral du raster | VMAF intégral à l’affichage |
| --- | ---: | ---: | ---: | ---: |
| A, 20 images/s | 63 | 5 814 800 → 1 171 911 | 95,156987 | 95,147506 |
| B, 15 images/s | 47 | 5 891 855 → 1 599 188 | 95,962921 | 95,977985 |

Pour ces deux sorties de travail, le PCM décodé correspond à celui des sources, les paquets et chronologies `mebx` correspondent à l’archive et la mesure chromatique dépasse 46 dB. L’écart de départ, de durée et de fin des images reste au plus à 0,667 ms. Les six originaux et la destination occupée conservent leurs empreintes. L’essai de conversion vers cette destination renvoie `DESTINATION_EXISTS`.

Le prototype constitue la base du prochain incrément produit. L’intégrer demande la gestion sûre des offsets du conteneur de travail, la vérification des métadonnées du MKV final, la comparaison sur mire indépendante et sur les deux sources privées, ainsi que l’annulation, le nettoyage et la recette Windows. Les quatre sources hors cadence constante stricte restent à qualifier avec une preuve adaptée à leur chronologie.
