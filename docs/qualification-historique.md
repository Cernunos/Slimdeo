# Qualification du bilan et de l’historique des lots

## Scénarios automatisés

La recette utilise le stockage local, les contrôles de chemins et la publication par lien de Slimdeo dans un répertoire de test isolé. Les doubles de l’encodeur, du vérificateur et des actions du bureau permettent de déclencher les états voulus. Le build normal couvre la qualité des vidéos effectivement décodées par FFmpeg.

| Scénario | Résultat attendu |
| --- | --- |
| Traiter plusieurs lots puis recréer le contrôleur | Le lot actif et chacun des rapports conservés restent accessibles. Les verdicts et les preuves des anciens lots sont toujours lisibles. |
| Lire un état antérieur aux identifiants de lignes | Chaque ligne reçoit le même identifiant lors de deux ouvertures. Le rapport archivé garde cet identifiant et son verdict. |
| Ouvrir une sortie depuis un rapport puis remplacer son fichier | Le port du bureau reçoit le chemin approuvé pour la sortie conforme. Le contrôle au moment de l’action empêche l’ouverture du fichier de remplacement. |
| Relancer une sélection dans un ordre différent de celui du lot | Seules les lignes sélectionnées alimentent le nouvel aperçu. Leur rapport d’origine reste disponible après traitement. |
| Modifier une source après avoir préparé sa relance | L’approbation est refusée avant encodage. La sortie auparavant déplacée et le rapport d’origine restent accessibles. |
| Occuper une destination corrigée après approbation | La ligne se termine en conflit. L’empreinte du fichier arrivé entre-temps et celle de la source restent identiques. |
| Effacer un rapport archivé, puis effacer le journal technique | Chaque commande retire les données qui lui correspondent. Le lot actif, les rapports non sélectionnés, les vidéos et les fichiers exportés restent disponibles. |

```shell
./mvnw -Dtest=BatchHistoryIntegrationTest test
```

Sous Windows, exécuter `.\mvnw.cmd "-Dtest=BatchHistoryIntegrationTest" test`.

Les cinq tests ciblés du moteur et du stockage ont réussi sous Linux sur ext4 avec Java 25. L’ouverture du bureau emploie un adaptateur de test qui enregistre les chemins remis par le moteur.

## Parcours de bureau

1. Traiter un lot avec des noms accentués, une conversion réussie et une destination occupée. Vérifier la lisibilité du bilan à la taille minimale en français et en anglais.
2. Trier et filtrer les lignes du bilan. Ouvrir une sortie conforme et son dossier. Déplacer ou remplacer la sortie puis revérifier sa disponibilité. Vérifier que l’action porte sur la ligne sélectionnée.
3. Sélectionner une ou plusieurs lignes à relancer. Vérifier les sources, les options préremplies et les chemins corrigés dans l’aperçu. Annuler une première fois. Confirmer ensuite le nouvel aperçu et vérifier les empreintes des fichiers protégés.
4. Ouvrir un ancien rapport et revenir au lot actif. Quitter Slimdeo et le relancer. Vérifier que le rapport et ses mesures restent consultables après la relance.
5. Supprimer un rapport de l’historique après confirmation, puis revenir au lot actif et consulter le journal des essais. Vérifier que l’action n’affecte que le rapport choisi.
