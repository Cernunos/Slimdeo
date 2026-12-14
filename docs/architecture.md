# Architecture de Slimdeo

Slimdeo est une application de bureau pour produire des vidéos plus petites et vérifier leur qualité. Après l’analyse d’un fichier et le diagnostic des outils AV1, le premier parcours de conversion sélectionne un réglage, encode une sortie temporaire, vérifie les preuves et applique la décision de publication. Les intégrations Linux et Windows couvrent ce parcours avec de vrais outils. La qualification des installateurs reste un lot distinct.

## Socle technique

- **Java 25** pour le typage, les API standard de fichiers et de processus et la lisibilité du moteur. L’encodage s’exécute dans les outils vidéo, le rôle de Java est de les piloter et de contrôler le résultat.
- **JavaFX** pour un sélecteur de fichiers, des états de progression et des messages d’erreur dans une application de bureau écrite dans le même langage que le moteur. [Documentation OpenJFX](https://openjfx.io/openjfx-docs/)
- **Maven 3.10.3** via le Wrapper. Le Wrapper vérifie l’empreinte de sa distribution. Enforcer contrôle les versions de Java et Maven. [Maven](https://maven.apache.org/download.cgi) · [Maven Wrapper](https://maven.apache.org/tools/wrapper/)
- **JUnit et ArchUnit** pour vérifier les comportements et faire échouer le build si une dépendance franchit une frontière interdite. [Guide ArchUnit](https://www.archunit.org/userguide/html/000_Index.html)
- **`jpackage`** pour distribuer le runtime embarqué dans un `.exe` Windows et un `.deb` Ubuntu. La [qualification](qualification.md) porte sur les paquets exacts qui seront distribués.

| Solution considérée | Compromis pour ce projet |
| --- | --- |
| Java 25 et JavaFX | Une chaîne de développement Java et un outil de paquetage natif fourni par le JDK. La qualification des installateurs et de leurs dépendances reste à faire sur les deux systèmes. |
| C# et Avalonia | Une option crédible pour le bureau. Elle implique une seconde chaîne de développement pour le mainteneur et un installateur à assembler autour de la publication autonome. [Plateformes prises en charge](https://docs.avaloniaui.net/docs/supported-platforms) |
| Python et PySide6 | Syntaxe accessible et interface riche. La distribution embarque Python et des bibliothèques Qt dont les licences dépendent des modules utilisés. [Qt for Python](https://doc.qt.io/qtforpython-6/) |
| Rust et Tauri | Distribution multiplateforme et interface web. Le moteur et l’interface utilisent deux écosystèmes. Tauri s’appuie sur les composants web natifs du système. [Prérequis de Tauri](https://v2.tauri.app/start/prerequisites/) |

## Frontières du monolithe

| Partie | Responsabilité |
| --- | --- |
| `exposition` | Gérer les imports et les réglages, afficher l’aperçu puis le résultat de chaque ligne. Appeler l’application hors du thread JavaFX. |
| `application` | Exposer les cas d’usage, porter les contrats de lecture et orchestrer les étapes de conversion. |
| `domain` | Valider les recettes, les conflits de destinations et l’ordre admissible d’un lot. Évaluer les preuves de qualité, de conservation des caractéristiques et de gain de taille. |
| `infrastructure` | Piloter les outils avec des arguments distincts, traiter les sorties et délais, gérer les temporaires et la publication finale. |
| `bootstrap` | Assembler les composants et démarrer JavaFX. |

Le namespace Java est `cernunos.slimdeo` et les coordonnées Maven sont `cernunos:slimdeo`. La CI appelle les commandes Maven et les outils de qualification depuis ses adaptateurs dans `.github`. Le moteur et les commandes locales utilisent les mêmes contrats. L’exposition passe par l’application pour les décisions et partage les types du plan et de la recette pour les afficher ou les saisir. L’infrastructure implémente les ports de l’application. ArchUnit contrôle ces usages, l’accès aux API de fichiers et de processus et l’absence de cycles entre les sous-packages de l’application et du domaine. `VideoInspector` expose la lecture via `ffprobe`. `EncodingToolsProbe` expose les versions des deux outils et les fonctions d’encodage et de mesure requises. `ConvertAv1` orchestre le contrôle préalable, la sélection des réglages, l’encodage, la vérification et la publication.

| Package | Responsabilité |
| --- | --- |
| `application.batch` | Préparer, approuver, lancer, reprendre et consulter un lot. |
| `application.conversion` | Analyser et convertir un média, évaluer son résultat et sélectionner une LUT. |
| `application.collections`, `application.history` | Gérer les définitions de dossiers et les observations des essais. |
| `application.desktop`, `application.files`, `application.inspection`, `application.power` | Définir les contrats de bureau, de fichiers, d’inspection et de maintien éveillé. |
| `domain.batch` | Représenter le plan, calculer les collisions et valider ou réordonner les lignes exécutables. |
| `domain.conversion`, `domain.media`, `domain.quality` | Valider les recettes, reconnaître les profils historiques et décider de l’admissibilité d’un candidat. |

Les objets-valeurs, comme la recette et l’identité observée du fichier, portent leurs invariants et se comparent par leur contenu. Une ligne enregistrée est identifiée par son UUID. Le lot enregistré garantit la cohérence entre le plan approuvé, son ordre d’exécution et ses lignes. Le stockage applique cette validation à l’état relu. [Audit Java](audit-architecture-java.md)

`PlanAv1Batch` calcule un aperçu immuable à partir de la demande et des observations du port `BatchFiles`. Le port sépare le scan et les vérifications en lecture seule de la création éventuelle de sous-dossiers au démarrage d’une ligne. `ConvertAv1Batch` diagnostique les outils une fois puis exécute les lignes prêtes dans l’ordre avec le moteur `ConvertAv1`. Une erreur sur une source ou une destination affecte la ligne concernée. L’interruption du traitement courant arrête le lot après nettoyage.

L’application associe à l’aperçu un inventaire immuable du brouillon, avec le périmètre de découverte, les identités observées, les chemins relatifs et les diagnostics. Elle peut recalculer les destinations et les réglages à partir de cet inventaire. Les identités sont comparées aux observations courantes afin de bloquer une source modifiée et de conserver le lien entre son identité et le sondage. La vérification de chaque ligne approuvée au lancement relève de `ConvertAv1Batch`. [Recette](qualification-inventaire-brouillon.md)

`DraftPreview` transmet la dernière demande au planificateur après un délai de 250 ms qui regroupe les éditions rapprochées. Son état conserve le seul aperçu courant et l’inventaire réutilisable en mémoire. La demande invalide immédiatement l’approbation, même avant le début du parcours. Une actualisation ou une ouverture de collection abandonne aussi l’inventaire précédent. Chaque tâche de découverte ou d’analyse porte un ticket distinct. L’état vérifie ce ticket avant d’adopter un résultat ou de diffuser sa progression. Un résultat partiel courant garde ses lignes et ses diagnostics. L’approbation consomme le plan et la recette ensemble. Le tableau conserve sa logique de sélection et la vue gère les contrôles, le focus et le lancement durable. [Cycle de vie de l’aperçu](qualification-inventaire-brouillon.md#cycle-de-vie-de-laperçu)

Le port `FolderCollections` expose les définitions de collections locales. L’adaptateur les conserve dans un document versionné, sous le verrou du répertoire d’état. Chaque changement relit la version présente et publie le document complet par remplacement atomique. Une définition porte un identifiant, un nom, des chemins de dossiers ordonnés et les options de découverte. À l’ouverture explicite, l’interface remplace les sources du brouillon et soumet la définition au planificateur avec une découverte fraîche. [Recette](qualification-collections.md)

`DurableAv1Batch` enregistre le plan approuvé puis les transitions, preuves et essais par le port `BatchStore`. L’adaptateur conserve des enregistrements versionnés, séparés par ligne et par essai. Les écritures remplacent atomiquement leur seul enregistrement et un verrou par compte couvre le lancement, la reprise et la maintenance. Ce stockage local reste utilisable avec les API du JDK. Les chemins nécessaires au lot actif sont absents de l’export CSV.

La publication et l’enregistrement de son résultat sont deux opérations de système de fichiers. Slimdeo enregistre d’abord le résultat admissible et l’empreinte du candidat. Il revalide ensuite l’original, vérifie l’annulation et crée le lien final. Au redémarrage, la reprise relit le fichier au chemin approuvé pour reconnaître une publication dont le résultat n’a pas encore été enregistré. À cette étape, une sortie absente rend la ligne reprenable et une sortie occupée par un fichier différent donne un conflit. Un dossier de destination inaccessible laisse la preuve en attente.

Pour une publication déjà enregistrée, le résultat reste historique. L’ouverture du lot produit une observation en lecture seule de la destination approuvée. Le port `BatchFiles` contrôle son chemin, sa taille et son empreinte avant de déclarer la sortie conforme. Le bilan distingue les fichiers absents, remplacés ou inaccessibles. Le comparatif contrôle de nouveau les fichiers au moment de l’action. L’examen des sorties s’exécute en arrière-plan et son coût de lecture dépend de la taille des fichiers.

Les projections applicatives du bilan alimentent le lot actif et l’historique. `BatchSavings` agrège les tailles des sorties encore vérifiées. `BatchProcessingTime` totalise les coûts d’étape déjà enregistrés et indique la couverture des mesures. JavaFX présente ces agrégats sans lancer de nouvelle mesure. [Indicateurs du bilan](qualification-bilan-et-archivage.md#lire-le-bilan-du-lot)

Chaque ligne enregistrée porte un UUID distinct du rang d’exécution. Le schéma 4 enregistre cet identifiant dans le plan et dans les nouveaux enregistrements de ligne. À la lecture des schémas 1 à 3, l’application obtient le même identifiant à partir de l’UUID du lot et du rang d’origine. Le schéma 5 enregistre les réglages personnalisés et l’ordre d’exécution par indices du plan. Le moteur applique les déplacements entre deux vidéos et sauvegarde le nouvel ordre avant de poursuivre. La vue peut trier et filtrer les lignes indépendamment de cet ordre.

L’état actif, les rapports archivés et le journal des essais ont des cycles de vie distincts. Sous le même verrou local, l’adaptateur écrit le plan du rapport, publie son index puis retire la référence active. Les enregistrements de ligne de la génération restent disponibles. La consultation charge l’index sans relire les médias. La vue détaillée observe les sorties au moment de l’ouverture. Le retrait d’un rapport marque d’abord sa suppression, puis efface ses seuls enregistrements. [Qualification de l’historique](qualification-historique.md)

Les actions du bilan résolvent le lot et l’identifiant de la ligne sous verrou. L’application vérifie les preuves disponibles et l’adaptateur `DesktopFiles` remet le chemin approuvé au lecteur ou au gestionnaire de fichiers du système. La relance prépare un plan modifiable, puis reconfirme la sélection et les preuves de source au démarrage. Elle enregistre le lien vers le rapport d’origine dans le nouveau lot.

Le cas d’usage `OriginalFileActions` applique une opération explicite à un lot terminé. Les deux opérations partagent le contrôle des preuves enregistrées et la protection des sources encore attendues dans le lot actif. `OriginalArchiveFiles` réalise la copie vérifiée et conserve un reçu local pour la restauration. `OriginalTrashFiles` demande un déplacement récupérable à la corbeille avec les API natives de Windows et de Linux. Les adaptateurs revérifient les preuves avant de retirer une source de son emplacement. Le verrou du stockage empêche un autre lot Slimdeo de démarrer pendant l’opération. [Archivage et corbeille](qualification-bilan-et-archivage.md)

L’adaptateur de l’espace de travail enregistre une preuve privée pour les temporaires de conversion. Il utilise cette preuve et les informations de vie des processus avant de récupérer un espace abandonné. Les cas douteux restent sur disque. ArchUnit impose aussi que la lecture des métadonnées de fichiers, les verrous et les manipulations de processus restent dans l’infrastructure. [Recette de reprise](qualification-reprise.md)

**Décision sur Spring Boot.** On assemble les composants par constructeurs dans `bootstrap`. Le démarrage reste lisible et le moteur se teste sans lancer JavaFX. Les performances de conversion se mesurent sur les étapes qui pilotent FFmpeg et AVM, avec l’interface réactive pendant leur exécution. Réexaminer la décision si un service indépendant ou une exigence de configuration justifie un conteneur.

**Localisation.** L’exposition résout le texte et les formats locaux avec `ResourceBundle` et `MessageFormat`, fournis par le JDK. Les cas d’usage et les outils externes remontent des motifs d’erreur indépendants de la langue. Les [traductions](traductions.md) suivent une convention de noms qui permet d’ajouter une langue avec un seul fichier.

Le [modèle métier](modele-metier.md) décrit les données et les règles qui conditionnent une première conversion.

## Progression et critères de validation

La [feuille de route](feuille-de-route.md) indique l’état des lots et leurs dépendances. Les critères ci-dessous décrivent les capacités à qualifier.

| Incrément | Critère de validation |
| --- | --- |
| Analyse locale | Sélectionner un fichier et afficher les caractéristiques lues dans le rapport XML de `ffprobe`. Les paquets utilisent le couple d’outils embarqués. Le lancement depuis les sources utilise le `PATH`. Signaler un outil absent ou une analyse en échec. [Documentation ffprobe](https://ffmpeg.org/ffprobe.html) |
| Diagnostic AV1 | Vérifier les versions des outils résolus et la présence de l’encodeur `libsvtav1` et du filtre `libvmaf`. |
| Conversion AV1 sûre à 95, 97 ou 99 | Convertir un premier profil d’entrée SDR 4:2:0 à cadence constante. Chercher un réglage sur des extraits, puis mesurer l’ensemble du fichier produit et confirmer la présence des pistes attendues. Publier uniquement si la sortie respecte la cible choisie et réduit la taille totale. Tester chaque cible avec de vrais outils sur Windows et Ubuntu. [FFmpeg et SVT-AV1](https://ffmpeg.org/general.html) · [Calcul de VMAF avec FFmpeg](https://github.com/Netflix/vmaf/blob/master/resource/doc/ffmpeg.md) |
| Aperçu et traitement d’un lot AV1 | Afficher chaque source, destination et motif de blocage. Revalider les chemins approuvés et traiter les lignes prêtes en séquence. Vérifier la répartition des résultats après un refus, une collision et une annulation. |
| Reprise et journal AV1 | Restaurer le plan, les résultats et les motifs par phase. Vérifier une coupure avant et après le lien final, l’identité de la source et de la sortie et un conflit concurrent. Récupérer uniquement les espaces de travail dont l’abandon et la propriété sont établis. Exporter les tentatives locales sans chemins ni empreintes. |
| Observation des réglages | Identifier les variantes d’encodeur et compter les mesures intégrales par source distincte et par réglage. Exposer les résultats en lecture seule et comparer les futures stratégies sur un corpus réservé avant leur activation. |
| Compatibilité courante et qualité par passage | Qualifier MP4 H.264/AAC, MOV caméra SDR et Matroska. Vérifier le signal décodé et les horloges audio. Restituer le 5e centile, la fenêtre la plus faible et un comparatif sur une même image décodée. |
| Analyse du lot et coût mesuré | Calculer une estimation à partir d’extraits dans un espace temporaire indépendant de la destination. Rapporter le temps et la taille temporaire observée par étape. Réutiliser les inspections structurelles et les références d’extraits au sein du travail. Comparer les preuves de publication avant et après. |
| Profils SDR 4:2:0 élargis | Préserver la profondeur de 8 ou 10 bits, la plage limitée ou pleine, la chrominance et les propriétés couleur. Contrôler les plans lors de la préparation des extraits et mesurer chaque image à sa profondeur native. Qualifier aussi HEVC/AAC en MP4 et VP9/Opus ou VP9/Vorbis en WebM sur le parcours complet. |
| Choix AV1 ou AV2 en MKV | Garder les choix vidéo et audio indépendants. La cible couvre AV1 + PCM, AV1 + FLAC, AV2 + PCM et AV2 + FLAC dans MKV. Valider séparément par système l’encodage AV2 par `avmenc`, le décodage, l’assemblage avec les autres pistes et la lecture du fichier obtenu. [Qualification AV2](qualification-av2.md) · [Spécification AV2 et code de référence](https://av2.aomedia.org/) · [Correspondances Matroska](https://www.matroska.org/technical/codec_specs.html) |
| Profils caméra | Encoder le 4:2:2 10 bits avec libaom et vérifier le profil AV1 Professional. Préserver le timecode et vérifier l’archive des données caméra. Figer l’empreinte de la LUT externe dans le lot et mesurer sur une référence traitée avec la même LUT. Compléter la recette sur des MP4 originaux de l’A7 V, avec lecture de la sortie et vérification des métadonnées embarquées par le boîtier. [Formats pris en charge par libaom dans FFmpeg](https://ffmpeg.org/doxygen/trunk/libaomenc_8c.html) · [Guide Sony A7 V](https://helpguide.sony.net/ilc/2540/v1/en/contents/211h_log_shoot_setting.html) |
| Mode « Sans perte vérifié » | Comparer chaque image décodée dans son format de pixels natif, tous plans compris. Contrôler le nombre, l’ordre et la chronologie des images, puis vérifier séparément les pistes et métadonnées annoncées. Afficher le gain de taille obtenu, s’il existe. [FFmpeg framehash](https://ffmpeg.org/ffmpeg-formats.html#framehash) |

Les cibles 95, 97 et 99 sont exprimées en points VMAF pour un modèle défini. L’analyse aligne les deux vidéos sur la même chronologie avant de comparer leurs images. Le résultat indique la cible choisie, le score mesuré lorsqu’il est disponible, les tailles et la cause d’un éventuel rejet. Un échantillon sert à choisir les réglages. La décision repose sur le fichier intégral.

La politique audio est figée dans le lot et portée par un choix indépendant du codec vidéo. Le moteur vérifie l’audio et la vidéo avant de produire le résultat. Le rapport et le journal portent les observations par passage lors d’une mesure intégrale. Le comparatif appelle un port de lecture après contrôle des empreintes du lot et extrait la même image décodée des deux vidéos.

L’analyse du brouillon utilise la même sélection de CRF que la conversion. Son espace de travail privé est créé sur le volume temporaire du système. La conversion crée son propre espace de travail. Elle réutilise, pendant ce seul travail, la liste des pistes, l’inspection des images de la source et les références d’extraits FFV1, lorsque l’empreinte SHA-256 et les versions de FFmpeg et ffprobe sont disponibles. L’identité de la source est contrôlée pendant le traitement et son empreinte est relue avant publication. Chaque candidat intégral passe ses propres contrôles de pistes, de chronologie, d’audio et de VMAF. Il redécode la source pour la comparaison perceptuelle.

Le rapport d’espace disque appartient au résultat de l’analyse explicite du brouillon. L’application groupe les destinations prêtes par volume observé sans créer leurs répertoires. Le domaine calcule la projection pour les profils qualifiés et le pic séquentiel des lignes couvertes, en tenant compte des sorties des lignes précédentes. L’infrastructure fournit l’espace libre et les observations de préparation. La vue présente le rapport de l’analyse courante. L’espace libre affiché est un relevé ponctuel. Le lancement applique ses propres contrôles de destination, de source et de publication. [Qualification de l’espace disque](qualification-espace-temporaire.md)

## Conservation des fichiers

L’original est ouvert en lecture seule. La conversion se déroule dans un fichier temporaire au voisinage de la destination. La publication intervient après vérification et sans écraser un fichier existant, sur les systèmes de fichiers validés. Tester qu’une annulation, un manque d’espace, une erreur d’encodeur ou une collision laissent intacts l’original et les fichiers préexistants.

Le contrôle préalable vérifie le nom de sortie et les outils, puis délègue à l’espace de travail la vérification de la destination. L’infrastructure crée un lien de test dans le répertoire temporaire privé sur le volume de sortie et ne publie le candidat qu’après vérification complète. Le résultat du contrôle préalable décrit l’état observé à cet instant. La création finale du lien refuse toujours une destination occupée.

Si la suppression de l’original est proposée ultérieurement, elle dépend d’une préférence explicite, désactivée par défaut. La désinstallation doit retirer les fichiers et réglages gérés par l’application tout en préservant les originaux et les vidéos produites.

La distribution devra qualifier l’installateur Windows 11 avec son raccourci, le paquet Ubuntu et les licences des binaires éventuellement embarqués. Vérifier l’installation et la désinstallation sur des environnements propres. [Licences et redistribution de FFmpeg](https://ffmpeg.org/legal.html)
