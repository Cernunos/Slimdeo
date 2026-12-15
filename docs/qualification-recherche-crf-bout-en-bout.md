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
