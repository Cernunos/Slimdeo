# Qualifier la fidélité des passages courts

## Protocole fixé avant la validation

Le banc utilise des vidéos SDR synthétiques indépendantes entre les deux séries. L’annotation est la transformation réellement appliquée au candidat et son intervalle, en images à 25 images/s. Une vidéo dont le flou ou les paliers appartiennent déjà à la référence est un témoin. Tous les candidats du corpus sont encodés en AV1. Les témoins utilisent le même encodage que les variantes dégradées.

Le jeu de réglage vérifie le protocole. Les seuils ci-dessous sont fixés avant l’exécution du jeu réservé et restent les mêmes dans les deux séries. Chaque seuil indique un signal à examiner.

| Mesure | Signal étudié |
| --- | --- |
| Moyenne | Sous 97 |
| 5e centile | Sous 90 |
| Moyenne de la fenêtre la plus faible d’une seconde | Sous 75 |
| Durée sous 70 | Au moins 0,20 s d’images consécutives |
| Règle expérimentale | Fenêtre sous 75 ou durée consécutive d’au moins 0,20 s sous 70 |

Le banc calcule également le **temps cumulé** sous 70, qui additionne toutes les images concernées. Le critère de durée utilise la **plus longue séquence consécutive**. La fenêtre s’aligne sur les images et couvre la durée disponible pour un clip de moins d’une seconde. Un signal est localisé si sa fenêtre ou sa séquence retenue chevauche l’annotation.

Pour envisager un nouveau motif de refus, la règle expérimentale doit détecter au moins 90 % des défauts annotés avec une localisation correcte et produire zéro alerte sur les témoins dans le jeu réservé. Elle doit aussi passer une validation A/B indépendante sur des vidéos SDR réelles et maintenir le surcoût des mesures supplémentaires sous 10 % du temps de mesure intégrale. Le présent corpus vérifie la faisabilité et cherche des contre-exemples à partir des annotations de synthèse. La validation perceptuelle à l’aveugle est une étape distincte.

## Reproduire le banc

Sous Linux, exécuter avec le FFmpeg épinglé par [l’action de CI](../.github/actions/qualified-ffmpeg/action.yml). Le répertoire de résultats doit être nouveau. Les sources générées, candidats, journaux XML et résultats JSON y sont conservés.

~~~bash
python3 tools/qualify_short_passages.py --ffmpeg ffmpeg --partition calibration /tmp/slimdeo-11c-calibration
python3 tools/qualify_short_passages.py --ffmpeg ffmpeg --partition validation --compare-v1 --long-performance /tmp/slimdeo-11c-validation
~~~

Le fichier `results.json` consigne les cas, profils, annotations, scores, fenêtres en images, temps de mesure, tailles et empreintes des sources et des candidats. L’option `--compare-v1` compare le modèle 1080p 3H à VMAF v0 sur des entrées en 4:2:0 10 bits à 1920 × 1080. Les deux modèles reçoivent les mêmes images. Le résultat indique si FFmpeg fournit le modèle attendu. Le contrôle 4K et le contrôle de trente secondes activé par `--long-performance` servent uniquement à mesurer le coût.

## Vérification des outils

