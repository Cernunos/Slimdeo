# Qualification des MP4 Pixel avec pistes `mett`

## Ralenti HEVC portrait à une piste `mett`

Sur `main` à `4594201843d5`, le lot reconnaît le MP4 Pixel 6 puis le refuse avant encodage. Le rapport anonymisé indique `source_verification / UNSUPPORTED_SOURCE_ADDITIONAL_TRACK`. L’inspecteur présente les pistes, la rotation et les déclarations vidéo. Il établit la cadence moyenne déclarée. La conversion compare ensuite les intervalles réels de chaque image.

| Caractéristique | Observation sur le témoin |
| --- | --- |
| Vidéo et rendu | HEVC Main `hvc1`, 1 920 × 1 080, 4:2:0 sur 8 bits, pixels carrés et matrice exacte à −90°. BT.709 pleine plage, concordante dans la déclaration `nclx` du MP4, la VUI HEVC et les images décodées. |
| Chronologie de présentation | 375 images sur une horloge à 90 kHz. Durées entre 2 785 et 3 202 tops. Le dernier intervalle commence à 1 119 091 et se termine à 1 122 100. Durée 12,467778 s, cadence moyenne 30,0775 i/s. |
| Métadonnées de capture | Le conteneur déclare 120 i/s à la capture. L’archive conserve cette déclaration. L’encodage AV1 suit la chronologie de présentation des images. |
| Piste `mett` | 375 paquets, horodatages PTS et DTS et durées égaux aux paquets vidéo sur toute la piste. Une description Android `application/meta` répétée et une référence aux données locales. Aucun montage ni référence explicite à un autre identifiant de piste. |
| Audio | AAC LC stéréo 48 kHz. La première distance entre paquets vaut 1 336 échantillons, pour 1 024 échantillons décodés. Les preuves existantes de copie AAC Pixel vérifient les paquets, leurs positions relatives et les échantillons décodés. |

