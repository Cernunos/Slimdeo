# Qualification des sous-titres MP4 `mov_text/tx3g`

## Parcours et profil

La base de comparaison est `main` à `ffd516f3b069fd04cd164afd1a6f455ee9657f9e`, après la fusion de la [PR #44](https://github.com/Cernunos/Slimdeo/pull/44). L’ajout d’une piste `tx3g` faisait passer la source du parcours de conversion au refus de piste supplémentaire. Le lot manuel signale 6 publications sur 32, 26 refus et 645 Mio gagnés. Un précédent écran d’inspection montre un MP4 H.264, AAC stéréo 48 kHz et `mov_text/tx3g` à 12,817 images/s en moyenne déclarée. La cadence réelle et les modificateurs de cette piste restent à mesurer sur ce MP4. [Triage du lot filmé](qualification-quicktime-mebx.md)

Ajouter le MP4 au lot, garder **Audio automatique** et **Rendu d’origine**, puis lancer **Analyser** et approuver la conversion. Le MKV publié contient une piste de sous-titres UTF-8 sélectionnable dans le lecteur. Le lecteur applique ses propres paramètres d’affichage au texte brut. L’estimation de taille de cette recette reste indisponible.

| Composant | Profil exercé |
| --- | --- |
| Conteneur et vidéo | MP4 non fragmenté, H.264 `avc1` progressif, SDR 4:2:0 sur 8 bits, cadence vérifiée sur les images et rendu d’origine. La réserve exerce BT.709 en plage limitée, en pleine plage et sans déclaration explicite de couleur. |
| Audio | AAC LC stéréo à 48 kHz. La recette automatique exerce le FLAC avec égalité du PCM décodé et vérification de la chronologie. |
| Sous-titre | Une piste `mov_text/tx3g` locale avec une seule description neutre, événements UTF-8 non superposés, accents, retours à la ligne et intervalles sans sous-titres. La langue et les indicateurs par défaut et forcé sont conservés. |
| Sortie | AV1/MKV avec sous-titres natifs `S_TEXT/UTF8`. Gain strict, VMAF intégral à la cible et décodage complet avant publication. |

## Preuve et cas de refus

La preuve croise la description, les positions et les durées des tables MP4 avec les paquets vus par FFprobe avant et après les éditions. Les échantillons de texte sont lus dans leurs blocs du fichier. Le texte utile de chaque événement sert de référence pour la preuve SHA-256 en sortie. Les paquets vides servent à délimiter les intervalles sans texte. Un montage qui masque, répète ou modifie un événement entraîne un refus. Les débuts et les fins doivent être représentables en millisecondes et appartenir à la chronologie vidéo. Le début déclaré de la vidéo est confronté à sa première image décodée.

L’encodeur écrit la liste validée dans un SRT de travail supprimé en fin d’étape et l’intègre comme piste native. Le vérificateur compare le nombre d’événements, chaque empreinte du texte UTF-8, les durées, les débuts et les fins relatifs à la première image vidéo, la langue et les dispositions. La tolérance de la comparaison des temps reste plafonnée à une milliseconde. L’audio, la chrominance, les images, le gain de taille et les empreintes des fichiers protégés suivent les contrôles de publication existants. [Codec Matroska `S_TEXT/UTF8`](https://www.ietf.org/archive/id/draft-ietf-cellar-codec-21.html#name-s_text-utf8)

| Variante | Décision |
| --- | --- |
| Style `styl`, placement `tbox`, lien `href`, description personnalisée ou balise interprétable dans le texte | Refus `mov_text/tx3g` avec invitation à consulter les pistes. Une sonde de texte décodé seule rendait un lien invisible. Le contrôle porte sur les échantillons et leur description. [3GPP TS 26.245](https://www.etsi.org/deliver/etsi_ts/126200_126299/126245/13.00.00_60/ts_126245v130000p.pdf#page=14) |
| Sous-titre supplémentaire, données supplémentaires ou combinaison audio et vidéo hors profil | Refus du profil ou de la composition de pistes. |
| Échantillon tronqué, édition qui cache du texte, durée nulle pour un événement, événement hors vidéo ou non représentable en millisecondes | Refus de la preuve. |
| Annulation, taille égale ou supérieure, score intégral sous la cible ou candidat dont un événement diffère | Aucune publication. Le fichier d’origine et la destination occupée restent intacts. |

Le contrôle des sous-titres est borné à 3 000 échantillons, 8 Kio par échantillon, 1 Mio de données et 16 Mio pour le `moov`. La découverte approfondie reste bornée à 4 Mio. Un `moov` tardif peut produire un état indéterminé même quand l’import par extension permet le précontrôle complet.

## Réserve et mesures

Trois sources distinctes ont servi à la mise au point. Les seize sources réservées comportent cinq événements par piste. Elles s’étendent de 320 × 192 à 1 920 × 1 080, avec un cas vertical, des cadences d’environ 24 à 30 images/s (dont 24 000/1 001 et 30 000/1 001), des clips de 1,4 à 4,1 s et des variations de complexité, de couleur, de langue et de signal stéréo. Les sources réservées, les cas limites et les fichiers manuels sont indépendants. Le SHA-256 du manifeste de génération est `ada34fd4257e3590ff20bad7a43dc549beb98cfe8cb76203b5239bf1b178c364`.

| Résultat sur les mêmes 16 sources, VMAF 95 | Référence | Candidat |
| --- | ---: | ---: |
| Précontrôle accepté | 0/16 | 16/16 |
| Analyse à la cible | 0/16 | 16/16 |
| MKV publié | 0/16 | 14/16 |
| Refus | 16 pistes supplémentaires | 2 gains insuffisants à 97,805348 et 97,497066 VMAF intégral |

Les quatorze publications représentent 22 379 066 octets à l’entrée et 9 614 862 à la sortie, avec un gain médian de 37,13 %. Leur VMAF intégral va de 95,050820 à 97,687439. La découverte approfondie passe de 15 lignes non qualifiées et une indéterminée à 15 vidéos et une indéterminée. Le MP4 de 6,91 Mo dont le `moov` dépasse le budget de découverte publie après import par extension. Le banc vérifie à chaque ligne le SHA-256 de la source et d’une destination occupée. [Relevé de la réserve](mesures-mp4-tx3g.tsv)

| Phase, médiane et étendue (ms) | Référence | Candidat |
| --- | ---: | ---: |
| Découverte | 17,744 [10,525–106,358] | 12,762 [8,630–28,927] |
| Précontrôle | 15,955 [9,830–46,913] | 144,451 [76,931–635,154] |
| Analyse | 52,897 [32,831–156,891] | 1 620,924 [585,894–6 339,490] |
| Conversion | 55,793 [37,494–128,132] | 3 303,790 [1 207,720–8 384,175] |

La vérification indépendante des quatorze sorties décode 953 images et 1 746 720 échantillons par canal. Elle compare 70 événements UTF-8 et leurs temps, 70 échantillons vides dans les sources, les pistes attendues et l’identifiant natif des sous-titres. Les cas limites à une piste stylée et deux pistes de texte sont refusés. Le témoin déjà compact refuse 41 632 octets face à 8 132 octets à l’entrée malgré un VMAF intégral de 97,398379.

Un témoin distinct 1080p à 12,817 images/s constantes, sans couleur déclarée, publie 1 281 433 octets depuis 2 552 187 avec 95,748987 VMAF intégral. Le PCM et les cinq événements sont vérifiés. Un témoin distinct avec une piste `tx3g` inactive par défaut conserve ce choix en sortie.

Les mesures de la référence correspondent à un refus précoce. Le candidat décode les images au précontrôle, évalue les extraits pendant l’analyse et vérifie la sortie entière pendant la conversion. Un premier passage a été arrêté après un blocage FFmpeg sur `reserve-04` avec un candidat à zéro octet. Le même fichier a publié durant le rejeu complet ci-dessus et lors de quatre tentatives consécutives du parcours. Le blocage reste inexpliqué. Les délais du tableau couvrent le rejeu complet.

Le banc d’inventaire existant sur 10 240 fichiers, cinq ouvertures après chauffe, mesure 1 477,535 ms en médiane [1 338,172–1 704,323]. Chaque ouverture traverse une fois l’arbre, lance 192 sondes et vérifie trois empreintes (46 167 octets). Les sept éditions stables déclenchent zéro parcours, zéro sonde et zéro lecture d’empreinte, en 6,783 ms en médiane [3,594–10,675]. L’annulation du parcours est observée en 1,042 ms en médiane [0,715–1,980].

## Reproduction

Générer avec FFmpeg 7.1.6 muni de `libx264`, AAC et `mov_text`. Exécuter les tests et les bancs avec Java 25 et le couple FFmpeg/ffprobe 8.1.4 du DEB qualifié par la PR #40. Pour la référence, lancer le même outil Java sur les classes compilées de la base avec le même corpus et un nouveau dossier de sorties.

```bash
python3 tools/generate_tx3g_corpus.py /chemin/vers/corpus-neuf
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
java -Dslimdeo.media.dir="$SLIMDEO_MEDIA" --class-path target/classes \
  tools/MeasureTimedMovProfiles.java /chemin/vers/corpus-neuf/reserve sorties-tx3g .mp4 \
  > mesures-tx3g.tsv
python3 tools/verify_tx3g_outputs.py /chemin/vers/corpus-neuf reserve sorties-tx3g mesures-tx3g.tsv \
  --ffmpeg "$SLIMDEO_MEDIA/ffmpeg" --ffprobe "$SLIMDEO_MEDIA/ffprobe"
```

Les tests intégrés exercent une piste native avec cinq événements, le décalage entre le départ vidéo et le départ du conteneur, une durée et un texte modifiés, les pistes multiples, les modificateurs, la troncature et l’interruption. Le témoin positif passe de 28 172 à 6 030 octets, avec VMAF intégral de 95,962442 sur 60 images. [Fixtures reproductibles](../src/test/resources/media/README.md)

La fenêtre JavaFX a été exercée au clavier à 760 × 660 sous Xvfb dans les douze catalogues sur les deux fixtures `tx3g`. La recette ouvre une collection avec Tab et Espace, lance l’analyse, parcourt le détail avec Ctrl+Début et Ctrl+Fin, copie le motif et la piste, puis revient à la sélection avec F6. La flèche bas sélectionne le texte compatible. Les noms accessibles ont été vérifiés. La ligne garde 48 px visibles et le détail 64 à 99 px. La vérification avec un lecteur d’écran et la recette graphique sur poste Windows restent ouvertes.
