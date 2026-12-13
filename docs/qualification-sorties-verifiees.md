# Sorties déjà vérifiées dans l’aperçu

1. Importer un dossier contenant `source.mkv`. Enregistrer la collection puis convertir à 97 points VMAF en écrivant à côté de la source. Vérifier la publication de `source-av1.mkv`. Ouvrir à nouveau la collection. La colonne **Sortie antérieure** identifie la sortie encore présente. Le détail explique la correspondance par chemin, taille et SHA-256. La ligne originale conserve son diagnostic de destination occupée.
2. Sélectionner la sortie au clavier et utiliser **Sorties vérifiées → Écarter les sorties vérifiées**. Vérifier la position, la destination proposée, les réglages et l’état **Écartée**. Choisir **Réinclure les lignes écartées** dans le même menu. Vérifier le retour du focus au tableau et l’annonce du motif dans le détail accessible.
3. Écarter la sortie de nouveau. Approuver le lot avec un autre média admissible. Vérifier que la ligne écartée reste dans le rapport et ne figure pas dans l’ordre d’exécution. Comparer les empreintes des originaux, de la première sortie et d’une destination occupée entre l’aperçu et le lancement. Exercer le refus d’une cible intégrale manquée et d’un fichier de taille égale.
4. Actualiser après remplacement à taille égale, déplacement, suppression, retrait ou ajout d’un rapport. Vérifier que les fichiers sans correspondance ne portent pas la marque. Confronter plusieurs publications au même chemin et un rapport sans preuve complète. Exercer l’annulation et le remplacement d’un aperçu par une autre ouverture. Vérifier l’indisponibilité de l’approbation pour la tâche abandonnée.

## Règles de rapprochement

La découverte fraîche collecte les preuves des publications enregistrées dans le lot actif et les archives locales. La projection consulte les métadonnées des rapports sous le verrou local, puis relâche le verrou avant de lire les médias. Elle ignore les sorties au stade préparé et les rapports en cours de retrait. Les preuves valides restent utilisables en présence d’une archive illisible, avec un avis de lecture partielle.

Le planificateur rapproche les chemins découverts, y compris les chemins canoniques des fichiers directs, de ceux enregistrés. Une lecture intégrale a lieu seulement si la taille observée correspond également. Plusieurs empreintes publiées pour un même chemin et une même taille sont comparées à une seule lecture du chemin candidat. Le fichier et son dossier parent sont contrôlés autour de la lecture. Un fichier inaccessible, redirigé ou modifié pendant la vérification ne reçoit pas la marque. Un simple suffixe `-av1` est sans effet.

L’inventaire du brouillon mémorise les correspondances jusqu’à une nouvelle découverte. Les éditions de réglages et de sélection utilisent les observations déjà collectées. Le planificateur conserve le contrôle d’identité courant et bloque les lignes dont les attributs ont changé. **Actualiser l’aperçu** relit les rapports et les empreintes ciblées. Cette action est aussi nécessaire pour détecter les modifications en place qui préservent les attributs suivis. Une copie déplacée reste une ligne ordinaire. Le coût des lectures dépend du nombre et de la taille cumulée des candidats issus des rapports. Le banc ci-dessous mesure un corpus local et de petites sorties synthétiques.

La sélection est propre au brouillon. Une sortie confirmée reste proposée par défaut. Quand l’utilisateur l’écarte, les autres diagnostics restent visibles, les collisions entre lignes admissibles sont recalculées et la ligne écartée est absente de l’exécution. Le plan durable emploie la version 6 uniquement s’il enregistre ce nouveau motif. Les formats précédents restent lisibles. Un exécutable antérieur peut refuser un rapport qui contient ce motif.

## Reproduction avec FFmpeg

```bash
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
```

Le test `Av1ConversionIntegrationTest` publie une vidéo de 100 images, ouvre la collection avec la preuve du lot actif puis avec celle de l’archive, et enregistre la sélection approuvée. Le test ciblé et les deux tests d’inadmissibilité utilisent les outils qualifiés décrits dans [la recette commune](qualification.md).

Sur `main` à `8e05279`, la sortie publiée passait de 689 603 à 114 107 octets et atteignait 97,751052 points VMAF. La réouverture proposait `source-av1-av1.mkv` et signalait la destination de `source.mkv` occupée. Après changement, la réouverture confirme la sortie. Une fois la ligne écartée, le second traitement publie uniquement le nouveau média admissible, à 97,751052 points sur les 100 images. La destination occupée arrivée après l’aperçu reste inchangée. Les empreintes des originaux et de la première sortie restent identiques. Les tests de refus couvrent 0 point VMAF malgré une taille de 1 980 octets, puis 99,948568 points avec la taille source intacte à 113 120 octets.

