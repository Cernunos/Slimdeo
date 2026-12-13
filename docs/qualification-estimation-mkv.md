# Estimer la taille finale du MKV

Ce document conserve le banc et les résultats de la [PR #34](https://github.com/Cernunos/Slimdeo/pull/34). L’extension de la copie AAC et la disponibilité actuelle des estimations sont décrites dans [la qualification AAC](qualification-copie-aac.md).

1. Importer ensemble une vidéo H.264 SDR BT.709 en 4:2:0 8 bits sans audio et une vidéo avec AAC LC stéréo. Vérifier que l’aperçu ordinaire ne lance aucune analyse.
2. Activer **Analyser le lot**. L’analyse conserve le score sur extraits, le réglage essayé et la taille extrapolée de la vidéo. La colonne **Extraits / MKV** et le détail de la ligne affichent la plage de taille finale si elle est disponible. L’analyse signale le motif d’indisponibilité pour les autres lignes. Le total additionne les bornes des seules lignes couvertes et indique leur nombre ainsi que le nombre de lignes analysées.
3. Changer la recette après l’analyse, puis relancer l’analyse. Vérifier que la plage précédente disparaît au changement et que l’inventaire et les exclusions du brouillon restent disponibles. Remplacer également une source entre l’aperçu et le lancement. Actualiser le brouillon pour analyser sa nouvelle identité.
4. Annuler une analyse active. Vérifier que les résultats de l’opération interrompue sont indisponibles pour le brouillon. Rejouer le parcours au clavier à 760 × 660 dans chacun des douze catalogues.
5. Pour comparer à la taille réelle, convertir par le parcours habituel avec la même cible, les mêmes réglages de piste et la même politique de recherche. Le verdict final reste fondé sur la taille strictement réduite, la preuve VMAF intégrale et les autres contrôles de publication. Comparer les empreintes des sources et des destinations occupées.

## Périmètre et méthode

La vidéo silencieuse provient d’un MP4 ou d’un MKV avec H.264 progressif à cadence constante, en BT.709 et 4:2:0 8 bits, sans LUT ni piste caméra à archiver. Les choix audio donnent le même résultat en l’absence de piste. L’autre famille exercée est le MKV du même profil vidéo, avec une piste AAC LC stéréo en copie explicite. Sa taille reste indisponible dans l’interface après les résultats de la qualification détaillés ci-dessous. La cible VMAF sur extraits doit être atteinte pour présenter une estimation.

L’estimation initiale extrapole le poids des MKV vidéo des extraits d’après leur durée nominale. Le nouveau calcul extrapole d’après le nombre d’images effectivement encodées sur les extraits et celui décodé intégralement lors de la validation de la source. Il corrige la répétition de l’en-tête du MKV entre extraits. Dans le banc de qualification de la copie AAC, il ajoute la taille de l’audio copié avec une approximation de son cadrage Matroska. FFmpeg mesure le flux AAC cadré en ADTS sans décodage audio. Les lectures auxiliaires du banc sont annulables et bornées à 30 secondes et 128 Mio de flux.

L’estimation repose sur le premier réglage qui atteint la cible sur extraits. La conversion peut retenir un autre réglage après mesure intégrale. Une source trop compacte peut aussi conduire au refus de la publication. La mesure de couverture porte sur les tailles réellement publiées, avec les refus et les abstentions comptés séparément. La qualification vise la taille du MKV final. Le temps de conversion et l’espace temporaire feront l’objet d’autres mesures.

## Banc reproductible

Les valeurs publiées proviennent du commit `ef132be` de la #34. Les commandes ci-dessous utilisent le namespace actuel. Pour rejouer à la révision mesurée, utiliser les commandes de [la recette à `ef132be`](https://github.com/Cernunos/Slimdeo/blob/ef132be/docs/qualification-estimation-mkv.md). Utiliser Java 25 et les outils vidéo qualifiés de [la recette commune](qualification.md). Le générateur utilise un FFmpeg complet avec les sources synthétiques `lavfi` et libx264. Les analyses et conversions utilisent le FFmpeg et le ffprobe du DEB de la PR #33. Le corpus contient 12 sources de calibration, 18 sources réservées par famille et des cas limites séparés. Les thèmes et graines de la réserve sont distincts de ceux utilisés en calibration. Les enregistrements `sources.tsv` permettent de vérifier chemins, paramètres et empreintes des entrées.

```bash
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
mkdir -p target/benchmark-tools
javac -cp target/classes -d target/benchmark-tools tools/MeasureMkvSize.java tools/MeasureMkvAnalysisTime.java
for split in calibration reserve edge; do
  python3 tools/generate_mkv_size_corpus.py target/corpus-mkv "$split" \
    --ffmpeg /chemin/vers/ffmpeg-complet --ffprobe /chemin/vers/media/ffprobe
  java -Dslimdeo.media.dir=/chemin/vers/media -cp target/classes:target/benchmark-tools \
    cernunos.slimdeo.infrastructure.ffmpeg.MeasureMkvSize \
    target/corpus-mkv "$split" "target/mkv-$split" 2 aac-candidat
done
```

Le paramètre du banc `aac-candidat` mesure aussi la formule de taille AAC avant activation dans l’interface. Pour recetter le comportement utilisateur, rejouer la commande dans un nouveau dossier de résultats avec le même corpus et les mêmes outils, en terminant les arguments par `2`. Le résultat `mesures.tsv` indique l’estimation vidéo initiale, les bornes, le centre, les octets audio, la taille et la qualité vérifiées quand disponibles, le verdict et les durées. Le banc compte à part les refus de publication, les plages indisponibles et les prévisions de gain sur les cas refusés. Les métriques d’erreur et de couverture utilisent les sources publiées dont la grandeur comparée est disponible.

La marge de la vidéo est fixée à 22 %. Lors de la calibration, les extraits encodés séparément ont surestimé plusieurs sources partiellement échantillonnées. Le facteur 0,92 corrige la projection de la portion vidéo dans ces cas. Les calculs incluent un en-tête vidéo MKV de 640 octets et, dans le banc AAC, 128 octets fixes et une marge de 2 % pour la piste. Le facteur et la marge ont été fixés avant l’exécution sur la réserve. Le rejeu de reproductibilité a fixé les palettes des huit clips à dégradé et a exercé ces huit sources à nouveau avec le modèle gelé. Les 52 autres sources de calibration et de réserve ont conservé leurs empreintes. Une génération indépendante confirme les empreintes des huit sources corrigées et des huit cas limites.

## Résultats mesurés

Debian 13 x64, AMD EPYC 9V74, Temurin 25.0.5.1+2 et outils du DEB #33, FFmpeg et ffprobe 8.1.4. Deux travailleurs parcourent chaque jeu. Les sources réservées comprennent des durées de 1,44 à 13,9 secondes, des cadences de 10 à 25 images par seconde et des résolutions de 128 × 96 jusqu’à 1 280 × 720. Les scènes synthétiques comprennent des mouvements continus, des graphismes fins, du grain, des variations de contraste et des coupes.

| Jeu et famille | Publications / sources | Erreur vidéo seule médiane / P90 | Erreur du centre médiane / P90 | Couverture | Largeur médiane | Biais médian |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Calibration, muette | 10/12 | 2,735 % / 45,553 % | 5,211 % / 23,338 % | 10/10 | 44,008 % | 0,000 % |
| Réserve, muette | 18/18 | 0,117 % / 12,123 % | 0,425 % / 8,355 % | 18/18 | 44,002 % | 0,000 % |
| Calibration, AAC candidat | 1/12 | 85,372 % / 85,372 % | 2,034 % / 2,034 % | 1/1 | 8,828 % | +2,034 % |
| Réserve, AAC candidat | 2/18 | 76,419 % / 78,910 % | 0,796 % / 1,363 % | 2/2 | 12,228 % | −0,796 % |

Sur la réserve muette, l’erreur absolue maximale du centre atteint 9,079 %. Les 18 conversions publient au-dessus de la cible VMAF. Les compteurs d’abstention, de refus et de faux gain de taille sont à zéro sur cette réserve. La médiane de l’erreur augmente légèrement et le P90 baisse. Le jeu comprend notamment des publications à 320 × 180, 640 × 360 et 1 280 × 720. Les mesures caractérisent ce corpus synthétique, avec une part importante de petites images et de clips courts.

La réserve AAC fournit deux publications de 151 243 et 191 110 octets. Les seize refus butent sur la durée du premier paquet du candidat MKV. Quinze avaient une plage expérimentale qui prévoyait un gain de taille, et le seizième reste sous la cible sur extraits. Deux tailles admissibles laissent la famille en dessous du minimum de douze. Les mesures de deux cas restent exploratoires et la copie AAC LC stéréo reste indisponible pour la taille dans le produit.

Une série complémentaire exerce à 32, 44,1 et 48 kHz les MKV, MP4 et remuxages depuis ADTS, y compris avec décalage. Sur quinze couples stéréo soumis au vérificateur courant, douze préservent les échantillons PCM décodés et la chronologie relative à la vidéo à 0,499 ms près. Les trois MP4 natifs montrent 1 024 échantillons supplémentaires par canal après copie. Ces observations motivent la qualification séparée de la chronologie et de l’amorçage AAC.

Le banc de cas limites conserve un clip déjà compact de 7 245 octets. La plage annoncée est de 30 785 à 48 152 octets et le candidat de 40 833 octets est refusé pour absence de gain. Un cas PCM de 256 000 octets audio reste hors périmètre et la conversion normale peut publier la vidéo avec cette piste. Un MP4 AAC avec amorçage est refusé au contrôle des pistes. Un test d’intégration obtient une plage, puis exerce le refus d’un candidat de 3 435 octets à 0 point VMAF intégral sur les 100 images. Les originaux et la destination occupée gardent leurs empreintes.

Pour mesurer le surcoût, exécuter `MeasureMkvAnalysisTime <source> COPY` avec le JAR du DEB #33 puis les classes courantes sur le classpath suivi de `target/benchmark-tools`, et le même `slimdeo.media.dir`. L’outil chauffe une analyse avant la mesure et vérifie que le CRF, le score sur extraits et l’extrapolation vidéo restent identiques. Les cinq paires alternent l’ordre des versions sur les scènes muettes `02-miroir`, `06-ombre`, `08-cellules`, `10-fondu-grain` et `11-coupe-calibration`.

La médiane d’analyse passe de 259,734 ms [170,900–568,046] à 260,372 ms [159,716–612,330]. L’écart médian apparié est de +0,638 ms [−112,778 à +44,284], sous la dispersion des essais. Le CRF, le VMAF sur extraits et la référence vidéo seule concordent pour les cinq paires.

## Clavier et volume

Le parcours JavaFX a été exercé avec Robot sous Xvfb à 760 × 660 dans les douze catalogues, dont le parcours approfondi en français et allemand. Quatre sources produisent un total couvrant une seule ligne. Le détail explique l’indisponibilité AAC et le changement de recette retire les résultats jusqu’à la prochaine analyse explicite. La source remplacée, la destination occupée, l’arrêt du processus d’analyse et le retour du focus ont été exercés.

Avec des résultats injectés, le tableau et son agrégat restent utilisables à 240 et 10 240 lignes. Le défilement, la sélection jusqu’à la dernière ligne et le détail ont été vérifiés en allemand. Sur un essai exploratoire d’installation des cellules et de calcul du total, les durées observées sont de 79,2 à 55,9 ms à 240 lignes et de 278,4 à 448,4 ms à 10 240 lignes entre la version initiale et celle du lot. Cette mesure couvre le rendu des résultats injectés avant la prochaine passe de mise en page. Elle demande des répétitions pour isoler un écart de performance.
