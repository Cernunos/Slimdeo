# Mesurer l’apport de conversions antérieures au choix du CRF

## Protocole fixé avant la campagne

La référence est Slimdeo à `6ef5417dce31dbaa5affc9cc7d198831fff8d746`, après intégration du banc CPU de la PR #60. Les mesures distinguent l’effet de l’ordre des essais et celui du conseil.

| Bras | Parcours |
| --- | --- |
| A · Descente | Recherche active en production sur la grille de la recette |
| B · Préfixe et dichotomie | Les deux premiers CRF sont essayés dans l’ordre de la descente jusqu’à une réussite. Après deux échecs, la grille restante est sondée par dichotomie. Si aucun point ne passe, les points encore inconnus sont sondés dans l’ordre descendant. |
| C · Préfixe et historique | Le même parcours que B. Après deux échecs, une estimation antérieure éligible peut choisir le premier essai restant. Un conseil hors des bornes, égal au prochain essai ou indisponible laisse s’appliquer B. |

Le code expérimental reste dans le banc. Les trois parcours utilisent les mêmes extraits, l’audio automatique, le rendu d’origine et la même preuve de publication. Les cibles sont 95, 97 et 99. Une grille non monotone peut contenir un CRF admissible entre deux essais. Le repli après un échec complet de la dichotomie protège les points ignorés sur ce parcours. Les cas où un autre CRF passe exigent une comparaison des tailles et verdicts fichier par fichier.

Sur chaque hôte, le banc lance un bras à la fois, avec états, sorties et processus neufs. Trois ordres cycliques équilibrent le rang de passage sur le corpus public. Le chronomètre part de la planification et va jusqu’au rapport de lot. Le coût de lecture du journal et du calcul du conseil entre dans le temps de recherche de C. La création du journal constitue une mesure distincte et précède le point de coupure. Le P90 reste descriptif avec au moins dix observations et indique la taille de l’échantillon.

Un profil est candidat à une qualification d’activation si chaque hôte montre un gain médian d’au moins 5 % sur le temps total, sans perte de publication admissible ni hausse des octets publiés sur la réserve correspondante. Le même seuil est testé pour l’apport marginal C contre B et pour le choix C contre A. Le rapport donne aussi les effets sur les conversions publiées et les refus. Ce seuil est une règle de décision du banc et ne constitue aucune promesse de gain sur d’autres machines.

## Quel historique peut conseiller un CRF

Le journal de calibration est produit par les parcours de production de chaque hôte, séparément par cible. Les états des bras évalués ont leurs propres répertoires. Le banc lit les observations de `AttemptHistory` du seul lot de calibration, rapproche chaque mesure de la sortie effectivement publiée et compare son profil à la recette courante.

Les familles de prises et leur rang proviennent de manifestes locaux. Le banc exige une capture strictement antérieure et un enregistrement strictement antérieur au point de coupure. Le même groupe et la même empreinte sont écartés. Un groupe peut fournir une seule observation. Parmi les groupes compatibles, l’estimation est la médiane basse des CRF publiés avec preuve complète de VMAF et de chrominance. Sous deux groupes, le banc s’abstient.

