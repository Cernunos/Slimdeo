# Banc local de l’analyse bornée

## Protocole reproductible

- Utiliser un worktree de référence à `f08fe0a`, après la fusion de la PR #48, et les classes compilées du candidat. Le corpus réservé de 180, 600 et 1 800 s est généré séparément des mires de mise au point. Le fichier volumineux doit contenir au moins 1 Gio de paquets vidéo H.264, contrôlé indépendamment de la taille du conteneur et des blocs alloués.
- Exécuter le banc sous Linux avec Python 3, Java 25 et le même couple FFmpeg/ffprobe du DEB #40 dans son dossier d’installation complet. Le banc relève la version et l’empreinte des deux exécutables. Chaque fichier conserve son mode audio défini dans le manifeste et une cible VMAF de 95.
- Le programme Java prépare le plan de lot et appelle réellement `AnalyzeAv1Batch.analyze`. Chaque révision dispose d’une JVM réutilisée et fait un passage de chauffe par source. Les trois paires mesurées alternent référence–candidat, candidat–référence, référence–candidat. Une seule analyse tourne à la fois sur le banc. Le temps global inclut l’identification des outils et les vérifications de la ligne. Les délais et maxima temporaires des étapes de validation et d’échantillonnage proviennent de `StageCost`. Les maxima sont les tailles logiques observées dans le staging.
- Un passage distinct par révision et source active JFR et un wrapper autour des mêmes exécutables natifs. JFR additionne les lectures du fichier source, par chemin canonique. Pour chaque commande native qui ouvre cette source seule, le wrapper additionne les octets et recherches de position AVIO émis par FFmpeg/ffprobe en mode verbose. Ce compteur mesure les lectures logiques du conteneur par le processus, avec les relectures, indépendamment du cache disque. Le journal garde les compteurs par commande. Le banc échoue si un compteur AVIO manque ou est ambigu sur l’une de ces commandes.
- Le nombre d’images FFmpeg provient du total de décodage vidéo du flux d’entrée et inclut le décodage effectué en remontant au GOP. Le nombre d’images ffprobe correspond aux éléments vidéo rapportés par le décodage explicite. Les valeurs peuvent varier légèrement selon la prélecture des décodeurs multithreads. Les passages instrumentés servent aux mesures de volume et de couverture. Les chronos du comparatif proviennent des passages sans instrumentation.

Compiler les deux worktrees, générer et vérifier le corpus réservé puis lancer le banc.

```bash
git worktree add ../slimdeo-reference f08fe0a
(cd ../slimdeo-reference && ./mvnw --batch-mode -DskipTests compile)
./mvnw --batch-mode -DskipTests compile
python3 tools/generate_bounded_analysis_corpus.py corpus-long --group reserve
python3 tools/measure_bounded_analysis.py corpus-long/reserve.tsv mesures-longues \
  --java "$JAVA_HOME/bin/java" --main ../slimdeo-reference/target/classes \
  --candidate target/classes --media "$SLIMDEO_MEDIA"
```

Le dossier de résultats contient le tableau consolidé `results.tsv`, les temps appariés `paired.tsv`, les compteurs `io.tsv` et leurs relevés natifs `native.jsonl` par source. Le rapport JFR permet de contrôler le compte de la JVM. Le harnais d’instrumentation est réservé au banc et le paquet Slimdeo exécute directement ses outils.

## Corpus réservé

Les mires réservées ont été générées avec FFmpeg 7.1.6 et libx264. Les analyses ont utilisé le couple FFmpeg/ffprobe 8.1.4 du DEB #40 et Temurin 25.0.5.1+2 sous Linux x86-64, avec neuf processeurs logiques visibles. Le banc de génération vérifie le nombre d’images, le contenu vidéo et l’allocation non creuse du fichier de 30 min.

