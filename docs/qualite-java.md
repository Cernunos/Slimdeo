# Contrôle de complexité du code Java

Le build Maven mesure le code de production de `src/main/java` avec l’arbre syntaxique de `javac` 25, le compilateur du projet. Les tests ArchUnit vérifient les frontières entre responsabilités et l’absence de cycles entre les packages. Le test `JavaQualityTest` signale séparément les méthodes chargées et les types qui grossissent. Il s’exécute dans les jobs de vérification Ubuntu et Windows. [Test de qualité](../src/test/java/cernunos/slimdeo/architecture/JavaQualityTest.java) · [Test d’architecture](../src/test/java/cernunos/slimdeo/architecture/ArchitectureTest.java)

## Seuils et état mesuré sur main

L’état de référence est `c240c37`, après intégration du cycle de vie de l’aperçu. Le relevé couvre 134 fichiers Java, 1 439 méthodes et constructeurs avec corps, et 328 types déclarés en comptant les types imbriqués. Le P90 correspond au premier rang atteignant 90 % des observations classées. Un élément dépassant plusieurs seuils figure dans plusieurs lignes du relevé. [Plafonds hérités](../src/test/resources/java-quality-baseline.tsv)

| Mesure | Plafond ordinaire | Médiane | P90 | Dépassements sur la base |
| --- | ---: | ---: | ---: | ---: |
| Complexité d’une méthode ou d’un constructeur | 12 | 1 | 6 | 25 |
| Lignes d’une méthode ou d’un constructeur | 60 | 6 | 22 | 11 |
| Lignes d’un type | 400 | 15,5 | 181 | 8 |
| Méthodes et constructeurs déclarés par type | 35 | 2 | 12 | 3 |

Ces seuils laissent de la place aux enchaînements courants tout en signalant les cas nettement éloignés de la distribution du dépôt. Le plafond de complexité représente onze points de décision dans un même corps. La longueur signale aussi les méthodes dont la lecture est longue avec peu de branches, par exemple un assemblage de contrôles JavaFX. Les deux mesures de type rendent visibles l’étendue physique d’une classe et le nombre d’opérations qu’elle déclare. À la revue, 300 lignes ou 20 opérations invitent déjà à examiner la cohérence du type. La complexité cumulée d’une classe croît aussi avec le nombre d’opérations simples, car chacune part de 1. L’emplacement des branches par méthode est plus utile pour orienter les tests et le découpage.

- La complexité part de 1. Elle augmente pour chaque `if`, boucle, `catch`, opérateur ternaire, opérateur `&&` ou `||`, branche `case` hors défaut et garde `when`. Les branches d’une lambda font partie de la méthode qui la déclare. Les corps de méthodes des types locaux ou anonymes sont mesurés dans leur type.
- La longueur correspond aux lignes physiques entre le début et la fin de la déclaration, annotations, commentaires internes et lignes vides compris. L’étendue d’un type inclut le code imbriqué dans sa déclaration, et les types imbriqués sont aussi mesurés séparément. Le compteur d’opérations d’un type porte sur ses membres déclarés directement, avec ou sans corps, y compris les constructeurs explicites.
- Les plafonds hérités sont propres à une mesure et à un symbole. Une ancienne méthode complexe a pour plafond son score relevé, et une nouvelle méthode de sa classe suit son propre plafond. Déplacer une méthode vers un autre type doit rendre ce transfert lisible dans la revue, avec le même examen des branches que pour toute nouvelle déclaration.

## Responsabilités à surveiller

| Priorité | Observation sur la base | Frontière utile pour la revue |
| --- | --- | --- |
| 1 · Aperçu et actions | `SlimdeoView` occupe 1 260 lignes dans sa déclaration et porte 78 méthodes et constructeurs. `refreshActions` atteint 34 et réunit décisions de disponibilité pour l’aperçu, la file, les résultats et le traitement. `BatchTable.show` atteint 21 en combinant présentation, remplacement des lignes et sélection. | Le cycle de vie du brouillon relève déjà de `DraftPreview`. Regrouper les futures décisions d’interaction autour de l’état qu’elles lisent et garder le rendu et la sélection dans le tableau. Relire le focus et l’approbation lors d’un changement. [Vue](../src/main/java/cernunos/slimdeo/exposition/javafx/SlimdeoView.java) · [Tableau](../src/main/java/cernunos/slimdeo/exposition/javafx/BatchTable.java) |
| 2 · Adaptateur de vérification | `FfmpegAv1Verifier` occupe 561 lignes. `verify` atteint 25, `readTracks` 23, `inspectSource` 22, `compareFrames` 21. Le contrôle audio extrait précédemment, `FfmpegCopiedAudio.matches`, atteint 24 et suit en particulier le premier paquet, la chronologie et les données de priming. | Garder à l’orchestrateur la composition de la preuve. Isoler une lecture ou une comparaison complète lorsqu’elle a son propre contrat et ses scénarios. Vérifier la preuve intégrale et les refus sur médias avant d’admettre une simplification. [Vérificateur](../src/main/java/cernunos/slimdeo/infrastructure/ffmpeg/FfmpegAv1Verifier.java) · [Audio copié](../src/main/java/cernunos/slimdeo/infrastructure/ffmpeg/FfmpegCopiedAudio.java) |
| 3 · Reprise et rapports | `DurableAv1Batch` totalise 554 lignes et 43 méthodes et constructeurs. Il coordonne la file active, la récupération après coupure et les actions sur rapports. La lecture de l’état et le journal ont leurs propres frontières, avec une complexité de 18 pour `BatchStateCodec.decodeSnapshot` et de 20 pour `LocalAttemptJournal.measuredObservation`. | Caractériser chaque transition et les schémas déjà enregistrés avant de scinder l’orchestrateur. Conserver une seule règle pour la compatibilité des lignes avec le plan approuvé. [Lot durable](../src/main/java/cernunos/slimdeo/application/batch/DurableAv1Batch.java) · [Codec](../src/main/java/cernunos/slimdeo/infrastructure/files/BatchStateCodec.java) · [Journal](../src/main/java/cernunos/slimdeo/infrastructure/files/LocalAttemptJournal.java) |
| 4 · Présentation des résultats | `Messages` totalise 701 lignes et 71 méthodes et constructeurs. Ses clés, formats et assemblages couvrent l’import, l’analyse, la conversion et l’historique. `conversionResult` atteint 15. | Grouper les nouveaux assemblages par parcours et partager le chargement du catalogue et ses conventions de format. Les douze langues et les noms accessibles font partie de la revue. [Messages](../src/main/java/cernunos/slimdeo/exposition/javafx/Messages.java) · [Traductions](traductions.md) |

