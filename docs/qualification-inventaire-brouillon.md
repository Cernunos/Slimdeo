# Réutilisation de l’inventaire du brouillon

Ajouter un dossier, activer **Chercher par contenu** et attendre l’aperçu. Modifier successivement le suffixe, le modèle de nom, la cible, l’audio et le rendu. Sélectionner des vidéos et exercer les mêmes réglages dans **Réglages de la sélection…**. Pour le nom, les modes **suffixe**, **modèle** et **réglage du lot** permettent de choisir la règle appliquée à ces lignes. Vérifier les destinations, les conflits, l’ordre et la sélection.

Modifier une source, en renommer une autre, supprimer un fichier et en ajouter un. Un recalcul signale les sources de l’inventaire dont l’identité a changé. **Actualiser l’aperçu** redécouvre les fichiers et leurs profils. Changer les dossiers importés, la récursivité, le mode de recherche ou déplacer la sortie commune dans l’arborescence pour exercer un changement de périmètre. Annuler un parcours puis actualiser et vérifier que seul le résultat de la tâche courante peut être approuvé. Le message de résultats partiels reste associé à un inventaire achevé qui a atteint le budget de découverte.

À 760 × 660, contrôler le parcours au clavier, la restauration du focus, la validation d’un modèle et les noms accessibles du champ et de son mode. Exercer des libellés longs et vérifier les douze catalogues.

## Rejouer les tests et la mesure

Utiliser Java 25 et les outils vidéo qualifiés. Recréer le corpus de référence, ou prendre le dossier produit par `MeasureContentDiscovery` lors de la recette 08b. Le banc mesure la même arborescence avec le même `ffprobe` pour chaque mode. [Corpus et limites de découverte](qualification-decouverte-contenu.md)

```bash
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
mkdir -p target/benchmark-tools
javac -cp target/classes -d target/benchmark-tools tools/MeasureContentDiscovery.java tools/MeasureDraftInventory.java
java -cp target/classes:target/benchmark-tools MeasureContentDiscovery /chemin/vers/un/nouveau-dossier
java -Dslimdeo.media.dir=/chemin/vers/media -cp target/classes:target/benchmark-tools MeasureDraftInventory /chemin/vers/le/dossier-rejoué
```

Sur `9bcc620`, le changement de suffixe déclenche un deuxième parcours et une deuxième série de sondes. Le banc compare ce comportement, en demandant une découverte fraîche à chaque édition, et le comportement avec réutilisation, dans la même JVM. Il passe une séquence de chauffe par mode, puis alterne l’ordre sur cinq séquences. Une séquence comprend un aperçu initial, sept éditions successives prises en compte par le planificateur et une actualisation explicite. Le test exige l’équivalence des plans et de leurs diagnostics sur le corpus stable.

## Résultats sur 10 240 fichiers

Debian 13.7 x64, AMD EPYC 9V74, ext4, Temurin 25.0.5.1+2-LTS et `ffprobe` 8.1.4 issu du DEB final du lot 08b. Les temps couvrent le planificateur, ses lectures et ses sondes. Le rendu JavaFX et son délai de regroupement des éditions relèvent de la recette interactive.

| Étape | Découverte fraîche à chaque édition | Réutilisation |
| --- | ---: | ---: |
| Scan initial, médiane et étendue | 1 095,493 ms [909,927–1 302,727] | 1 092,777 ms [1 007,527–1 141,304] |
| Recalcul, médiane et étendue sur 35 éditions par mode | 1 065,749 ms [875,884–1 650,170] | 3,395 ms [3,124–5,336] |
| Actualisation explicite, médiane et étendue | 982,039 ms [947,584–1 179,977] | 988,057 ms [869,183–1 286,600] |
| Scan initial et sept éditions | 8 parcours · 1 536 sondes | 1 parcours · 192 sondes |

Chaque recalcul réutilisé effectue zéro parcours et zéro sonde. L’actualisation ajoute un parcours et 192 sondes. Les aperçus comportent 240 lignes, dont 144 reconnues et prêtes. Le recalcul médian représente 0,32 % du temps d’une édition avec découverte fraîche.

Un arbre distinct atteint le plafond de 256 sondes et conserve ses 270 lignes et son diagnostic partiel pendant un recalcul de 11,445 ms. Lors de trois annulations, le dernier progrès affichait 1 080 fichiers et 25 vidéos. L’arrêt du planificateur prend 0,897 ms en médiane [0,242–1,901] et celui de la sonde 1,179 ms [0,435–1,441]. Une lecture bloquante ou un autre volume peut changer ces délais.

La conversion exerce les cibles 95, 97 et 99 à partir d’un aperçu recalculé. Un candidat plus petit à VMAF intégral sous la cible et un candidat de même taille à VMAF intégral supérieur à la cible sont rejetés. Une source remplacée et une destination occupée entre l’aperçu et le lancement laissent les empreintes des fichiers protégés intactes. Le lot persiste les destinations et recettes résolues. L’inventaire reste en mémoire pendant la vie du brouillon.

## Cycle de vie de l’aperçu

Sur `b109f9b`, le planificateur écartait les anciennes tâches de découverte. La vue gardait les informations de l’aperçu dans plusieurs champs. Une analyse terminée en arrière-plan pouvait encore afficher ses estimations si l’utilisateur demandait son annulation avant la livraison du résultat à JavaFX.

| Événement | Résultat attendu |
| --- | --- |
| Édition de la demande | Démarrer et Analyser deviennent indisponibles dès l’édition. Le dernier résultat visible permet au tableau de restaurer la sélection lors du recalcul. |
| Actualisation ou ouverture de collection | La prochaine tâche obtient un inventaire frais, même si une autre édition remplace la demande avant sa fin. Le résultat et la progression d’une tâche remplacée sont ignorés. |
| Découverte courante partielle | Les lignes observées et leurs diagnostics restent visibles. L’approbation concerne les seules lignes prêtes. |
| Annulation de la découverte | L’aperçu est indisponible et le tableau est vidé. Le focus revient à Actualiser l’aperçu, qui repart d’un inventaire frais. |
| Analyse explicite, puis annulation ou nouvelle recette | Les estimations sont acceptées pour l’aperçu analysé tant que la demande reste courante. Une annulation refuse aussi un résultat déjà produit et encore en attente de livraison. |
| Approbation | Le plan et la recette de l’aperçu courant sont consommés ensemble. Les vérifications de lancement portent sur cette sélection. |

`DraftPreviewStateTest` exerce l’ordre des événements directement, sans minuterie ni interface graphique. Pour la suite FFmpeg, les contrôles de lancement, de qualité intégrale, de gain strict et d’empreintes sont rejoués dans `Av1ConversionIntegrationTest`.

```bash
./mvnw --batch-mode -Dtest=DraftPreviewStateTest,MessagesTest,DesktopLanguagesTest test
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
```

Le parcours à 760 × 660 ouvre une collection, actualise son aperçu, modifie le réglage de la sélection, écarte puis réinclut une sortie vérifiée et lance l’analyse explicitement. Contrôler les libellés accessibles, le focus du tableau et la sélection après chaque action.
