# Qualification du logiciel et des paquets

## Preuves par niveau

| Niveau | Contrôles |
| --- | --- |
| Domaine | JUnit vérifie les transitions et la décision d’accepter une conversion selon les preuves obtenues. |
| Application | JUnit vérifie l’enchaînement des cas d’usage, l’annulation et les résultats d’échec avec des doubles des outils externes. |
| Architecture | ArchUnit vérifie les frontières, le sens des dépendances et l’absence de cycles. Ces tests s’exécutent dans `verify`. |
| Intégration | Des médias synthétiques passent par les vrais outils. Vérifier les pistes, la qualité, le gain, l’absence d’écrasement et l’intégrité de l’original. |
| Distribution | Installer, utiliser, mettre à jour et désinstaller le paquet exact sur chaque système cible. |

Exécuter d’abord les tests ciblés, puis `verify`. Consigner les résultats par révision et distinguer les essais planifiés des essais réalisés.

La CI exécute `verify -Dmedia.integration=true -Dav1.integration=true` sur Ubuntu 24.04 et Windows Server 2025 avec les archives FFmpeg x86-64 d’une même publication datée. Les empreintes SHA-256 sont vérifiées avant extraction. Les tests AV1 utilisent SVT-AV1 et VMAF sur de vrais médias synthétiques. La CI valide le moteur et la publication sur les systèmes de fichiers des runners. Les tests graphiques et la recette des installateurs ciblent les environnements de bureau.

## Recette du traitement par lot

1. Importer plusieurs fichiers par le sélecteur puis un dossier avec et sans sous-dossiers. Tester également le dépôt de fichiers et de dossiers. Utiliser des noms accentués et un fichier présent dans deux imports.
2. Comparer les destinations proposées avec et sans dossier de sortie commun, puis avec la conservation des sous-dossiers. Placer un fichier existant et deux propositions de même nom. Vérifier les motifs affichés et l’absence de création de dossier pendant l’aperçu.
3. Lancer les lignes prêtes. Intercaler une source non prise en charge entre deux sources valides et provoquer la création d’un fichier à une destination pendant son encodage. Vérifier les résultats par ligne, le score sur vidéo entière, le gain de taille et les octets des originaux et de la destination concurrente.
4. Interrompre un lot ayant déjà publié une sortie et vérifier le résultat de la ligne interrompue, des suivantes et de la sortie publiée. Répéter la recette d’interface en français et en anglais.

## Recette de reprise et du journal

1. Préparer deux vidéos et approuver la cible et les destinations avec un modèle de nom. Fermer puis rouvrir l’application avec des lignes en attente. Lancer la reprise et vérifier la cible et les chemins affichés.
2. Simuler une coupure avant le lien final, puis après le lien et avant l’enregistrement du résultat. Dans le premier cas, vérifier que la reprise repart de la source revalidée. Dans le second cas, vérifier que la sortie est reconnue et que la vidéo n’est pas réencodée.
3. Tester une source modifiée et une autre vidéo apparue à la destination. Comparer les octets et vérifier que les deux cas restent distinguables dans le rapport.
4. Exporter le journal vers un nouveau CSV. Vérifier les versions, réglages, périmètres et mesures disponibles, ainsi que l’absence de chemins et d’empreintes. Tester le refus d’écraser un export. Purger les données locales et vérifier la conservation des médias et exports.

## Recette des formats et des passages

1. Convertir un MP4 H.264/AAC avec amorçage et remplissage AAC en fin de piste, un MOV H.264/PCM avec un décalage audio volontaire et un MKV avec FLAC 7.1. Vérifier le codec de sortie, les valeurs décodées, l’ordre des canaux et la synchronisation. Comparer les octets des originaux et remesurer le VMAF intégral des sorties plus petites.
2. Faire varier le contenu ou la chronologie d’une piste candidate. Vérifier le refus de publication. Vérifier le motif pour un profil HDR 10 bits hors du périmètre actuel.
3. Vérifier le 5e centile et la fenêtre la plus faible avec une série connue et une mesure FFmpeg. Ouvrir le comparatif dans les deux langues. Contrôler que la même image est affichée des deux côtés et qu’un fichier modifié depuis la conversion empêche le comparatif.

## Construction et désinstallation

- **Windows 11.** Produire un `.exe` avec `jpackage` et WiX sous Windows. Vérifier le lancement par l’icône du bureau et la désinstallation depuis les applications installées. Une exécution dans WSL qualifie un environnement Linux. La recette Windows s’exécute sous Windows 11.
- **Ubuntu 24.04.** Produire un `.deb` sous Linux. Sur Ubuntu Desktop, vérifier l’installation avec APT et le lancement depuis le menu, puis tester `apt remove` et `apt purge`. La purge couvre les fichiers gérés par le paquet. Si l’application conserve des données dans le dossier utilisateur, prévoir un parcours de désinstallation complète qui les nettoie dans le contexte du compte utilisateur puis déclenche le retrait du paquet.
- **Pour les deux systèmes.** Embarquer le runtime Java. Vérifier la détection et la version de chaque outil vidéo. Documenter ceux que le paquet embarque et ceux qu’il utilise sur la machine.

La désinstallation complète devra retirer les composants, les raccourcis et les données de l’application pour le compte concerné. Le nettoyage cible les réglages, journaux, caches et temporaires que l’application gère. Les vidéos, les exports et les outils partagés restent accessibles. Les traces gérées par le système d’exploitation sont hors du contrôle de l’application.

## Recette avant distribution

1. Partir d’un système propre sans Java préinstallé. Installer le paquet avec un compte du périmètre pris en charge et ouvrir l’application depuis son raccourci.
2. Analyser et convertir un média synthétique. Vérifier l’original, la sortie, le rapport de conversion et le comportement si l’outil requis est indisponible.
   Vérifier les versions affichées et les actions proposées en français et en anglais. Tester une destination occupée, un volume sans liens physiques et un volume plein. En cas de collision créée pendant la conversion, comparer les deux fichiers existants octet par octet à leurs versions avant publication.
3. Tester la mise à jour dès qu’une version précédente existe. Vérifier les paramètres et le parcours de conversion après mise à jour.
4. Désinstaller. Vérifier la suppression des fichiers et raccourcis gérés par le paquet, le résultat de l’action de nettoyage et la conservation des vidéos et outils partagés. Réinstaller sur le même système.
5. Publier le paquet effectivement testé et son SHA-256. Conserver le commit, les versions du JDK, de JavaFX, de WiX sous Windows et des outils vidéo, le système testé, la date et les résultats. Toute reconstruction produit un nouvel artefact à qualifier.

[Prérequis de `jpackage`](https://docs.oracle.com/en/java/javase/25/jpackage/packaging-overview.html) · [Raccourcis et icônes](https://docs.oracle.com/en/java/javase/25/jpackage/manage-installation.html) · [Suppression et purge Debian](https://www.debian.org/doc/manuals/debian-faq/pkg-basics.en.html)