Les conditions portent sur le profil observé (codec, résolution, cadence, format de pixels et couleur), les pistes audio compatibles, le rendu d’origine, les versions d’outils et du modèle, la cible, le preset et la grille de la recette. Les anciennes preuves incomplètes et les observations dont la source ne peut plus être vérifiée sont écartées. Aucune mesure de réserve alimente l’historique de cette campagne. [Validation chronologique](https://otexts.com/fpp3/tscv.html)

Le bilan distingue les lignes résolues dans le préfixe, les demandes de conseil, les conseils disponibles et ceux qui déplacent effectivement le premier essai restant. La précision s’évalue à partir du résultat du CRF conseillé et de sa relation avec la publication de référence. Une prévision correcte du CRF ne garantit pas une réduction du nombre d’essais.

## Vérifications chronologiques sur originaux et contrôle de la date limite

Sur Debian 13 x64, les deux originaux HEVC portrait antérieurs publient aux trois cibles. Le portrait réservé est converti deux fois par stratégie. À 95 et 97, les deux premiers essais suffisent à la recherche sur extraits. À 99, la consultation s’abstient deux fois avec zéro groupe compatible. Les trois sources ont une cadence moyenne voisine de 30 images/s et des valeurs exactes distinctes. Le filtre de compatibilité utilise la valeur exacte déclarée.

| Cible | CRF publié par les trois bras | VMAF intégral | Économies par publication | Essais d’extraits A / B / C |
| --- | ---: | ---: | ---: | --- |
| 95 | 48 | 96,733872 | 7 392 544 octets | 2 / 2 / 2 |
| 97 | 46 | 97,738175 | 7 232 782 octets | 2 / 2 / 2 |
| 99 | 42 | 99,029361 | 6 830 233 octets | 4 / 5 / 5 |

Une mire H.264 à changements de scènes exerce la date limite en décalant la coupure d’une heure avant la campagne. Les six sources de calibration publient à 97 et leurs enregistrements se trouvent après cette coupure. C s’abstient. B et C font quatre essais sur extraits puis publient 964 558 octets à CRF 26 et VMAF 98,695203. Ce contrôle exerce la lecture du journal réel en plus des tests de groupes, de preuves et de dates à la frontière exacte.

Sur un original HEVC paysage de 79,47 s et 197,19 Mo, une triplette à 95 prend 162,16 s en A, 139,50 s en B et 139,12 s en C. L’ordre borné passe de sept à cinq essais sur extraits. C examine deux captures antérieures d’autres profils et trouve zéro groupe compatible. Le temps de consultation est de 71 ms. Les trois MKV à CRF 26 atteignent le même VMAF intégral de 95,416199 et économisent 137,92 Mo chacun. Le pic temporaire observé va de 228,3 à 229,7 Mo. La différence de durée entre B et C mesure la variabilité d’une triplette sans conseil. Les résultats restent attachés à ce témoin et à cet ordre de passage.

## Comparaison des lots complets

Le corpus synthétique commun contient six groupes antérieurs et six groupes réservés. Il couvre H.264 et HEVC 4:2:0, FFV1 4:2:2 10 bits, un profil H.264 de résolution inconnue, une vidéo de 13 s à changements de scènes et un HEVC déjà compact. Le tableau donne les cumuls de trois lots de réserve sur Ubuntu 24.04. La disponibilité est comptée sur les évaluations de sources, avec leurs répétitions.

| Cible | Lots en A | Lots en B | Lots en C | Conseil utilisé sur les lignes | Sorties par lot |
| --- | ---: | ---: | ---: | ---: | ---: |
| 95 | 19,42 s | 18,92 s | 18,71 s | 0/18, aucun conseil demandé | 5/6 |
| 97 | 24,63 s | 25,66 s | 26,47 s | 6/18, deux sources distinctes | 5/6 |
| 99 | 31,87 s | 32,45 s | 33,31 s | 0/18, aucune publication antérieure compatible | 1/6 |

À 97, le conseil 14 passe le seuil sur deux sources. Le H.264 hétérogène publie à 26 dans les trois bras. Le HEVC compact passe de quatre essais d’extraits en B à cinq en C, car la stratégie vérifie ensuite si un CRF plus élevé suffit. Sa sortie intégrale est trop lourde dans les trois bras. Dans les lots mixtes à 97, le nombre total d’essais sur extraits passe de 39 à 42 sur les trois répétitions, avec les mêmes verdicts et octets publiés. [Campagne commune Ubuntu et Windows](https://github.com/Cernunos/Slimdeo/actions/runs/49521590859)

## Décision de diffusion

La descente est la référence retenue pour le produit. La qualification ne démontre aucun gain attribuable à l’indice sur les lots Ubuntu à 97, seule cible à laquelle il intervient. Les gains constatés sans conseil relèvent de l’ordre des essais ou de la variabilité des chronos. La couverture observée sur les originaux et la taille de la réserve publique bornent la portée du résultat.

L’expérience suivante porte sur l’encodage AV1 AMD AMF sous Windows. Elle utilise la référence CPU actuelle et mesure les étapes de bout en bout avec les mêmes preuves de publication. Les données chronologiques et le banc restent disponibles pour une future qualification de l’indice sur davantage de groupes compatibles. [Feuille de route](feuille-de-route.md)
