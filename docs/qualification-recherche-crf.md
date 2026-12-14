# Qualification de la recherche de réglage AV1

## Décision

La recherche adaptative bornée est le premier candidat à qualifier sur une réserve indépendante. L’indice issu de l’historique est le second, avec le même parcours et un départ adapté aux observations disponibles. La recherche descendante reste active dans Slimdeo. Sur les vidéos testées, les deux variantes adaptatives conservent les mêmes sorties, mais trois inversions de score entre CRF voisins montrent que l’hypothèse de monotonie n’est pas garantie. Un mauvais ordre d’essais peut augmenter la taille publiée ou écarter un CRF admissible.

L’encodage direct au CRF conseillé par l’historique est écarté. À 95 points sur le corpus Pixel, il perd une sortie et accroît de **4,24 Mo** la taille d’une autre, alors qu’elle respecte toujours la cible. Une politique de choix automatique doit préserver la valeur du résultat en octets et la capacité de traiter les fichiers, en plus de respecter les contrôles de publication.

## Qualifier une vidéothèque, de l’inventaire au bilan

La qualification doit couvrir les usages qui coexistent dans une même vidéothèque. Les séries Olympus 5060, Sony A7, A7 III et A7 V, Pixel 6 et Pixel 10 Pro XL constituent des familles de collecte. Les profils de conversion se déduisent ensuite des vidéos observées. Un même appareil peut produire plusieurs codecs, profondeurs, cadences, rendus et compositions de pistes. Des appareils différents peuvent produire un même profil compatible. Les noms d’appareils aident à couvrir le corpus et à repérer les effets de provenance.

| Étape | Mesure ou décision |
| --- | --- |
| Inventorier | Relever le conteneur, le codec, les dimensions affichées, la cadence et la chronologie, la couleur, les pistes attendues, la durée et les octets. Distinguer une source reconnue et convertible, une recette à qualifier et un fichier illisible. |
| Construire les cohortes | Recueillir par profil des séquences courtes et longues, fixes et en mouvement. Grouper les doublons, les prises voisines et leurs copies. Utiliser les groupes anciens pour calibrer et des groupes distincts plus récents pour valider. Exercer aussi les profils sans historique et ceux dont les outils ont changé. |
| Traiter | Mesurer l’inspection, la préparation, la recherche, les essais entiers, la vérification et les temporaires. Relever les sources dont le coût ou le refus intervient avant la recherche de CRF et les rouvrir dans leur parcours propre. |
| Vérifier et restituer | Comparer les résultats par profil et pour la vidéothèque entière. Conserver les motifs de refus, les sorties admises, les scores intégraux, les Mo et pourcentages gagnés, les durées et la couverture de chaque mesure. |
| Apprendre localement | Alimenter l’indice avec des essais comparables enregistrés avant la date d’évaluation. Tester le gain et la couverture des conseils. Une source récemment traitée et restée exacte relève d’un problème différent de celui d’une nouvelle source au profil comparable. |

On peut constituer les cohortes sur le poste, avec les fichiers originaux en lecture seule. Les agrégats, verdicts et mesures techniques suffisent à la synthèse partagée. Les journaux, manifestes privés, chemins et empreintes des sources restent sur le poste. Une qualification par appareil précède toute conclusion sur sa couverture. Les mesures de la première campagne portent sur les fichiers synthétiques et les six clips Pixel décrits ci-dessous. [Modes des appareils et constitution du corpus](qualification-videotheque-multiappareils.md)

## Conception dans le domaine de la conversion

La demande fixe la cible perceptuelle et la recette. Une stratégie de recherche propose des CRF dans la grille de cette recette, avec les mesures sur extraits déjà disponibles. Un indice historique indique éventuellement le point de départ. Le candidat intégral produit à son tour une preuve spécifique à la source, au réglage et au fichier encodé. Le verdict appartient à `PublicationPolicy`, qui exige les contrôles média, la couverture intégrale, le VMAF cible, la preuve de chrominance et une taille inférieure à l’original.

