# Qualification de la reprise du lot

## Arrêt forcé du processus

Le test `LocalBatchCrashTest` lance un second processus Java avec le stockage, le moteur de lot et la publication par lien physique de Slimdeo. Il utilise un petit original synthétique et des mesures vidéo déterministes pour placer la coupure de manière reproductible. Les tests d’intégration FFmpeg complètent cette recette pour la qualité des vidéos effectivement décodées.

Le processus enfant signale qu’il a atteint le point de coupure, puis attend sur son entrée standard. Le processus de test le termine de force. L’état `RUNNING` ou `PREPARED` de la ligne est sur disque et son temporaire est encore présent. À la réouverture, Slimdeo doit réconcilier la sortie et récupérer le seul espace de travail authentifié.

| Coupure et action éventuelle | Résultat attendu à la réouverture |
| --- | --- |
| Pendant l’encodage | Ligne interrompue, cible conservée et reprise explicite possible. |
| Immédiatement avant le lien final | Ligne interrompue, cible conservée et reprise explicite possible. La reprise produit une seule sortie après réencodage. |
| Immédiatement après le lien final | Sortie publiée reconnue par sa preuve, empreinte identique et aucun nouvel encodage. |
| Avant le lien final puis destination occupée par un tiers | Conflit durable et empreinte du fichier tiers intacte. |

Chaque cas vérifie le retrait du temporaire de la conversion, les empreintes de l’original et de l’export antérieur, ainsi que la conservation d’un autre dossier de travail dont le nom ressemble à celui de Slimdeo. Les chemins de la recette résident dans un répertoire temporaire dédié. Le test écrit le nom du système et le type de volume dans le rapport Maven.

La récupération s’en tient aux espaces de conversion enregistrés dans le registre privé et dont les processus ont quitté. Un espace sans preuve, redirigé ou potentiellement utilisé reste en place. Lorsque le fournisseur Java ne donne pas accès à des handles de répertoire sécurisés, comme sous Windows, la récupération après coupure s’en tient aux espaces sans sous-dossiers. Une coupure pendant les extraits peut donc laisser des temporaires qui ne seront pas récupérés automatiquement.

```shell
./mvnw -Dtest=LocalBatchCrashTest test
```

Sous Windows, exécuter `.\mvnw.cmd "-Dtest=LocalBatchCrashTest" test`. La CI exécute la recette dans son `verify` ordinaire. Le [test de coupure](../src/test/java/io/github/cernunos/slimdeo/infrastructure/files/LocalBatchCrashTest.java) décrit les assertions exécutées.

Le 12 décembre 2026, les quatre scénarios ont réussi sous Linux sur ext4 et sur tmpfs. Dans chaque passage, le registre d’état et la destination étaient sur le même volume. Pour reproduire la recette sur un volume choisi, transmettre à la JVM de test `-DargLine=-Djava.io.tmpdir=<répertoire-existant>`. Le type de volume indiqué par le test confirme l’emplacement utilisé.

## Perte d’alimentation

L’arrêt forcé du seul processus Java laisse le système d’exploitation et le volume actifs. La persistance des dernières écritures après une perte d’alimentation dépend aussi du système de fichiers, du montage, des barrières de synchronisation et des caches du stockage.

Slimdeo demande la synchronisation du candidat avec `FileChannel.force(true)` avant de créer le lien et celle des fichiers d’état avant leur renommage atomique. Le contrat Java porte sur les mises à jour du fichier effectuées par le canal. Sous Linux, la persistance du nom dans le répertoire parent demande une synchronisation propre au répertoire. À la réouverture, Slimdeo contrôle les preuves disponibles sur le volume. [Java SE 25 `FileChannel.force`](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/nio/channels/FileChannel.html#force(boolean)) · [Manuel Linux `fsync`](https://man7.org/linux/man-pages/man2/fsync.2.html)

La qualification après perte d’alimentation reste à mener sur des volumes jetables ext4 et NTFS, avec état et sortie sur un même volume puis sur deux volumes. Consigner le montage, la configuration de cache et le type exact de coupure. Un arrêt brutal d’une machine virtuelle permet de tester la perte du noyau invité. La perte d’alimentation du stockage physique demande un essai dédié.

1. Préparer les empreintes des originaux, des sorties existantes et des exports depuis le dispositif de qualification.
2. Déclencher la coupure avec un signal externe aux volumes d’essai, pendant l’encodage, avant le lien final, après le lien et après l’écriture du verdict.
3. Après rétablissement du système, contrôler l’état du lot et les empreintes avant une reprise explicite. Consigner tout cas où la dernière décision ou la disponibilité affichée diffère de l’état observé avant la coupure.
4. Vérifier la préservation des originaux, des exports et de toute destination occupée. Contrôler que seuls les temporaires authentifiés sont supprimés.
