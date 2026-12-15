# Qualifier la recherche de CRF de bout en bout

## Protocole fixé avant les mesures

La référence descendante teste chaque CRF de la recette en partant du plus élevé. Le candidat reproduit la dichotomie du banc de grille. Il part aussi du CRF le plus élevé, puis réduit l’intervalle d’essai selon que le score sur extraits atteint la cible. Les deux parcours partagent les mêmes extraits, l’encodeur, l’audio et la vérification intégrale. Le candidat est compilé dans un répertoire du banc. Le produit livré continue d’utiliser la référence pendant l’expérience.

| Éléments fixés | Protocole |
| --- | --- |
| Cibles | VMAF 95, 97 et 99, audio automatique, rendu d’origine |
| Réserve publique | Familles synthétiques indépendantes H.264, HEVC SDR 4:2:0 et FFV1 4:2:2 10 bits. Séquences courtes, longues et à changements de scène. |
| Réserve de vidéothèque | Clips courts, prises portrait et paysage, MP4 déjà compact, Motion Photo et une prise longue. Dates et proximité de capture séparent les groupes. Les variantes d’une source restent dans un même groupe. La réserve et la calibration sont disjointes. |
| Sessions | Un seul parcours mesuré à la fois sur un hôte. Deux répétitions par source et cible sur le corpus principal, avec ordre A–B puis B–A ou inverse. État de lot et destinations neufs à chaque parcours. Décrire toute réserve complémentaire à couverture réduite. |
| Périmètre du temps | De la planification à la sauvegarde du rapport de lot. Les coûts par étape, le pic temporaire observé, les essais d’extraits et les candidats intégraux proviennent du parcours applicatif. Les temps d’ensemble distinguent la préparation et la vérification. |
| Comparaison par source | Verdict, CRF, octets candidats et publiés, VMAF intégral, couverture du contrôle sur images, preuve chromatique et conservation de l’original. Rapporter séparément les sources refusées avant la recherche et les changements de verdict. |
| Métriques de groupe | Temps absolus, médiane des écarts appariés par source, temps cumulé, tailles de sortie et économies cumulées. Le P90 reste descriptif et suppose au moins dix observations, avec l’effectif et le nombre de sources distinctes. Les résultats entre hôtes sont comparés au regard de leur propre référence. |

Une stratégie mérite un essai d’activation sur un profil si la réduction médiane du temps total atteint 5 % sur chaque hôte qualifié, avec un gain visible sur les deux ordres, sans sortie admissible perdue, sans hausse des octets publiés et avec les mêmes preuves intégrales. Les 5 % sont un seuil de décision du banc pour écarter les écarts faibles sur des hôtes partagés. La taille et la composition des réserves bornent la portée d’une conclusion par profil. L’utilisation d’un historique antérieur et l’activation d’un encodeur matériel relèvent d’expériences séparées.

## Conception et risques vérifiés

Le banc ouvre le lot via la planification et le stockage de l’application. Il utilise le journal d’encodage pour compter les essais et l’export anonymisé pour les mesures et motifs. Deux classpaths placent les stratégies dans l’environnement de test. L’expérimentation change l’ordre des essais à un seul endroit dans une copie compilée d’`Av1SettingSearch`. L’exécution native, les contrôles de publication et la reprise relèvent des mêmes implémentations.

Sur la grille `38, 32, 26, 20, 14`, les scores d’extraits `94, 96, 94, 96, 96` à la cible 95 sélectionnent CRF 32 en descente, après deux essais. La dichotomie passe directement de CRF 38 à 26, puis sélectionne 20 au troisième essai. Aucun des scores échantillonnés ne révèle le premier franchissement. Un contrôle intégral valide la qualité du fichier choisi. Il peut aussi constater qu’une sortie plus lourde dépasse l’original. Dès qu’un point supérieur est écarté sans essai, la stricte équivalence avec la descente repose sur la monotonie, que les extraits peuvent contredire.

