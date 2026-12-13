# Qualification de l’estimation d’espace disque

Base `c240c37`, après intégration du cycle de vie de l’aperçu. **Analyser** donne accès à **Espace disque…**. Le rapport affiche le pic estimé, le libre relevé et le nombre de lignes couvertes sur chaque volume observable. Une destination indisponible est dénombrée à part. Le libre est un instantané de l’espace utilisable par le processus. Un pic partiel porte uniquement sur les lignes couvertes.

Ce document décrit la qualification initiale sur clips courts. La [qualification des vidéos SDR longues](qualification-espace-temporaire-videos-longues.md) consigne les profils, les mesures et les limites de l’extension.

## Grandeurs et règles

- L’analyse utilise le répertoire temporaire privé du système. Une observation des références préparées est prise pendant qu’elles existent encore. Elle sert à prévoir le travail qui se déroulera près de la destination lors de la conversion.
- La conversion travaille dans un répertoire privé du volume de destination. Son pic inclut le candidat, les références FFV1, les rapports et les fichiers d’extraits simultanément présents. Le profil de travail peut culminer pendant les extraits ou pendant la vérification intégrale. Le maximum logique échantillonné toutes les 250 ms dans le bilan de conversion peut manquer un fichier bref.
- Dans un lot séquentiel, le besoin additionnel par volume est le maximum des pics par ligne additionnés aux sorties des lignes précédentes sur ce volume. La publication lie le candidat au nom final sans créer une deuxième copie de ses octets. La projection de taille MKV utilisée pour les sorties retenues est plafonnée par le gain strict requis.
- Le groupement utilise l’identité de `FileStore` fournie par le JDK. Deux volumes portant le même nom peuvent être distincts. Deux montages du même support peuvent aussi apparaître séparément dans le rapport. Les mesures d’allocation ont été effectuées sous Linux sur ext4. Les politiques de quotas, de compression et d’allocation d’un autre système peuvent changer l’écart entre octets logiques et blocs occupés.

La projection couvre le MP4 H.264 SDR BT.709 4:2:0 sans audio et le Matroska H.264 du même profil avec copie AAC LC stéréo à 32 kHz. L’enveloppe qualifiée est VMAF 95, 128 à 1 280 pixels de large, 96 à 720 pixels de haut, 10 à 25 images/s, au plus 140 images et une durée de 1,2 à 14 s. Une plage MKV et des observations de préparation sont nécessaires. Les autres cas affichent une prévision indisponible. [Qualification du MKV](qualification-estimation-mkv.md) · [Qualification AAC](qualification-copie-aac.md)

Le modèle prend le maximum de deux enveloppes. Pour l’échantillonnage, il ajoute à l’espace préparé les octets MKV des extraits et une enveloppe de rapport de 500 octets par image d’un extrait de trois secondes plus 4 Kio. Pour la vérification intégrale, il ajoute à la borne haute du MKV 1 000 octets par image et, en AAC, 20 Kio par seconde. Une marge d’allocation de 32 Kio s’ajoute à ce maximum. Ces coefficients ont été gelés après calibration, avant le rejeu de la réserve.

## Reproduction du banc

Exécuter le banc sur Linux, avec Java 25 et les outils qualifiés du paquet. Le générateur des sources synthétiques demande un FFmpeg complet avec libx264. Les répertoires de résultats doivent être neufs.

```bash
./mvnw --batch-mode -DskipTests compile
mkdir -p target/workspace-bench
javac --release 25 -cp target/classes -d target/workspace-bench tools/MeasureWorkspacePeak.java
for split in calibration reserve; do
  python3 tools/generate_mkv_size_corpus.py target/corpus-mkv "$split"
  python3 tools/generate_aac_copy_corpus.py target/corpus-aac "$split" --containers mkv
done
python3 tools/measure_workspace_peak.py target/workspace-calibration calibration \
  --source silence=target/corpus-mkv --source aac-mkv-32000=target/corpus-aac \
  --classpath target/classes:target/workspace-bench --media-dir /chemin/vers/media
python3 tools/measure_workspace_peak.py target/workspace-reserve reserve --qualify \
  --source silence=target/corpus-mkv --source aac-mkv-32000=target/corpus-aac \
  --classpath target/classes:target/workspace-bench --media-dir /chemin/vers/media
```

Le banc vérifie les empreintes des sources et la séparation des corpus. Un observateur indépendant relève, pendant chaque conversion, les tailles logiques et les blocs alloués des fichiers du répertoire de travail. Il compare le relevé d’inode avant et après la publication. Un échantillonnage à 2 ms et le relevé aux frontières réduisent le risque de manquer un pic bref. Les valeurs sont des maxima observés. Le fichier `measurements.tsv` conserve les résultats individuels, les motifs de refus, les délais de l’observateur et les observations avant et après le lien. `qualification.json` résume l’épreuve indépendante.

## Résultats sur calibration et réserve

Ext4 sous Debian 13, Java Temurin 25.0.5.1+2 et outils du DEB final de la PR #35. La calibration comprend 10 publications silencieuses sur 12 sources et 3 publications AAC sur 3 sources. Les médianes de la borne rapportée au pic alloué valent respectivement 1,050 et 1,056. Les 13 pics de calibration sont couverts.

| Famille sur réserve | Sources | Publiables et estimées | Pics alloués couverts | Borne haute / pic alloué, médiane [étendue] |
| --- | ---: | ---: | ---: | ---: |
| MP4 H.264 SDR muet | 18 | 18 | 18/18 | 1,035 [1,005–1,117] |
| Matroska H.264 SDR + AAC LC stéréo 32 kHz en copie | 18 | 15 | 15/15 | 1,037 [1,007–1,337] |