| Échantillon | Paramètres | Images vidéo | Taille du fichier | Paquets vidéo |
| --- | --- | ---: | ---: | ---: |
| `r03-muet` | 3 min, 640 × 360, 10 i/s, sans audio | 1 800 | 30 700 825 o | 30 692 129 o |
| `r10-aac` | 10 min, 960 × 540, 15 i/s, copie AAC LC stéréo 48 kHz | 9 000 | 281 669 231 o | 271 600 368 o |
| `r30-muet` | 30 min, 1 280 × 720, 20 i/s, sans audio | 36 000 | 1 365 533 739 o | 1 365 372 208 o |

Avant le banc comparatif, les conversions intégrales de 3 et 10 min ont été désignées comme témoins, avec rejeu obligatoire de toute divergence et du cas 30 min s’il diverge. Le média de 30 min contient 1,272 Gio de paquets H.264. [Inventaire et empreintes des mires](mesures-analyse-bornee-corpus.tsv)

## Résultats

Les paires ont été mesurées après chauffe avec les classes finales du candidat et la garde `avc1`. Les étendues représentent les minimums et maximums des trois passages. Les durées de validation et d’échantillonnage sont les médianes de chaque révision.

| Source | Analyse référence (s) | Analyse candidat (s) | Gain médian | Validation (s) | Échantillonnage (s) |
| --- | ---: | ---: | ---: | ---: | ---: |
| `r03-muet` | 2,018 [1,968–2,758] | 1,721 [1,247–2,062] | 14,73 % | 0,698 → 0,069 | 1,325 → 1,630 |
| `r10-aac` | 10,016 [9,808–10,037] | 2,755 [2,694–2,948] | 72,49 % | 6,899 → 0,049 | 3,055 → 2,688 |
| `r30-muet` | 48,981 [47,803–49,845] | 8,793 [8,431–9,038] | 82,05 % | 39,005 → 0,138 | 9,958 → 8,632 |

Les six analyses appariées de chaque mire atteignent la cible. Le taux d’abstention est de 0/3 pour le précontrôle et la recherche sur extraits. Le CRF et le score mesuré sur extraits sont identiques dans toutes les paires et dans la série instrumentée. La projection de taille du MKV est inchangée sur les deux sources sans audio. Sur le MP4 AAC de 10 min, elle reste indisponible après analyse bornée. La référence annonce une plage de 42 280 307 à 60 994 419 octets après lecture audio intégrale de la source.

| Source | Pic logique en validation (octets) | Pic logique en échantillonnage (octets) | CRF | VMAF sur extraits |
| --- | ---: | ---: | ---: | ---: |
| `r03-muet` | 467 289 → 0 | 2 564 411 → 2 085 476 | 38 | 99,562192 |
| `r10-aac` | 2 339 289 → 0 | 8 066 026 → 5 708 945 | 38 | 95,869879 |
| `r30-muet` | 9 374 671 → 0 | 23 432 066 → 14 057 395 | 32 | 96,655681 |

Le passage instrumenté mesure les processus natifs qui ouvrent directement la source.

| Source | Octets JVM | Octets FFprobe | Octets FFmpeg | Images vidéo ffprobe déclarées | Images vidéo FFmpeg décodées |
| --- | ---: | ---: | ---: | ---: | ---: |
| `r03-muet` | 0 → 860 | 30 897 433 → 25 062 520 | 2 714 744 → 2 714 744 | 1 800 → 128 | 111 → 111 |
| `r10-aac` | 0 → 1 656 | 282 917 927 → 44 472 394 | 280 973 309 → 7 208 449 | 9 000 → 31 | 166 → 164 |
| `r30-muet` | 0 → 860 | 1 366 198 629 → 56 571 580 | 10 388 631 → 10 388 631 | 36 000 → 128 | 216 → 216 |

Les lectures JVM viennent des tables MP4. Les sondes de paquets ajoutées pour borner les recherches d’extraits représentent un coût AVIO visible sur le clip de 3 min. Le volume natif baisse davantage sur les deux sources longues. La baisse sur AAC inclut l’absence de lecture native intégrale liée à la projection. [Relevé des passages et des compteurs](mesures-analyse-bornee-comparatif.tsv)