Le FFmpeg qualifié pour la CI est `n8.1.4-18-g22b33bc196-20261210` sous Linux. Il rapporte libvmaf `cf677ba` dans le journal XML. Sur huit images identiques à 1920 × 1080 en 4:2:0 10 bits, le modèle expérimental `vmaf_v1.0.16_3d0h` renvoie une moyenne de 100,000000. Cet essai suit les conditions de résolution et de précision recommandées pour ce modèle. [Modèles VMAF v1 de Netflix](https://github.com/Netflix/vmaf/blob/master/resource/doc/models_v1.md)

Le binaire privé FFmpeg 8.1.4 de la bêta Ubuntu rapporte libvmaf 3.0.0 avec le modèle v0. Avec l’essai de compatibilité identique, la demande du modèle v1 échoue au chargement du modèle. La comparaison v1 dépend donc du binaire de CI. La distribution conserve son modèle qualifié.

## Jeu de réglage

Les quatre défauts sur quatre sont repérés et localisés par la règle locale. Les quatre témoins restent sans alerte. La moyenne, le 5e centile et la fenêtre détectent également les quatre défauts avec leurs seuils expérimentaux. La durée seule manque les paliers de fin du clip à 480 × 270. Leur fenêtre atteint 72,04. Toutes les images restent au-dessus de 70.

## Jeu réservé

Les dix références sont générées à partir de mires animées, de fractales, de dégradés, de textures, d’une coupe franche et de bruit à graines déterministes. Le script fixe les paramètres de chaque mire, distincts de ceux du jeu de réglage. Le flou et les paliers ajoutés touchent la luminance. La saccade est obtenue en répétant temporairement une image précédente dans le candidat. Les deux vidéos annotées avec un défaut dans la référence conservent ce défaut dans le candidat et servent de témoins. Le signal attendu est **oui** pour les transformations ajoutées et **non** pour les quatre témoins.

| Cas | Format SDR natif | Annotation | Moyenne | P5 | Pire fenêtre et début | Sous 70, cumulé / consécutif | Signal local |
| --- | --- | --- | ---: | ---: | --- | --- | --- |
| `blur-first` | 960 × 540 · 4:2:0 8 bits | Flou · 0,00–0,60 s | 93,86 | 0,00 | 39,71 · 0,00 s | 0,60 / 0,60 s | Oui |
| `blur-middle` | 352 × 288 · 4:2:2 10 bits | Flou · 4,00–5,00 s | 89,85 | 0,00 | 0,00 · 4,00 s | 1,00 / 1,00 s | Oui |
| `freeze-last` | 640 × 360 · 4:2:0 8 bits | Saccade · 7,40–8,00 s | 90,74 | 0,00 | 41,96 · 7,00 s | 0,60 / 0,60 s | Oui |
| `bands-middle` | 1920 × 1080 · 4:2:0 10 bits | Paliers · 2,00–3,00 s | 99,21 | 94,18 | 95,40 · 2,00 s | 0,00 / 0,00 s | Non |
| `blur-very-short` | 384 × 216 · 4:2:0 10 bits | Flou · 0,08–0,40 s | 19,16 | 0,00 | 19,16 · 0,00 s | 0,32 / 0,32 s | Oui |
| `freeze-brief` | 520 × 292 · 4:2:0 8 bits | Saccade · 2,96–3,36 s | 93,32 | 11,39 | 62,86 · 2,36 s | 0,40 / 0,40 s | Oui |
| `fine-grain` | 640 × 360 · 4:2:0 8 bits | Témoin · bruit sur la source | 99,57 | 98,48 | 98,79 · 0,00 s | 0,00 / 0,00 s | Non |
| `source-gradient-with-bands` | 1920 × 1080 · 4:2:0 10 bits | Témoin · paliers sur la source | 99,97 | 100,00 | 99,90 · 0,00 s | 0,00 / 0,00 s | Non |
| `shape-cut` | 1280 × 720 · 4:2:0 8 bits | Témoin · coupe franche | 98,36 | 97,36 | 97,54 · 4,80 s | 0,00 / 0,00 s | Non |
| `source-soft-focus` | 640 × 360 · 4:2:2 10 bits | Témoin · flou sur la source | 98,50 | 97,59 | 97,91 · 0,68 s | 0,00 / 0,00 s | Non |

| Mesure étudiée | Défauts manqués, sur six | Alertes injustifiées, sur quatre témoins |
| --- | ---: | ---: |
| Moyenne seule | 1 | 0 |
| P5 seul | 1 | 0 |
| Pire fenêtre seule | 1 | 0 |
| Durée seule | 1 | 0 |
| Règle locale combinée | 1 | 0 |

La règle locale signale et localise cinq défauts sur six, soit 83,3 %. Les paliers de `bands-middle` échappent à chaque seuil v0. La pire fenêtre donne leur horodatage, avec un score de 95,40. Le résultat garde sa valeur diagnostique et le seuil fixé de 90 % pour une nouvelle décision de refus reste hors d’atteinte. La politique de publication conserve les contrôles existants. Un corpus réel avec jugements indépendants est encore nécessaire pour estimer le taux de refus injustifiés.

## Comparaison v0 et v1

Sur trois cas réservés, les deux modèles mesurent les mêmes entrées à 1080p en 4:2:0 10 bits. Les scores sont présentés sous la forme moyenne / P5 / pire fenêtre.

| Cas | VMAF v0.6.1 | VMAF v1.0.16 3H | Mesure v0 / v1 |
| --- | --- | --- | --- |
| `freeze-last` | 87,29 / 0,00 / 38,39 | 86,20 / 0,00 / 36,33 | 6,512 / 3,289 s |
| `bands-middle` | 99,21 / 94,18 / 95,40 | 95,35 / 71,96 / 72,13 | 4,830 / 3,894 s |
| `source-gradient-with-bands` | 99,97 / 100,00 / 99,90 | 100,00 / 100,00 / 100,00 | 3,077 / 2,298 s |

La fenêtre v1 des paliers ajoutés commence à 2,00 s et franchit le seuil expérimental. Les 0,16 s sous 70 ne suffisent toujours pas au critère de durée. Le témoin avec des paliers dans sa propre source reste sans alerte avec les deux modèles. Ces trois essais constituent un contrôle de disponibilité et un premier résultat sur les paliers. Chaque paire a été mesurée une fois, v0 en premier. Les temps dépendent de cet ordre et du banc partagé.

## Coût mesuré

Les essais ont tourné sous Debian 13 sur un hôte AMD EPYC 9V74, avec neuf processeurs logiques accessibles. FFmpeg utilise au plus deux threads VMAF. Chaque mesure ci-dessous est un passage chronométré. Le temps FFmpeg comprend la lecture, le décodage, la comparaison et l’écriture du journal. La colonne Python comprend **toute** la lecture du XML et le calcul des statistiques, y compris les deux durées. Ce rapport donne une borne de coût pour un traitement séparé du journal de la mesure. L’application continue d’utiliser son lecteur Java lors de la conversion.

| Cas | Format SDR natif | Durée vidéo | Mesure FFmpeg v0 | XML et statistiques | Rapport au temps FFmpeg |
| --- | --- | ---: | ---: | ---: | ---: |
| `blur-very-short` | 384 × 216 · 4:2:0 10 bits | 0,40 s | 0,064 s | 0,380 ms | 0,593 % |
| `bands-middle` | 1920 × 1080 · 4:2:0 10 bits | 6 s | 4,685 s | 1,968 ms | 0,042 % |
| `uhd-detail` | 3840 × 2160 · 4:2:2 10 bits | 1 s | 6,264 s | 0,957 ms | 0,015 % |
| `hd-long` | 1280 × 720 · 4:2:0 8 bits | 30 s | 7,089 s | 9,067 ms | 0,128 % |

Sur les douze cas réservés et de coût, le rapport maximal reste sous 0,61 %. Les vingt références des deux séries et des cas de coût gardent leur empreinte SHA-256. Les candidats AV1 sont tous plus petits que les références FFV1 produites par le banc. Ce gain décrit ces mesures de synthèse.