Les trois autres sources AAC sont refusées sous la cible VMAF intégrale. Aucune source publiée de la réserve ne manque d’estimation et aucune borne calculée n’est sous le pic alloué observé. Les 33 mesures concordent aussi avec les contrôles du banc sur le pic logique. Sur le premier calibrant muet, le pic observé atteint 136 980 octets logiques et 163 840 octets alloués alors que la sortie fait 15 186 octets. L’écriture du lien final conserve le même inode et une seule allocation.

Sur les 33 publications réservées, le pic alloué est compris entre 131 072 et 3 317 760 octets pour le MP4 muet et entre 176 128 et 2 142 208 octets pour l’AAC copié. Il survient 32 fois pendant l’échantillonnage et une fois pendant la vérification. La cadence demandée par l’oracle est de 2 ms. Sous charge, le plus grand intervalle observé est de 58,373 ms pour le MP4 muet et de 115,790 ms pour l’AAC. Les mesures de phase et le relevé synchronisé autour du lien complètent ce suivi.

## Séquences par volume

Quatre conversions ont été rejouées en série, dans l’ordre du manifeste et en conservant chaque sortie terminée. Le banc additionne les blocs réellement retenus sur le volume aux pics de travail observés des lignes suivantes. Pour rejouer, utiliser le banc avec `--workers 1` et deux options `--volume` pointant vers des dossiers existants, puis lire `volume-sequence.json`. Le nombre de cas par famille peut être borné à deux avec `--limit 2` pour la répétition de calibration.

| Répartition | Pic alloué observé du lot | Pic prédit du lot | Sorties conservées, blocs alloués |
| --- | ---: | ---: | ---: |
| Deux dossiers sur le même ext4 | 364 544 octets | 382 811 octets | 155 648 octets |
| Premier tmpfs privé | 172 032 octets | 196 198 octets | 45 056 octets |
| Second tmpfs privé | 335 872 octets | 362 354 octets | 110 592 octets |

Les volumes tmpfs de cette séquence font 32 Mio chacun. L’analyse utilise toujours le temporaire système. Sur les lots longs, les blocs réellement retenus peuvent différer de la projection logique des sorties, notamment avec les arrondis par fichier et les métadonnées du volume.

## Coût des nouvelles lectures

Sur 31 mesures après 25 chauffes, la lecture de l’arbre préparé contenant trois références FFV1 et un rapport XML prend 116 µs en médiane [68–224]. La résolution de deux dossiers sur un volume prend 343 µs [247–552]. Cinq paires d’analyses complètes alternées par média ont conservé les mêmes CRF, scores et tailles analysés. Sur la source muette, l’écart apparié médian est de −10 ms [−119–148] et sur l’AAC de −258 ms [−435–27]. Ces deux séries comportent une dispersion des processus natifs qui empêche d’isoler l’effet sur le temps global.

## Destination, annulation et reprise

`tools/qualify_disk_space_linux.sh` crée deux tmpfs de 2 Mio dans un espace de montage privé. Il vérifie la distinction entre eux malgré leur libellé identique, la disponibilité, une redirection et les cas de volume limité. Avec 4 096 octets libres, le moteur échoue pendant la validation, signale un rapport ffprobe invalide et nettoie son temporaire. Avec zéro octet libre, le contrôle préalable signale le manque d’espace. Après libération, la même source de 562 581 octets produit une sortie de 153 754 octets à 98,001246 VMAF intégral sur les 100 images. Les empreintes de l’original et de la destination occupée concordent. Les quatre scénarios d’arrêt brutal du lot ont été rejoués dans le second volume, avec relecture de l’état, épreuve de conflit et contrôle des temporaires.

```bash
tools/qualify_disk_space_linux.sh
./mvnw --batch-mode -Dtest=WorkspaceForecastModelTest,VolumeWorkspaceBudgetTest,EstimateBatchWorkspaceTest,LocalDestinationSpaceTest test
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
```

Le rapport est lié au ticket d’analyse courant. Une édition de recette ou une analyse annulée ou remplacée le rend indisponible. Le rapport n’ouvre ni la source ni les fichiers de destination pour en lire les contenus. Les contrôles d’espace, d’identité, de gain strict et de VMAF intégral s’appliquent séparément lors du lancement.

## Non-régression de l’inventaire

Le même banc des 10 240 fichiers avec le ffprobe 8.1.4 du DEB #35 a effectué cinq ouvertures après chauffe. Pour chacune, un parcours, 192 sondes, trois empreintes et 46 167 octets vérifiés. Les compteurs des 35 éditions et de la lecture initiale des définitions sont à zéro pour les parcours, sondes et octets d’empreinte. Les mesures JFR concordent.

| Étape | Médiane [étendue], en ms |
| --- | ---: |
| Démarrage | 0,695 [0,501–1,737] |
| Ouverture | 2 723,328 [1 783,918–2 935,599] |
| Recalcul | 10,090 [5,182–28,514] |
| Annulation du parcours | 1,543 [1,140–2,225] |
| Arrêt de la sonde | 2,594 [1,155–3,203] |

Le scénario partiel conserve 270 lignes, 256 sondes et une seule empreinte sur 15 389 octets. Le banc tourne avec des essais concurrents sur l’hôte. [Commandes et corpus](qualification-sorties-verifiees.md#banc-de-10-240-fichiers)
