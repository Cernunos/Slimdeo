# Modèle métier de la conversion

L’analyse actuelle expose `VideoInfo`, une vue en lecture des propriétés du fichier. `PublicationPolicy` implémente la décision métier à partir de `QualityTarget` et `PublicationEvidence`. Elle retourne un motif d’acceptation ou de rejet. Le futur cas d’usage de conversion AV1 produira les preuves et appliquera cette décision. Les paramètres FFmpeg et les opérations sur les fichiers relèvent des adaptateurs.

## Données du premier lot

| Objet | Données et rôle |
| --- | --- |
| Source analysée | Fichier choisi, identité observée, taille en octets, piste vidéo, piste audio éventuelle. La description vidéo contient les dimensions, le format de pixels, la couleur et la chronologie nécessaires aux contrôles. |
| Demande de conversion | Source, destination, codec choisi et cible de qualité. Une cible perceptuelle porte un seuil en points et la métrique utilisée. Le mode exact aura une cible distincte. |
| Candidat | Fichier temporaire sur le volume de destination, créé pour cette opération. Il passe de créé à encodage terminé, puis à vérifié si tous les contrôles aboutissent. Il devient une sortie publiée par une opération distincte. |
| Rapport de vérification | Périmètre mesuré, méthode et version du modèle, score, contrôles des images, de la chronologie et des pistes, tailles en octets et motif d’un éventuel rejet. Associer le rapport à la source et au candidat vérifiés. |
| Résultat | Publié avec emplacement et rapport, rejeté avec motif, annulé, ou échoué avec étape et cause. Conserver les mesures disponibles pour expliquer un rejet. Calculer le gain à partir des deux tailles. |

L’identité du fichier est constatée dans l’adaptateur système. Relever au minimum sa taille et son horodatage de modification, ainsi que l’identifiant fourni par le système de fichiers lorsqu’il existe. La revalider après lecture et avant publication. Une incohérence rend la mesure inutilisable. Ces contrôles détectent les changements observables et n’établissent pas l’identité de chaque octet.

## Périmètre initial

- Entrée locale avec une seule piste vidéo SDR progressive, 8 bits, 4:2:0 et à cadence constante. Prendre en charge une éventuelle piste audio copiée dans le conteneur de sortie.
- Sortie AV1 dans Matroska, mêmes dimensions, représentation couleur et chronologie. Recherche de réglage sur des extraits suivie d’une vérification du fichier entier après assemblage.
- Refuser les entrées hors périmètre avec une raison explicite. Les vidéos HDR, entrelacées, à cadence variable, dans un autre format de pixels, les pistes multiples et les sous-titres seront traités dans des incréments qualifiés. Déclarer les métadonnées contrôlées avant d’étendre le périmètre.

## Invariants et états

1. **L’original est en lecture seule.** Le cas d’usage peut nettoyer uniquement les fichiers temporaires qu’il a créés. Une destination désignant la source est refusée.
2. **La preuve vient du fichier complet.** Apparier chaque image source à son image de sortie sur la chronologie. Vérifier la lisibilité, la géométrie, la couleur et les pistes prévues. Une mesure absente, partielle ou invalide interdit la publication.
3. **La cible et le gain doivent être atteints.** Pour le premier lot, le score VMAF du fichier complet vaut au moins 95 points avant arrondi et la sortie complète comporte strictement moins d’octets que l’entrée. Un score VMAF estime une qualité perceptuelle. [Documentation VMAF](https://github.com/Netflix/vmaf/blob/master/resource/doc/ffmpeg.md)
4. **La publication est atomique et sans remplacement.** Utiliser une opération qualifiée sur le système de fichiers visé. La création concurrente de la destination fait échouer la publication et préserve le fichier existant. L’option `ATOMIC_MOVE` seule laisse ce comportement au fournisseur JDK. [API Java 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/nio/file/Files.html#move(java.nio.file.Path,java.nio.file.Path,java.nio.file.CopyOption...))
5. **La publication clôt l’annulation.** L’annulation prise en compte avant la publication empêche la création de la sortie. Après publication, le résultat reste publié et une erreur de nettoyage éventuelle est signalée à part.

Le suivi de progression décrit les étapes d’analyse, d’encodage, de vérification et de publication. Le résultat décrit l’issue du travail. Le premier lot conserve la progression en mémoire.

## Critères d’acceptation

| Situation | Résultat attendu |
| --- | --- |
| 95 points, sortie plus petite et tous les contrôles réussis | Publication et rapport avec gain réel. |
| 94,99 points affichés après arrondi à 95 | Rejet et score effectivement mesuré dans le rapport. |
| Taille identique ou supérieure, même si la qualité est suffisante | Rejet pour absence de gain. |
| Chronologie divergente ou piste attendue absente | Rejet pour non-conformité. |
| Lecture ou mesure impossible | Échec de la vérification et aucune publication. |
| Source modifiée ou destination créée pendant le traitement | Abandon de la publication, sans modification de l’existant par l’application. |
| Annulation avant publication ou manque d’espace | Aucune sortie finale et original intact. Nettoyage des temporaires créés par l’opération. |

Tester les décisions avec des données simples, puis le parcours complet avec de petits médias synthétiques sur Windows 11 et Ubuntu. Vérifier les octets de l’original et de toute destination préexistante après les scénarios représentatifs.

## Extension après le premier lot

Ajouter les cibles 98 et 99 avec le même contrat de publication. Qualifier AV2 comme une combinaison encodeur, conteneur et lecteur. Pour le mode « Sans perte vérifié », comparer toutes les images décodées dans leur format natif, tous plans compris, ainsi que le nombre, l’ordre et la chronologie des images. Contrôler les pistes et les métadonnées séparément et indiquer précisément le périmètre de la preuve.