| Responsabilité | Placement |
| --- | --- |
| Règle de choix du prochain réglage, limites de recherche et repli | Domaine de la conversion. Règle déterministe à partir de la recette, du seuil, des scores et d’un indice éventuel. Tester sur des courbes monotones, irrégulières et sans réglage satisfaisant. |
| Exécution des essais et suivi de leur coût | `Av1SettingSearch` dans l’application. Réutiliser les références d’extraits et le journal d’essais existants. `ConvertAv1` garde l’orchestration de l’encodage intégral, des vérifications et de la publication. |
| Indice issu de conversions antérieures | Lecture applicative des observations du journal d’`AttemptHistory`. Ses regroupements actuels incluent le CRF et servent au bilan par réglage. L’indice devra associer les observations intégrales admissibles à un contexte de compatibilité indépendant du CRF. Les réglages jamais essayés restent inconnus. |
| Extraits, encodeur et mesures | Adaptateurs FFmpeg derrière les contrats existants. Ces adaptateurs exécutent la recette et remontent les preuves. |
| Restitution | Bilan et rapport anonymisé lisent les coûts d’étape et les essais existants. Le temps cumulé est une mesure après traitement. Une estimation avant traitement exige sa propre qualification. |

Pour un essai d’intégration de l’indice, qualifier la compatibilité des observations avec la recette, la cible, la version des outils et du modèle, le codec source, le rendu et l’audio. Retenir des preuves intégrales avec contrôle de la chrominance. Fixer la fenêtre d’observation avant le premier essai d’un lot comparatif, en utilisant la date d’enregistrement des essais du journal. Les dates de capture servent à constituer les cohortes. Écarter la même empreinte et les sources apparentées de la validation, privilégier les captures distinctes, puis s’abstenir si les données compatibles sont insuffisantes. Le journal reste local. La variante historique du banc teste une correspondance plus simple dans un environnement commun. Une fonction de cache exact pour la même source relève d’un essai distinct, avec sa propre clé versionnée.

## Protocole

Le banc utilise les adaptateurs Slimdeo pour préparer les références, encoder les extraits, encoder chaque candidat entier et le vérifier. Avec FFmpeg `n8.1.4-18-g22b33bc196-20261210`, il a mesuré **119 candidats intégraux** sous Linux. Treize vidéos synthétiques H.264 de 4 à 13 s servent à la calibration (6) et à l’évaluation (7). Six clips Pixel H.264 ou HEVC de 1 à 4 s servent à une évaluation rétrospective. Pour un clip Pixel, le groupe du même jour de capture est exclu des observations qui le conseillent. Cette séparation par groupe fournit une première comparaison et peut utiliser un groupe plus récent que le clip évalué.

Les quatre stratégies rejouent les courbes aux cibles 95, 97 et 99. Chaque stratégie rejoue seulement les vérifications intégrales qu’elle aurait demandées, avec le repli actuel sur qualité ou chrominance insuffisante. Le mode **direct** saute la recherche sur extraits lorsqu’un indice est disponible. L’indice prend la médiane basse d’au plus cinq CRF admissibles comparables, avec au moins deux groupes distincts et une préférence pour un débit source proche en bits par pixel et par image. Sans indice, les deux variantes historiques commencent comme la recherche adaptative. Quatre clips Pixel sur six disposaient d’un indice en rétrospectif.

Le temps rejoué additionne l’inspection, la préparation des extraits, les essais sur extraits, les encodages intégraux et leurs vérifications effectivement utilisés. Les mesures de la grille sont réutilisées entre les stratégies. Elles peuvent refléter le cache et l’activité de deux travailleurs Pixel. Les chiffres indiquent l’ordre de grandeur sur ce banc court. Mesurer le temps de bout en bout avec des exécutions répétées reste nécessaire avant de promettre un gain utilisateur.

## Résultats

Les deux variantes adaptatives reproduisent les verdicts et les tailles de la recherche descendante sur **les 13 sources réservées aux trois cibles**. Le gain en taille ci-dessous se calcule sur les originaux des sorties admissibles. Le nombre de sorties et les octets économisés permettent de comparer aussi les populations qui diffèrent.

| Corpus et cible | Sorties admissibles, référence | Gain cumulé, référence | Temps descendant | Temps adaptatif | Temps adaptatif avec historique |
| --- | ---: | ---: | ---: | ---: | ---: |
| Synthétique, 95 | 7/7 | 64,47 % | 26,70 s | 24,41 s | 24,41 s |
| Synthétique, 97 | 6/7 | 57,56 % | 29,56 s | 27,27 s | 27,27 s |
| Synthétique, 99 | 5/7 | 24,62 % | 35,89 s | 33,75 s | 31,25 s |
| Pixel, 95 | 6/6 | 58,18 % | 150,94 s | 137,63 s | 134,32 s |
| Pixel, 97 | 5/6 | 61,90 % | 171,70 s | 143,53 s | 138,38 s |
| Pixel, 99 | 5/6 | 49,16 % | 191,35 s | 153,01 s | 146,34 s |

