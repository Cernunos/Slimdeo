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
