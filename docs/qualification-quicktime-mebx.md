# Qualification des MOV QuickTime à deux pistes `mebx`

## Point de départ

La PR [#42](https://github.com/Cernunos/Slimdeo/pull/42) est intégrée à `main` à `283dee67aa775104d9a8848639af11e55243d25a`. Le lot manuel de 29 sources avait annoncé quatre cibles atteintes sur extraits et 25 sources incompatibles. Son bilan de conversion indique trois publications et 26 refus, pour 627,51 Mio de gain. Les six inspections reçues montrent plusieurs familles. Une seule inspection confirme le profil du MOV retenu parmi les six noms MOV numérotés visibles au bilan. Les médias du lot restent sur le poste de leur propriétaire. Le taux de publication après correction sur ces 29 originaux reste à relever sur place.

| Inspection | Vidéo et audio déclarés | Autres pistes | Décision et preuve |
| --- | --- | --- | --- |
| MOV QuickTime | H.264 `avc1`, 1 440 × 1 080, `yuvj420p`, P3 D65 pleine plage, AAC `mp4a` mono 44,1 kHz | Deux `data/mebx` | Refus `ADDITIONAL_TRACK` reproduit sur une mire équivalente. Profil retenu. |
| MP4 avec sous-titres | H.264 `avc1`, AAC `mp4a` stéréo 48 kHz | `subtitle/mov_text/tx3g` | La copie native dans MKV échoue avec FFmpeg embarqué. Une conversion texte sur une autre version de FFmpeg a perdu un lien `href` d’un sous-titre témoin. Une qualification spécifique est nécessaire. |
| MP4 caméra UHD | H.264 `avc1`, 3 840 × 2 160 à 25 i/s, transfert `iec61966-2-4`, PCM BE 16 bits `twos` stéréo 48 kHz | `data/rtmd` | Une mire de même profil vidéo et audio avec `rtmd` synthétique publie déjà avec le code de #42, 8 464 818 → 5 326 817 octets avec VMAF intégral 95,842744. Le motif du fichier filmé reste à relever. |
| MP4 HEVC pleine plage | HEVC `hvc1`, 1 920 × 1 080, `yuvj420p` BT.709, AAC `mp4a` stéréo 48 kHz | Deux `data/mett` | Le refus est reproduit en ajoutant deux vrais `mett` à une mire par ailleurs publiable. Changer leur MIME à taille égale laisse le rapport de paquets FFprobe identique. Qualification dédiée à l’entrée `mett`. |
| Deux MP4 avec audio et vidéo | H.264 `avc1`, AAC `mp4a` stéréo 48 kHz. Un portrait à 30 i/s déclarées et un paysage à 29,868 i/s moyennes | Aucune piste supplémentaire affichée | Des mires de même disposition passent avec #42. Une mire H.264/AAC à laquelle une image a été retirée échoue sur `UNSUPPORTED_FRAME_TIMING`. Les cadences moyennes des captures ne suffisent pas à établir ce motif. |

## Profil et conservation

Dans l’aperçu habituel, ajouter le MOV et conserver **Audio automatique** et **Rendu d’origine**. La recette couvre les MOV QuickTime non fragmentés avec une vidéo H.264 SDR progressive à cadence constante, en 4:2:0 sur 8 bits, une piste AAC LC mono à 44,1 kHz et exactement deux pistes de données `mebx`. Le son de la recette devient du FLAC mono, avec contrôle du PCM décodé et de sa synchronisation. Les mires couvrent les déclarations BT.709 en plage limitée et P3 D65 avec matrice SMPTE170M et transfert BT.709 en pleine plage. Les autres contrôles de couleur, de cadence, de dispositions et de métadonnées vidéo s’appliquent séparément.

La description `mebx` d’un MOV inclut un dictionnaire de clés. FFprobe expose les paquets et leurs horodatages et omet ce dictionnaire du rapport testé. Le MKV traite donc ces données comme une archive, dans la pièce jointe `slimdeo-camera-data.zip`. [Description des pistes temporisées QuickTime](https://developer.apple.com/documentation/quicktime-file-format/timed_metadata_sample_descriptions) · [Registre MP4RA](https://mp4ra.org/registered-types/codecs)

- `source-quicktime-moov.movbox` contient la boîte `moov` d’origine octet pour octet. Elle conserve les identifiants, les descriptions, les dictionnaires, les références, les horloges et les éditions. Les offsets d’origine situent les échantillons dans le MOV source.
- `data-tracks.xml` contient les paquets présentés avec leur contenu, position, durée, PTS, DTS, empreinte et horloge. `data-tracks-unedited.xml` consigne les paquets et empreintes sur l’horloge du média avant édition. Le repère vidéo dans `source-metadata.xml` est contrôlé contre la première image décodée. Il permet de rapporter les PTS aux mêmes images de la sortie.
- Les deux rapports doivent couvrir tous les échantillons déclarés, avec des positions uniques bornées aux blocs de média locaux et les mêmes longueurs, durées et empreintes. L’édition peut décaler la présentation. Le contrôle refuse une édition qui masque ou répète un paquet. L’archive reconstruite depuis la source est comparée aux pièces jointes de la sortie par empreinte.

Les métadonnées restent consultables en extrayant la pièce jointe avec un outil Matroska. L’archive conserve leur repère QuickTime. La lecture ordinaire du MKV utilise les pistes natives AV1 et FLAC. La lecture borne `moov` à 16 Mio, les données des deux pistes à 16 Mio au total et 1 Mio par échantillon, leur nombre à 100 000 et les éditions à un segment média, éventuellement précédé d’une attente. Le libellé de refus de `mebx` indique le profil requis. La recherche par contenu reste bornée à 4 Mio par fichier et peut laisser un MOV au `moov` tardif indéterminé. L’import habituel par extension permet d’exercer le précontrôle complet de ce fichier.

Un résultat d’analyse sur extraits reste indicatif. La publication exige le décodage intégral, la chronologie et les données attendues, la revalidation de la source et de la destination, le gain strict de taille et le VMAF demandé sur toutes les images. Les variantes filmées avec matrice de rotation, cadence variable, autres formats audio, autres pistes ou autre topologie QuickTime demandent leur propre qualification.

## Banc et résultats

Trois sources distinctes ont servi à la mise au point. Le jeu réservé a été fixé à quatorze sources synthétiques, de 320 × 240 à 1 440 × 1 080, de 24 à 30 i/s et de 1,50 à 3,40 s, avec des motifs et couleurs variés. Onze sources sont en P3 D65 pleine plage, dont dix publiées, et trois déclarent BT.709 limité, dont deux publiées. Aucun média utilisateur n’entre dans les outils ou la réserve. Le même corpus est passé sur #42 puis le correctif, à 95 VMAF avec Audio automatique, par extension, en mesurant aussi la découverte par contenu.

| Mesure sur les 14 sources | Code de #42 | Correctif |
| --- | ---: | ---: |
| Découverte approfondie | 13 non qualifiées, 1 indéterminée | 13 vidéos, 1 indéterminée |
| Précontrôle et analyse à la cible | 0 | 14 |
| Sorties publiées | 0 | 12 |
| Refus | 14 pistes supplémentaires | 2 gains insuffisants |
| Précontrôle, médiane [étendue], ms | 14,847 [9,922–37,553] | 118,640 [30,438–828,505] |
| Analyse, médiane [étendue], ms | 34,263 [27,538–69,779] | 1 135,726 [456,210–4 919,405] |

Les délais de #42 correspondent à un refus précoce. Le correctif inspecte les images et évalue les extraits. Les sorties publiées atteignent 95,150855 à 97,000143 VMAF intégral, pour un gain médian de 51,87 % et une somme de 19 041 787 → 5 515 637 octets. Les deux refus de taille mesurent 73 476 → 151 009 et 105 676 → 156 959 octets, malgré un VMAF intégral supérieur à 97. Les empreintes des sources et de la destination témoin occupée ont été vérifiées sur toutes les lignes. Un contrôle indépendant des douze MKV publiés a relu intégralement les flux vidéo et audio et comparé les dimensions, couleurs et nombres d’images, le PCM et les six paquets avec leurs deux chronologies et la boîte `moov` d’origine. [Relevé de la réserve](mesures-quicktime-mebx.tsv)

```bash
python3 tools/generate_timed_mov_corpus.py /chemin/vers/corpus-neuf
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
java -Dslimdeo.media.dir=/chemin/vers/media --class-path target/classes \
  tools/MeasureTimedMovProfiles.java /chemin/vers/corpus-neuf/reserve /chemin/vers/resultats-neufs
```

Les mires ont été produites avec FFmpeg 7.1.6 et `libx264`. Le banc utilise Java 25 et le couple FFmpeg 8.1.4 du DEB qualifié de la PR #40. Pour la référence, lancer le même outil avec les classes du `main` intégrant la PR #42 et un autre dossier de résultats. L’outil inscrit les verdicts et les mesures en TSV sur sa sortie standard. [Recette de la fixture des tests Maven](../src/test/resources/media/README.md)

Le test FFmpeg passe par l’aperçu et Analyser, exerce le refus d’une piste seule ou mixte, une édition qui masque un échantillon, la perte d’intégrité d’une archive, la troncature et l’interruption. Le témoin fixe publie à 33 412 → 17 024 octets et 96,401680 VMAF sur ses 30 images. Les tests de lecture du conteneur couvrent aussi les tailles incohérentes, la référence externe, la fragmentation et l’annulation de la lecture des métadonnées.

## Clavier et limites

Sous JavaFX 25.0.2 et Xvfb, la fenêtre a été exercée à 760 × 660 au clavier dans les douze catalogues, avec un MOV à une piste et son témoin à deux pistes. La recette ouvre la collection, lance Analyser, lit et copie le détail accessible, restaure le focus et garde la sélection avec F6. Le texte a aussi été parcouru par Ctrl+Début et Ctrl+Fin en français, allemand et anglais. Cette recette couvre les contrôles d’accessibilité JavaFX. Les fichiers provenant du lot manuel et le parcours graphique Windows demandent la recette sur poste.
