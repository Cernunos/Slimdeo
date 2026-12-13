# Qualification du MP4 HEVC à deux pistes `mett`

## Point de départ

La [PR #43](https://github.com/Cernunos/Slimdeo/pull/43) est intégrée à `main` à `4829960433bc0172882173862ad8f31b4e44381f`. Dans le lot filmé, l’inspection du MP4 Pixel affiche une vidéo HEVC `hvc1`, 1 920 × 1 080, BT.709 pleine plage, AAC `mp4a` stéréo à 48 kHz et deux pistes `mett`, dont une avant la vidéo dans la liste des flux. Le fichier d’origine est resté sur le poste de son propriétaire.

La référence de #43 publie une mire HEVC pleine plage avec AAC stéréo. Les mêmes flux sont refusés dès l’ajout de deux pistes `mett`. FFprobe restitue leurs paquets, mais son rapport testé est identique octet pour octet après remplacement du seul MIME d’une description `mett` par un autre de même longueur. Ce constat impose de vérifier la description binaire en plus des données de chaque paquet. [Triage du lot filmé](qualification-quicktime-mebx.md) · [Registre MP4RA](https://mp4ra.org/registered-types/codecs)

## Profil et motifs de refus

Dans l’aperçu habituel, ajouter le MP4, conserver **Audio automatique** et **Rendu d’origine**, puis lancer **Analyser**. Le profil de réserve exerce HEVC `hvc1` SDR BT.709 pleine plage en 4:2:0 sur 8 bits, à cadence constante, AAC LC stéréo à 48 kHz et exactement deux pistes `mett`. La recette audio automatique produit du FLAC stéréo et contrôle les échantillons décodés et la synchronisation.

Le MP4 non fragmenté doit déclarer une piste `application/meta` et une piste `application/microvideo-image-meta`, avec une référence locale. Ces deux valeurs sont signalées sur des fichiers Pixel par ExifTool. Les captures reçues renseignent les tags des pistes, leur type MIME reste à constater sur le fichier filmé. [Observation dans ExifTool](https://github.com/exiftool/exiftool/blob/master/lib/Image/ExifTool/QuickTimeStream.pl#L2733-L2734)

| Disposition d’une description de piste | Décision du profil |
| --- | --- |
| Référence locale ISO et champ `content_encoding` vide avant le MIME | Admise avec les deux MIME qualifiés et la même disposition sur les deux pistes. |
| Disposition Android à deux chaînes MIME identiques dans chaque description | Admise avec les deux MIME qualifiés et la même disposition sur les deux pistes. Cette écriture n’a pas de champ d’encodage distinct. |
| MIME étranger, dupliqué entre les deux pistes ou discordant dans une description Android | Refus de la description ou de la paire. |
| Encodage ISO non vide, ancien Android à une seule chaîne ou formes mêlées | Refus de la description ou de la paire. |
| Une seule piste `mett`, une troisième piste ou une piste de données d’un autre type | Refus de la composition de pistes. |
| Référence externe, source tronquée, paquet masqué ou répété par le montage | Refus structurel ou refus de la preuve des paquets. |

La disposition Android à deux chaînes est documentée par le code Android à partir de l’API 29. La forme ISO distingue une valeur vide d’une déclaration d’encodage. La recette conserve les octets propres à la forme qu’elle reçoit. [Écriture Android MPEG4Writer](https://android.googlesource.com/platform/frameworks/av/+/49509200dca7c4a2137f7a0034b6880fad97804e/media/libstagefright/MPEG4Writer.cpp#4105) · [Lecture Android MPEG4Extractor](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/main/media/module/extractors/mp4/MPEG4Extractor.cpp#1773)

## Preuve dans le MKV

La pièce jointe `slimdeo-camera-data.zip` conserve `source-mp4-moov.mp4box` octet pour octet, y compris les deux descriptions `mett`, les horloges et les références. `data-tracks.xml` contient les octets des paquets, leurs positions, PTS, DTS, durées et empreintes sur la chronologie de présentation. `data-tracks-unedited.xml` consigne les paquets et empreintes avant les éditions. Les rapports doivent couvrir l’inventaire déclaré et correspondre par piste, position, durée et empreinte. Les tables `stco` ou `co64` bornent les descriptions de blocs et les positions relevées par FFprobe doivent rester dans les blocs du fichier source.

Le départ vidéo inscrit dans `source-metadata.xml` est confronté à la première image décodée. Le temps relatif d’un paquet se calcule en secondes à partir de son PTS et de son horloge, moins le départ vidéo exprimé dans l’horloge de la vidéo. Le MKV lit les pistes AV1 et FLAC. La pièce jointe restitue la chronologie d’origine pour l’exploitation des métadonnées. Le vérificateur reconstruit l’archive depuis le MP4 et compare les empreintes des pièces jointes au MKV.

Les limites du conteneur, des descriptions et de l’inventaire précèdent l’extraction. `moov` et l’ensemble des échantillons sont bornés chacun à 16 Mio, à 1 Mio par échantillon et 100 000 échantillons au total. Le profil exige des références locales, des horloges positives et, si une édition est présente, un segment média éventuellement précédé d’une attente. La découverte par contenu reste bornée à 4 Mio et un `moov` éloigné peut laisser la ligne indéterminée. L’import par extension permet d’exercer le précontrôle complet de cette ligne.

Une sortie admissible conserve les pistes attendues et passe le décodage intégral, le VMAF demandé, le gain strict et la revalidation lors de la publication. La qualité sur extraits sert à orienter l’analyse. L’estimation de taille du MKV est hors périmètre de cette recette avec métadonnées.

## Réserve et résultats

Le générateur produit trois clips de mise au point et quatorze clips de réserve distincts, chacun décliné avec les deux dispositions. La réserve couvre 320 × 240 à 1 920 × 1 080, 24 à 30 images/s (dont 30 000/1 001), des clips de 1,4 à 3,7 s et plusieurs niveaux de mouvement et de détail. Sept cas par disposition placent une piste `mett` avant la vidéo dans l’ordre des flux. Quatre sources de la réserve Android ont des offsets `co64` pour les pistes de données. Le manifeste SHA-256 est `a2e1da3316801284f8387c5f0cae66a54eefd5288de3748edce1b032e1ef487e`.

| Disposition | Analyses à la cible avant → après | Publications avant → après | Refus après | VMAF intégral des sorties |
| --- | ---: | ---: | --- | ---: |
| ISO, champ d’encodage vide | 0/14 → 14/14 | 0/14 → 12/14 | 2 gains insuffisants | 95,825181–98,657217 |
| Android, MIME répété | 0/14 → 14/14 | 0/14 → 12/14 | 2 gains insuffisants | 95,825181–98,657217 |

Les 28 refus de la référence provenaient des pistes supplémentaires. Les douze publications ISO sont passées de 21 733 661 à 7 460 637 octets cumulés et les douze Android de 21 734 081 à 7 460 771 octets. Le gain médian des sorties est de 63,99 % dans chaque disposition. Par disposition, la recherche par contenu passe de 13 non qualifiées et une indéterminée à 13 vidéos et une indéterminée. Le fichier 1080p de 4,64 Mo au `moov` tardif est publié par le parcours d’import par extension. [Relevé de la réserve](mesures-pixel-mett.tsv)

| Phase, médiane et étendue (ms) | ISO avant → après | Android avant → après |
| --- | ---: | ---: |
| Découverte | 8,944 [6,275–17,191] → 9,819 [7,049–25,157] | 11,188 [8,125–18,713] → 10,300 [6,599–18,809] |
| Précontrôle | 7,123 [5,874–23,895] → 187,947 [38,468–645,811] | 8,665 [6,570–33,614] → 164,391 [34,032–549,853] |
| Analyse | 24,940 [22,164–46,151] → 1 212,009 [429,979–6 170,486] | 31,801 [24,469–49,044] → 1 337,305 [384,703–5 515,603] |
| Conversion | 33,483 [29,004–55,207] → 2 828,707 [1 025,065–10 862,878] | 46,291 [29,821–106,101] → 3 097,660 [1 005,265–7 506,312] |

Les délais de la référence mesurent un refus précoce. Après correction, le précontrôle décode les images, l’analyse évalue les extraits et la conversion vérifie la sortie entière. Les empreintes des sources et de la destination occupée ont été vérifiées à chaque ligne. Le banc de 10 240 fichiers conserve 192 sondes, trois contrôles ciblés couvrant 46 167 octets à l’ouverture et zéro parcours, sonde ou lecture d’empreinte sur les sept éditions suivantes.

La vérification indépendante des 24 sorties a décodé intégralement 735 images et 1 350 240 échantillons par canal pour chaque disposition. Elle compare la géométrie, les déclarations de couleur et les PTS vidéo et audio, ainsi que le PCM S24. Elle compare aussi le `moov` et les 72 paquets `mett` de chaque disposition aux octets lus à leur position dans la source, sur les deux chronologies. Un témoin supplémentaire vérifie les canaux distincts avec des salves à 440 Hz à gauche et 733 Hz à droite. Il publie une sortie de 28 249 octets depuis 38 984 octets à 96,531140 VMAF intégral. Les empreintes PCM sont distinctes entre canaux et identiques avant et après pour chaque canal sur 57 600 échantillons.

Les cas limites, produits séparément, exercent les refus de MIME inconnu, d’ancienne déclaration Android et de gain insuffisant. Les tests intégrés exercent également deux MIME différents dans une même entrée Android, un encodage ISO non vide, des pistes manquantes ou surnuméraires, une édition qui masque un paquet, la troncature, l’annulation de la vérification et le refus à taille égale. La recette couvre les échantillons à durée positive. Un MP4 extrait de la Motion Photo publique Pixel 8a d’Immich exerce un voisin filmé avec deux pistes vidéo, deux autres MIME `mett` et des durées terminales nulles. Il reste refusé au contrôle des pistes vidéo. Sur ce témoin, FFprobe 8.1.4 omet le paquet de la piste à un seul échantillon de durée nulle, même avant édition. [Témoin public Pixel 8a](https://github.com/immich-app/test-assets/blob/ec56cc6c1d76c45bc9615dc6ea232470a2b0a3a1/formats/motionphoto/pixel-8a.jpg)

## Reproduction et clavier

Générer le corpus avec FFmpeg 7.1.6 `libx265`, puis utiliser Java 25 et le couple FFmpeg 8.1.4 embarqué du DEB qualifié de la PR #40 pour les mesures et la preuve. Pour la référence, lancer le même outil Java avec les classes du `main` intégrant la PR #43, en choisissant un dossier de sorties distinct.

```bash
python3 tools/generate_pixel_mett_corpus.py /chemin/vers/corpus-neuf
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
for layout in iso android; do
  java -Dslimdeo.media.dir="$SLIMDEO_MEDIA" --class-path target/classes \
    tools/MeasureTimedMovProfiles.java "/chemin/vers/corpus-neuf/reserve-$layout" "sorties-$layout" .mp4 \
    > "mesures-$layout.tsv"
  python3 tools/verify_pixel_mett_outputs.py /chemin/vers/corpus-neuf "reserve-$layout" \
    "sorties-$layout" "mesures-$layout.tsv" --ffmpeg "$SLIMDEO_MEDIA/ffmpeg" --ffprobe "$SLIMDEO_MEDIA/ffprobe"
done
```

Sous JavaFX 25.0.2 et Xvfb, la fenêtre a été exercée au clavier à 760 × 660 dans les douze catalogues. La recette ouvre une collection avec un MP4 Android à deux pistes `mett` et sa variante à une seule piste, lance **Analyser**, parcourt et copie le détail accessible au clavier, puis revient à la sélection avec F6. La recette Windows graphique et la mesure du lot filmé restent à réaliser sur poste. [Fixtures des tests Maven](../src/test/resources/media/README.md)
