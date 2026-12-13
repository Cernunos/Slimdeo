# Collections de dossiers

1. Ajouter des dossiers dans l’ordre souhaité. Choisir **Inclure les sous-dossiers** et **Chercher par contenu**, puis enregistrer les dossiers importés sous « Été à Nantes » depuis **Collections…**. Recommencer avec « Noël en famille » et d’autres options. Une collection contient les dossiers importés et leurs options de parcours. Les fichiers ajoutés seuls et les résultats du scan appartiennent au brouillon.
2. Fermer puis relancer Slimdeo. Ouvrir le gestionnaire au clavier, vérifier les deux noms et afficher le détail de chaque définition. Sélectionner une collection et l’ouvrir. Le brouillon prend ses dossiers et options de découverte. Les réglages communs de conversion et de sortie affichés dans le brouillon s’appliquent aux vidéos découvertes.
3. Modifier les sources entre deux ouvertures. Ajouter, supprimer, renommer et remplacer des vidéos au même chemin. Exercer des racines imbriquées, une branche inaccessible ou déplacée, les liens et jonctions et les alias de chemins Windows. Vérifier les lignes reconnues, les doublons, les motifs de refus et l’ordre des dossiers. Annuler un parcours ou ouvrir une autre collection avant sa fin. Le résultat de la tâche remplacée doit rester indisponible pour l’approbation.
4. Renommer une définition, puis retirer l’autre. Vérifier les noms après redémarrage et les empreintes des médias, des sorties et du lot enregistré. Sous un répertoire d’état de test, présenter un document illisible et interrompre une écriture du fichier temporaire. Vérifier le message d’erreur et l’intégrité du document précédemment publié.
5. À 760 × 660, contrôler l’accès au gestionnaire, les noms et détails accessibles, les confirmations, le retour du focus et les actions au clavier dans les douze langues. Exercer le parcours complet avec une langue aux libellés longs.

Le verrou de l’état local couvre les opérations de collection. La version 1 du document `collections.properties` contient un identifiant stable par collection, le nom, les chemins ordonnés et les deux options de découverte. Les noms sont uniques après normalisation Unicode et comparaison sans distinction de casse. Le stockage relit le document avant chaque modification. Le fichier temporaire est synchronisé avant le remplacement atomique du document.

## Banc de 10 240 fichiers

Utiliser Java 25 et les outils vidéo qualifiés. Reconstituer l’arbre avec le générateur du lot 08b, ou reprendre le dossier synthétique créé par ce générateur. Configurer le `ffprobe` embarqué dans le DEB du lot 08b pour la mesure. [Corpus et limites de découverte](qualification-decouverte-contenu.md)

```bash
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
mkdir -p target/benchmark-tools
javac -cp target/classes -d target/benchmark-tools tools/MeasureContentDiscovery.java tools/MeasureDraftInventory.java tools/MeasureCollectionOpening.java
java -cp target/classes:target/benchmark-tools MeasureContentDiscovery /chemin/vers/un/nouveau-dossier
java -Dslimdeo.media.dir=/chemin/vers/media -cp target/classes:target/benchmark-tools MeasureCollectionOpening /chemin/vers/le/dossier-rejoué
```

Le banc ouvre une définition sous un nom, vérifie la découverte fraîche, puis applique sept éditions à périmètre identique. Un arbre distinct sature le budget de 256 sondes. Trois interruptions mesurent le délai d’annulation pendant un sondage natif actif. Le chronométrage couvre le stockage local et le planificateur selon la phase. La recette interactive couvre séparément le redémarrage de l’application, le délai de regroupement des éditions et le rendu JavaFX.

## Mesures observées

Debian 13.7 x64, Xeon 8370C, ext4 et Temurin 25.0.5.1+2-LTS. Le corpus de 10 240 fichiers a été reconstruit avec le générateur du lot 08b et le même FFmpeg de test épinglé. Le `ffprobe` 8.1.4 est celui du DEB final du lot 08b. Après une chauffe, cinq ouvertures donnent les valeurs suivantes.

| Phase | Médiane et étendue | Travail par opération |
| --- | ---: | --- |
| Lecture des définitions | 0,524 ms [0,456–0,939] | 0 parcours, 0 sonde |
| Ouverture explicite | 1 629,221 ms [1 524,625–1 803,635] | 1 parcours, 192 sondes, 240 lignes dont 144 prêtes |
| Recalcul, sur les 35 éditions | 8,890 ms [5,483–21,631] | 0 parcours, 0 sonde |

Une lecture dans une JVM distincte a ouvert le document de définitions sans événement d’ouverture ni d’accès aux 73 dossiers surveillés par inotify. Le contrôle positif a détecté une lecture du dossier racine. Cette mesure porte sur la lecture de l’état local.

L’ouverture saturée prend 2 328,364 ms et conserve 270 lignes, dont 256 reconnues. Son recalcul prend 7,309 ms avec les mêmes résultats partiels et zéro nouvelle sonde. Lors des trois annulations, le dernier progrès affichait 1 078 fichiers et 19 vidéos. Le planificateur s’arrête en 1,904 ms de médiane [1,204–2,341] et la sonde en 2,285 ms [1,373–3,778]. La définition enregistrée reste identique.