À 95 sur Pixel, descendre tous les CRF utilise **31** essais sur extraits et **6** candidats intégraux. Les deux parcours adaptatifs passent à **24** essais sur extraits, avec les six mêmes candidats intégraux et **21,00 Mo** économisés. Le mode direct utilise **8** essais sur extraits et **10** candidats intégraux. Il économise **14,43 Mo**, publie **5/6** et rejoue en **84,64 s**. À 97, il conserve **5/6**, avec **10,11 Mo** économisés contre **16,44 Mo**. À 99, il publie **4/6** et économise **6,23 Mo** contre **13,06 Mo**.

En limitant l’historique aux groupes de capture strictement antérieurs dans ce corpus, **1 clip Pixel sur 6** disposait d’un indice. L’indice change le temps adaptatif rejoué de −0,49 s à 95, +0,44 s à 97 et −0,83 s à 99 pour le lot. Les verdicts et les octets sont identiques. Ce premier essai chronologique n’établit pas de gain marginal utile de l’historique sur ces six clips. Deux autres MP4 H.264 portrait de provenance non établie ont donné les mêmes verdicts et tailles avec la recherche descendante et la recherche adaptative. À 95, les deux ont publié et économisé **8,88 Mo** cumulés.

Sur les trois Pixel HEVC paysage de 20,77 à 79,47 s, une mesure séparée de la préparation et des extraits à 95 points donne **349,61 s** pour le parcours descendant et **228,94 s** pour le parcours adaptatif, soit **−34,5 %** pour cette étape. Les essais passent de 19 à 12 et les réglages sélectionnés restent 32, 32 et 26. Les conversions intégrales de référence à ces réglages avaient déjà publié les trois sorties. La durée intégrale de la variante adaptative reste à mesurer. Aucune capture paysage compatible d’un groupe antérieur n’est disponible dans ces données pour initialiser la recherche.

Un essai distinct a comparé un extrait central de trois secondes à trois extraits d’une seconde sur deux clips synthétiques. Répartir les extraits évite de tester intégralement un CRF trop haut sur un clip dont les scènes extérieures sont complexes. Sur l’autre, cette répartition écarte un CRF dont le VMAF intégral atteint **96,25**, et conduit à **637 049** octets au lieu de **299 242**. Les mêmes trois secondes d’analyse apportent des signaux différents selon le contenu. Le plan d’extraits actuel reste la référence.

## Réserve avant intégration

Rejouer les deux candidats adaptatifs de bout en bout aux trois cibles, sur des sources plus longues, à scènes hétérogènes, et sur les principaux profils qualifiés, dont les recettes 4:2:2. Utiliser uniquement des observations antérieures au clip pour le scénario historique, sur Windows et Ubuntu. Comparer les résultats par paire à la référence, avec les mêmes outils et paramètres. Documenter les tailles, les changements de verdict, les tentatives intégrales, les durées médiane et haute, les replis et l’effet du démarrage sans historique. Travailler d’abord sans écriture de sortie pour les comparaisons de stratégie, puis exercer la publication et la reprise avec des candidats intégraux sur des fichiers de recette.

La recherche interpolée d’`ab-av1` fournit une autre stratégie à comparer sur une grille. Le filtre `libvmaf` documente le sous-échantillonnage des images, utilisable pour une estimation après qualification. L’optimisation par plans de Netflix illustre l’intérêt d’observer des segments qui diffèrent en complexité. [ab-av1](https://github.com/alexheretic/ab-av1#command-crf-search) · [FFmpeg `libvmaf`](https://ffmpeg.org/ffmpeg-filters.html#libvmaf) · [Netflix Dynamic Optimizer](https://netflixtechblog.com/dynamic-optimizer-a-perceptual-video-encoding-optimization-framework-e19f1e3a277f)

Le [banc de reproduction](../tools/crf-search-benchmark/README.md) génère le corpus synthétique et accepte des originaux supplémentaires via un inventaire local.