Les contrôles VMAF et chrominance intégraux s’appliquent après le choix du CRF. `VmafScorer` fixe le modèle `vmaf_v0.6.1` et compare toutes les images. `PublicationPolicy` exige aussi les preuves média et la réduction de taille. [FFmpeg `libvmaf`](https://ffmpeg.org/doxygen/8.1/vf__libvmaf_8c_source.html) · [Domaine de publication](../src/main/java/cernunos/slimdeo/domain/quality/PublicationPolicy.java)

Le banc de grille permet de rejouer une interpolation ou d’autres ordres sur les mêmes observations. Le temps de bout en bout exige des conversions distinctes et un ordre équilibré pour limiter les effets de cache et de charge. La littérature sur la variabilité des courbes par plan motive les séquences hétérogènes. [Recherche sur extraits d’ab-av1](https://github.com/alexheretic/ab-av1#command-crf-search) · [Optimisation par plan chez Netflix](https://netflixtechblog.com/dynamic-optimizer-a-perceptual-video-encoding-optimization-framework-e19f1e3a277f) · [Kalibera et Jones, répétitions et rapport des effets](https://kar.kent.ac.uk/33611/45/p63-kaliber.pdf) · [Mytkowicz et al., biais liés au dispositif de mesure](https://research.ibm.com/publications/producing-wrong-data-without-doing-anything-obviously-wrong)

## Reproduction du banc de grille

Sur `main` à `370d5e91`, le rejeu sous Debian 13 x64 avec Temurin 25.0.5.1 et FFmpeg `n8.1.4-18-g22b33bc196-20261210` retrouve les verdicts et octets du banc précédent. Six séquences synthétiques servent à la calibration et sept à la réserve. Les trois inversions de score de la réserve se retrouvent sur deux sources.

| Cible | Sorties des deux recherches | Gain des deux recherches | Essais d’extraits, descente | Essais d’extraits, dichotomie | Candidats intégraux des deux recherches |
| --- | ---: | ---: | ---: | ---: | ---: |
| 95 | 7/7 | 64,47 % | 10 | 9 | 8 |
| 97 | 6/7 | 57,56 % | 13 | 12 | 8 |
| 99 | 5/7 | 24,62 % | 24 | 22 | 8 |

Ce relevé réutilise les observations de la grille pour les deux stratégies. Les chronos du parcours de lot sont mesurés séparément. [Banc de grille et mode de reproduction](../tools/crf-search-benchmark/README.md)

## Comparaison des lots complets

Chaque hôte de CI a exécuté 36 paires individuelles et 6 paires sur le lot mixte avec exactement les mêmes sources synthétiques. Le tableau indique le cumul des deux exécutions mixtes d’un hôte et de leur homologue apparié. Les sorties et économies représentent une seule exécution du lot, identique lors des deux répétitions pour chaque stratégie.

| Hôte | VMAF cible | Descente | Dichotomie | Temps gagné | Sorties des deux recherches | Octets économisés dans le lot |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Ubuntu 24.04 | 95 | 18,64 s | 20,08 s | −7,75 % | 5/6 | 3 185 930 |
| Ubuntu 24.04 | 97 | 22,74 s | 22,84 s | −0,47 % | 5/6 | 2 602 438 |
| Ubuntu 24.04 | 99 | 34,49 s | 31,61 s | +8,36 % | 3/6 | 1 793 940 |
| Windows Server 2025 | 95 | 19,14 s | 20,34 s | −6,27 % | 5/6 | 3 186 109 |
| Windows Server 2025 | 97 | 22,53 s | 22,23 s | +1,33 % | 5/6 | 2 602 617 |
| Windows Server 2025 | 99 | 31,35 s | 28,69 s | +8,49 % | 3/6 | 1 793 702 |

À 95, un lot mixte passe de 7 à 8 essais sur extraits. À 97, il passe de 16 à 15. À 99, il passe de 25 à 21. Le nombre de vérifications intégrales par lot reste de 6. Les statuts et tailles coïncident entre stratégies sur les deux hôtes, en individuel comme en lot. À 99, les MKV publiés ont un VMAF intégral entre 99,01 et 99,58. Le HEVC compact est refusé pour gain insuffisant dès la cible 95. Un H.264 synthétique avec changements de scènes est ralenti de 20,8 % sous Windows et de 23,8 % sous Ubuntu en médiane à 95. Il gagne entre 16,1 et 17,0 % à 99. [Campagne avec les mêmes octets source](https://github.com/Cernunos/Slimdeo/actions/runs/49480868279)

Sur un HEVC portrait réel, à 95, la descente trouve le CRF 48 au deuxième essai après le CRF 54. La dichotomie essaye successivement 54, 38, 46 et 48. Les deux MKV pèsent 1 239 950 octets et atteignent 96,733872 au VMAF intégral. Le temps total médian passe de 16,32 à 24,80 s, soit un ralentissement de 52 % environ. La recherche sur extraits explique l’essentiel de l’écart. Ce cas se reproduit dans les deux ordres d’essai.

## Décision pour le produit

La recherche descendante reste la règle active. La dichotomie reproduit un gain total à 99 sur la réserve synthétique. Le ralentissement à la cible 95 et l’incertitude sur les scores voisins excluent une activation générale. La réserve synthétique compte un groupe par profil et par rôle. Les répétitions évaluent la stabilité des chronos sur un même hôte. Un profil de diffusion publique demande des sources indépendantes plus nombreuses et des essais sur postes de capacités différentes.