La cadence d’acquisition et la cadence de lecture désignent deux informations différentes pour un ralenti. [Définition Android de la cadence de capture](https://developer.android.com/reference/android/media/MediaFormat#KEY_CAPTURE_RATE)

Le profil exige l’accord des tables vidéo et métadonnées sur l’horloge, le nombre de paquets et chaque intervalle positif depuis l’origine. Les deux pistes jouent dans leur ordre d’origine. La filière des archives MP4 vérifie les rapports natifs avec et sans application des edits, le contenu des paquets et les temps `mett`. Elle joint la boîte `moov` originale. La vérification de la vidéo rapproche ensuite chaque image décodée des tables et compare toute la sortie après encodage de la rotation dans les pixels. Le MKV est soumis à `PublicationPolicy`, avec VMAF intégral, contrôles de conservation et gain strictement positif.

En audio automatique, la recette garde l’AAC et applique les preuves de copie Pixel. Une piste dont les échantillons décodés sont séparés par un intervalle ne satisfait pas le contrat de transcodage audio continu de Slimdeo. Le motif d’une piste `mett` mal calée ou incomplète est `METT_SAMPLE_TIMELINE`. Une déclaration colorimétrique hors recette peut produire `MP4_COLOR_DECLARATION`. Les diagnostics préservent ces codes après réouverture et export.

### Réserve réelle indépendante

Les exemples proposés au téléchargement par Photography Blog ont été examinés avec les outils embarqués. Le contrat porte sur les propriétés détectées du média.

| Témoin | Écart observé |
| --- | --- |
| Pixel 7 Pro, capture à 120 i/s | 866 images et 862 échantillons `mett`. Le premier échantillon de métadonnées couvre cinq images, puis les paquets se retrouvent alignés. Vidéo HEVC Main pleine plage BT.709 et AAC LC stéréo 48 kHz. |
| Pixel 7 Pro, capture à 240 i/s | 1 217 images et 1 217 échantillons alignés. AAC stéréo 24 kHz. |
| Pixel 5, capture à 120 i/s | 4 057 images et 4 057 échantillons alignés. Vidéo H.264 et colorimétrie différente. |

La disposition du témoin Pixel 6 est reproduite sur mire. La réserve réelle exerce des dispositions voisines et montre que le descripteur `application/meta` ne suffit pas à prouver un échantillon par image. La seconde capture indépendante de la disposition admissible reste à trouver. [Exemples Pixel 7 Pro de Mark Goldstein](https://www.photographyblog.com/reviews/google_pixel_7_pro_review) · [Exemples Pixel 5 de Tim Coleman](https://www.photographyblog.com/reviews/google_pixel_5_review)

### Mesure du gain à VMAF 95

L’original de 13 854 127 octets passe les preuves de chronologie, de couleur, d’audio et d’archive sur les candidats ci-dessous. Le moteur de référence SVT-AV1 3.1.2 atteint le seuil demandé avec un candidat plus volumineux. La mire synthétique à profil équivalent atteint 97,03 et réduit la taille. L’admissibilité du média et la publication d’un gain sont deux décisions distinctes.

| Recette CPU | CRF | VMAF intégral | Octets du candidat | Écart de taille |
| --- | ---: | ---: | ---: | ---: |
| SVT-AV1 preset 8 | 20 | 94,229061 | 12 357 755 | −10,80 % |
| SVT-AV1 preset 8 | 18 | 94,626139 | 14 740 949 | +6,40 % |
| SVT-AV1 preset 8 | 16 | 94,902849 | 16 937 668 | +22,26 % |
| SVT-AV1 preset 8 | 14 | 95,462420 | 21 146 735 | +52,64 % |
| SVT-AV1 preset 6, essai isolé de la recette | 22 | 94,745147 | 13 730 554 | −0,89 % |
| SVT-AV1 preset 6, essai isolé de la recette | 21 | 94,945856 | 14 793 175 | +6,78 % |

Les mesures portent sur le fichier entier. Les tests de compatibilité vérifient également le rejet des pistes incomplètes, décalées, d’un MIME hors profil, d’une matrice incompatible et d’une déclaration colorimétrique discordante. Le bilan de livraison consigne le verdict du parcours de lot, le rejeu des neuf originaux précédents et les références exactes des paquets. [PR du lot](https://github.com/Cernunos/Slimdeo/pulls?q=is%3Apr+head%3Afeature%2Fpixel-single-mett-slow-motion)

## Extension aux MP4 filmés

La version de la PR #53 sert de référence pour cet incrément. Avec **Audio automatique**, **Rendu d’origine** et une cible VMAF de 95, le rapport de référence indique neuf refus avant l’encodage pour le motif `UNSUPPORTED_SOURCE_ADDITIONAL_TRACK`. Le premier rejeu a reproduit les huit refus des originaux disponibles. Le neuvième original, un HEVC en portrait, a rejoint la campagne finale. Les fichiers d’origine et leurs identifiants restent hors du dépôt. [PR #53](https://github.com/Cernunos/Slimdeo/pull/53)

| Groupe observé | Témoins disponibles | Profil visé par l’extension |
| --- | ---: | --- |
| MP4 HEVC en paysage | 3 | HEVC `hvc1`, SDR BT.709 pleine plage, 4:2:0 sur 8 bits, AAC LC stéréo à 48 kHz. Une piste `application/meta` et une piste `application/microvideo-image-meta`. |
| MP4 HEVC en portrait | 4 | Même profil, avec pixels carrés et matrice orthogonale exacte de −90° sans translation. Le MKV porte la rotation dans les pixels. |
| MP4 H.264 issu de Motion Photo | 2 | H.264 High `avc1`, SDR BT.709 pleine plage, 4:2:0 sur 8 bits, AAC LC stéréo à 48 kHz. Trois MIME Android distincts `application/motionphoto-highres`, `application/microvideo-meta-stream` et `application/microvideo-image-meta`. Les témoins font 1 024 × 768 avant la rotation de −90°. |

Dans les sept HEVC filmés, `stts` déclare un seul échantillon de durée nulle pour `application/microvideo-image-meta`. Les tables du MP4 le référencent dans `mdat`, avec des octets présents. FFprobe 8.1.4 l’omet de ses listes de paquets, même sans les éditions du conteneur. Les deux MP4 H.264 contiennent aussi des échantillons terminaux de durée nulle dans d’autres pistes `mett`.

La lecture directe exige que la durée nulle appartienne au dernier échantillon, que la somme des durées précédentes corresponde à la durée déclarée et que les tables placent tous les octets concernés dans `mdat`. Elle exige une piste sans liste d’édition ni décalage entre décodage et présentation. L’archive ZIP conserve les octets du `moov` et place l’échantillon dans `data-tracks-raw/track-{id}-offset-{position}.bin`. Si FFprobe restitue cet échantillon avec une durée déduite, l’identité, l’horloge, l’heure et l’empreinte sont comparées aux tables et octets d’origine. La durée brute reste dans `stts`.

Les neuf sources ont une chronologie vidéo à pas variable. Sur les deux H.264, la dernière image est présente à la fin déclarée de la piste et son intervalle brut est nul. FFprobe expose cette image avec une durée de présentation positive. La recette vérifie que le MKV présente bien toutes les images, tandis que l’archive conserve les tables d’origine. Pour chaque image intermédiaire, l’intervalle entre deux débuts successifs doit correspondre à celui de la source. La durée du bloc MKV doit également rejoindre le début suivant. Ces comparaisons tolèrent au plus 1 ms. Pour la dernière image, le début, la durée et la fin sont vérifiés directement avec la même tolérance. Pour le portrait, les boîtes de la vidéo et du film corroborent la matrice. La géométrie finale et la comparaison de qualité se réfèrent à l’image orientée à la lecture.

Le mode **Audio automatique** conserve les paquets AAC des profils Pixel qualifiés avec échantillons `mett` de durée nulle. Cette copie conserve les intervalles de l’horloge audio observés sur ces fichiers. La preuve compare les paquets, leur calage relatif à l’image et l’intégralité du PCM décodé.

La recette Pixel propose des réglages AV1 plus compressés aux sources qui conservent une marge de qualité. Le calcul de VMAF intégral, les contrôles de conservation et l’exigence d’une sortie strictement plus petite s’appliquent à chaque résultat. Sur un portrait HEVC de 3,83 s, le CRF 38 atteint 99,91 points mais augmente la taille. Le CRF 46 est admissible à 95,37 points avec un gain de 24,44 %. Le CRF 52 perd trop de qualité sur la même source avec 83,47 points.

### Recette de l’extension

1. Rejouer le même lot sur la référence #53 puis sur le candidat avec les réglages ci-dessus et deux dossiers de sortie distincts.
2. Comparer les états, les motifs, le VMAF intégral, le gain de taille et les empreintes des fichiers protégés. Distinguer une source reconnue et un résultat qui satisfait les conditions de publication.
3. Vérifier séparément le nombre d’images, les débuts, durées et fins de présentation, la géométrie, la plage vidéo et le PCM décodé. Comparer les échantillons `mett`, y compris ceux que FFprobe omet, à leurs emplacements dans `mdat`. Exercer le rejet des descriptions non qualifiées et des tables incohérentes avec les mires de régression.
4. Reporter les résultats agrégés par profil, la version des outils et le système testé. Garder les sorties, journaux nominatifs et empreintes des médias d’origine en local.

Le banc utilise Java 25 et les outils vidéo qualifiés. Les tests d’intégration couvrent les deux profils portrait avec des mires synthétiques, qui incluent des échantillons de durée nulle et un audio AAC à intervalles variables. Le dossier du corpus doit contenir les seuls témoins à mesurer et les dossiers de sortie doivent être nouveaux. [Fixtures des tests Maven](../src/test/resources/media/README.md)

```bash
./mvnw verify -Dmedia.integration=true -Dav1.integration=true
java -Dslimdeo.media.dir="$SLIMDEO_MEDIA" --class-path target/classes \
  tools/MeasureTimedMovProfiles.java "$CORPUS_PIXEL" "$SORTIES_PIXEL" .mp4 > "$MESURES_PIXEL"
```

### Mesures sur les neuf originaux

Sous Linux avec FFmpeg et FFprobe 8.1.4, les neuf sources produisent un MKV avec **Audio automatique**, **Rendu d’origine** et une cible VMAF de 95. Le lot passe de 361 281 296 à 102 451 053 octets, soit **71,64 % de gain**. Les originaux restent identiques.

| Profil | Sorties enregistrées | VMAF intégral | Gain sur la taille cumulée |
| --- | ---: | ---: | ---: |
| HEVC paysage | 3/3 | 95,37–96,59 | 73,14 % |
| HEVC portrait | 4/4 | 95,37–96,76 | 60,99 % |
| H.264 Motion Photo | 2/2 | 95,33–98,14 | 42,79 % |

Un second contrôle des MKV par décodage et lecture directe des fichiers compare 4 371 images et vérifie leur chronologie à 1 ms près. Les paquets AAC et le PCM décodé concordent avec les sources. Les archives jointes contiennent les `moov` octet pour octet et les 4 383 échantillons des pistes `mett`, dont 12 de durée nulle. La vérification compare les données, positions et horodatages aux tables du MP4 d’origine. Pour les six portraits, les pixels décodés correspondent mieux à l’orientation attendue qu’à son opposée dans la comparaison SSIM.

## Qualification initiale du HEVC à deux pistes

### Point de départ

La [PR #43](https://github.com/Cernunos/Slimdeo/pull/43) est intégrée à `main` à `4829960433bc0172882173862ad8f31b4e44381f`. Dans le lot filmé, l’inspection du MP4 Pixel affiche une vidéo HEVC `hvc1`, 1 920 × 1 080, BT.709 pleine plage, AAC `mp4a` stéréo à 48 kHz et deux pistes `mett`, dont une avant la vidéo dans la liste des flux. Le fichier d’origine est resté sur le poste de son propriétaire.

La référence de #43 publie une mire HEVC pleine plage avec AAC stéréo. Les mêmes flux sont refusés dès l’ajout de deux pistes `mett`. FFprobe restitue leurs paquets, mais son rapport testé est identique octet pour octet après remplacement du seul MIME d’une description `mett` par un autre de même longueur. Ce constat impose de vérifier la description binaire en plus des données de chaque paquet. [Triage du lot filmé](qualification-quicktime-mebx.md) · [Registre MP4RA](https://mp4ra.org/registered-types/codecs)

### Profil et motifs de refus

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

### Preuve dans le MKV

La pièce jointe `slimdeo-camera-data.zip` conserve `source-mp4-moov.mp4box` octet pour octet, y compris les deux descriptions `mett`, les horloges et les références. `data-tracks.xml` contient les octets des paquets, leurs positions, PTS, DTS, durées et empreintes sur la chronologie de présentation. `data-tracks-unedited.xml` consigne les paquets et empreintes avant les éditions. Les rapports doivent couvrir l’inventaire déclaré et correspondre par piste, position, durée et empreinte. Les tables `stco` ou `co64` bornent les descriptions de blocs et les positions relevées par FFprobe doivent rester dans les blocs du fichier source.

Le départ vidéo inscrit dans `source-metadata.xml` est confronté à la première image décodée. Le temps relatif d’un paquet se calcule en secondes à partir de son PTS et de son horloge, moins le départ vidéo exprimé dans l’horloge de la vidéo. Le MKV lit les pistes AV1 et FLAC. La pièce jointe restitue la chronologie d’origine pour l’exploitation des métadonnées. Le vérificateur reconstruit l’archive depuis le MP4 et compare les empreintes des pièces jointes au MKV.

Les limites du conteneur, des descriptions et de l’inventaire précèdent l’extraction. `moov` et l’ensemble des échantillons sont bornés chacun à 16 Mio, à 1 Mio par échantillon et 100 000 échantillons au total. Le profil exige des références locales, des horloges positives et, si une édition est présente, un segment média éventuellement précédé d’une attente. La découverte par contenu reste bornée à 4 Mio et un `moov` éloigné peut laisser la ligne indéterminée. L’import par extension permet d’exercer le précontrôle complet de cette ligne.

Une sortie admissible conserve les pistes attendues et passe le décodage intégral, le VMAF demandé, le gain strict et la revalidation lors de la publication. La qualité sur extraits sert à orienter l’analyse. L’estimation de taille du MKV est hors périmètre de cette recette avec métadonnées.

### Réserve et résultats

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

### Reproduction et clavier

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