## Banc de 10 240 fichiers

Utiliser Java 25 et le même `ffprobe` 8.1.4 issu du DEB du lot 08b. Reprendre le dossier créé par `MeasureContentDiscovery` selon [la recette du corpus 08b](qualification-decouverte-contenu.md#mesures-sur-10-240-fichiers).

```bash
mkdir -p target/benchmark-tools
javac -cp target/classes -d target/benchmark-tools tools/MeasureContentDiscovery.java tools/MeasureDraftInventory.java tools/MeasureCollectionOpening.java tools/MeasureVerifiedOutputs.java
java -Dslimdeo.media.dir=/chemin/vers/media -cp target/classes:target/benchmark-tools MeasureVerifiedOutputs /chemin/vers/le/dossier-rejoué
```

Le banc utilise les fichiers du corpus et injecte des rapports synthétiques dans le stockage local avec des empreintes réellement calculées. Le même arbre contient des sorties confirmées du lot actif et d’une archive, deux preuves au même chemin, un remplacement de même taille, un changement de taille, un chemin déplacé, un rapport sans fichier, une ligne au stade préparé et un chemin exclu par le réglage de sortie. La preuve FFmpeg de publication est exercée séparément.

Debian 13.7 x64, Xeon 8370C, ext4 et Temurin 25.0.5.1+2-LTS. Une première ouverture chauffe le banc avant les cinq mesures. Les durées incluent les accès au stockage local et les sondes natives, avec des tests locaux simultanés.

| Phase | Médiane et étendue | Travail par opération |
| --- | ---: | --- |
| Lecture des définitions et initialisation du planificateur | 1,271 ms [0,652–9,381] | 0 parcours, 0 sonde, 0 empreinte |
| Ouverture explicite | 3 445,054 ms [3 008,859–4 485,912] | 1 parcours, 10 240 fichiers, 192 sondes, 3 fichiers hachés, 46 167 octets, 240 lignes dont 144 prêtes et 2 sorties confirmées |
| Recalcul, sur les 35 éditions | 16,277 ms [6,056–82,881] | 0 parcours, 0 sonde, 0 empreinte |
| Annulation du planificateur, sur trois ouvertures interrompues | 1,425 ms [1,152–19,564] | Dernier progrès à 1 078 fichiers et 19 vidéos |
| Arrêt de la sonde active, sur les mêmes ouvertures | 1,544 ms [0,917–15,862] | Interruption d’une sonde native |

L’exclusion puis la réinclusion conservent les 240 lignes et leur ordre, sans nouveau parcours, sonde ni empreinte. La lecture instrumentée a confirmé 46 167 octets sur la pile de hachage de trois chemins admissibles et zéro octet au démarrage et pendant les sept éditions. Elle a été réalisée en dehors des mesures de temps. Dans une JVM distincte, une projection des seuls rapports a produit neuf événements d’accès ou d’ouverture sur l’état local et zéro sur le dossier des médias. La lecture témoin a produit deux événements sur le média.

Le scénario saturé conserve 270 lignes avec 256 sondes. Il effectue une vérification d’empreinte sur 15 389 octets et garde une sortie confirmée. L’ouverture prend 3 720,003 ms. L’exclusion de la sortie dans ce résultat partiel prend 7,152 ms et réutilise l’inventaire. Le test applicatif injecte aussi une interruption pendant le contrôle d’empreinte. Une mesure complémentaire, sur un candidat local de 512 Mio et trois interruptions du calcul SHA-256 en cours, donne 0,165 ms [0,159–0,285] entre l’interruption et la sortie du planificateur. Ces mesures locales ne couvrent pas les délais d’une lecture bloquée par un système de fichiers distant.

## Clavier et accessibilité

Le parcours JavaFX a été exercé avec Robot sous Xvfb à 760 × 660 dans les douze catalogues `fr`, `de`, `en`, `es`, `it`, `cs`, `hi`, `hu`, `nl`, `pl`, `ro` et `zh-CN`. Il vérifie l’accès clavier au menu, le libellé et l’aide accessibles, la ligne confirmée, la sélection multiple, l’exclusion, la réinclusion et le retour du focus au tableau. Les parcours approfondis français et allemand exercent aussi le diagnostic de collision, l’actualisation après remplacement à taille et date identiques, le retrait du rapport et l’approbation indisponible après annulation ou remplacement.