Une mesure de taille ou de complexité localise une revue. La responsabilité unique s’apprécie sur les raisons de changer, la cohérence des données et la direction des dépendances. Une extraction utile donne un nom et un contrat au comportement déplacé, avec son appelant et une preuve ciblée. Le contrôle vérifie les quatre mesures sources. La qualification des comportements, l’analyse des processus natifs et la fidélité des médias relèvent des autres tests. [Audit d’architecture](audit-architecture-java.md) · [Qualification](qualification.md)

## Revue de l’estimation d’espace disque

- L’analyse explicite remet les estimations vidéo et le rapport d’espace dans un même résultat. `EstimateBatchWorkspace` rattache les lignes approuvables aux volumes observés et progresse dans l’ordre du plan. `VolumeWorkspaceBudget` calcule le pic séquentiel des lignes couvertes, en tenant compte des sorties précédemment retenues sur le volume. Cette règle se teste avec des valeurs sans accès au disque. [Analyse de lot](../src/main/java/cernunos/slimdeo/application/batch/AnalyzeAv1Batch.java) · [Assemblage des observations](../src/main/java/cernunos/slimdeo/application/batch/EstimateBatchWorkspace.java) · [Budget séquentiel](../src/main/java/cernunos/slimdeo/domain/conversion/VolumeWorkspaceBudget.java)
- L’adaptateur `LocalDestinationSpace` résout l’ancêtre de sortie avec la règle locale existante et lit l’espace libre par `FileStore`. Il ne crée aucun sous-dossier. L’adaptateur FFmpeg extrait les observations du profil déjà inspecté. La qualification du modèle de pic et la politique de publication intégrale restent dans leurs parcours propres. [Observation locale](../src/main/java/cernunos/slimdeo/infrastructure/files/LocalDestinationSpace.java) · [Observations FFmpeg](../src/main/java/cernunos/slimdeo/infrastructure/ffmpeg/FfmpegWorkspaceSample.java) · [Décision de publication](../src/main/java/cernunos/slimdeo/domain/quality/PublicationPolicy.java)
- L’état de l’aperçu conserve le rapport pendant la seule révision d’analyse acceptée. Le bouton, les libellés et les détails du rapport sont portés par les composants du bureau. La vue principale transmet le résultat et garde la coordination des actions. [État de l’aperçu](../src/main/java/cernunos/slimdeo/exposition/javafx/DraftPreviewState.java) · [Rapport à l’écran](../src/main/java/cernunos/slimdeo/exposition/javafx/BatchWorkspaceDialog.java)

Le lot ramène `SlimdeoView` de 1 260 à 1 253 lignes et `BatchTable` de 440 à 439. Dans le vérificateur, la complexité de `PreparedMedia.estimateMkvSize` baisse de 14 à 7 après regroupement de l’admissibilité du profil MKV dans son composant d’estimation. Les plafonds hérités passent de 47 à 46, avec les deux plafonds de taille abaissés. [Profil de taille MKV](../src/main/java/cernunos/slimdeo/infrastructure/ffmpeg/FfmpegMkvSize.java) · [Plafonds hérités](../src/test/resources/java-quality-baseline.tsv)

## Rejouer le contrôle

Sous Ubuntu, depuis la racine du dépôt.

```bash
./mvnw --batch-mode --no-transfer-progress -Dtest=JavaQualityTest test
```

Sous Windows, depuis la même racine.

```powershell
.\mvnw.cmd --batch-mode --no-transfer-progress "-Dtest=JavaQualityTest" test
```

Le test écrit le détail dans `target/java-quality.tsv`, avec le symbole, sa valeur et son emplacement. En cas d’échec, la sortie Maven donne le dépassement et le plafond applicable. À la revue d’un refactoring qui réduit la dette mesurée, abaisser le plafond hérité correspondant ou retirer sa ligne si elle rejoint le seuil ordinaire. Le relevé complet figure dans le répertoire de build.

Sur la base auditée, les trois essais du test passent avec Temurin 25.0.5.1 et Maven 3.10.3. Un essai en copie isolée a ajouté une classe synthétique à 13 pour la complexité, 65 lignes pour une méthode, 490 lignes et 36 méthodes pour le type. Il a aussi ajouté une branche à `SlimdeoView.refreshActions`, passé de 34 à 35, et trois lignes à `SlimdeoView`, passée de 1 260 à 1 263. Le build a signalé les six écarts et s’est arrêté sur le test. Les relevés des sources avec fins de ligne LF et CRLF sont identiques octet pour octet, y compris depuis un répertoire dont le nom contient des espaces et un accent.

Sur l’incrément intégré, `JavaQualityTest` et `ArchitectureTest` passent ensemble sous Linux, avec 11 tests exécutés et 144 sources de production compilées. Le contrôle de qualité prend 0,958 s dans ce rejeu local.
