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

La [note de fidélité vidéo](qualite-video.md) montre comment un défaut local peut être visible malgré un score global élevé. La [recette sur une vidéo filmée](recette-video-filmee.md) complète les séquences synthétiques et consigne la provenance, la préparation, les mesures et la comparaison des images décodées.

La [recette portrait MOV et MP4](qualification-portrait-telephones.md) qualifie une sortie AV1/MKV dont les pixels restent orientés lorsque le lecteur ignore les métadonnées de rotation.

## Recette du traitement par lot

1. Importer plusieurs fichiers par le sélecteur puis un dossier avec et sans sous-dossiers. Tester également le dépôt de fichiers et de dossiers. Utiliser des noms accentués et un fichier présent dans deux imports.
2. Comparer les destinations proposées avec et sans dossier de sortie commun, puis avec la conservation des sous-dossiers. Placer un fichier existant et deux propositions de même nom. Vérifier les motifs affichés et l’absence de création de dossier pendant l’aperçu.
3. Lancer les lignes prêtes. Intercaler une source non prise en charge entre deux sources valides et provoquer la création d’un fichier à une destination pendant son encodage. Vérifier les résultats par ligne, le score sur vidéo entière, le gain de taille et les octets des originaux et de la destination concurrente.
4. Vérifier le **Bilan du lot** après conversion et après réouverture. Le graphique et sa légende distinguent les sorties présentes et conformes, les sorties indisponibles, les refus, les conflits, les erreurs, les conversions inachevées et les lignes bloquées à l’aperçu. Le gain total reprend les tailles mesurées des seules sorties encore conformes. Vérifier la lisibilité à la largeur minimale de la fenêtre.
5. Sélectionner une sortie enregistrée, un refus de qualité, un refus de taille et un conflit. Vérifier que la première phrase explique le verdict et que les tailles, mesures VMAF et chemins sont identifiés. Charger un ancien résultat aux mesures incomplètes et contrôler l’affichage des informations disponibles.
6. Interrompre un lot ayant déjà enregistré une sortie et vérifier le résultat de la ligne interrompue, des suivantes et de la sortie enregistrée. Répéter la recette d’interface en français et en anglais.

## Recette de reprise et du journal

1. Préparer deux vidéos et approuver la cible et les destinations avec un modèle de nom. Fermer puis rouvrir l’application avec des lignes en attente. Lancer la reprise et vérifier la cible et les chemins affichés.
2. Terminer de force le processus avant le lien final, puis après le lien et avant l’enregistrement du résultat. Dans le premier cas, vérifier que la reprise repart de la source revalidée. Dans le second cas, vérifier que la sortie est reconnue et que la vidéo n’est pas réencodée. Vérifier les temporaires et les empreintes des fichiers protégés. [Recette de reprise](qualification-reprise.md)
3. Tester une source modifiée et une autre vidéo apparue à la destination. Comparer les octets et vérifier que les deux cas restent distinguables dans le rapport.
4. Exporter le journal vers un nouveau CSV. Vérifier les versions, réglages, périmètres et mesures disponibles, ainsi que l’absence de chemins et d’empreintes. Tester le refus d’écraser un export. Purger les données locales et vérifier la conservation des médias et exports.
5. Ouvrir **Réglages observés** avec un journal vide, puis avec des essais antérieurs et une conversion récente. Vérifier le message de couverture, les nombres de sources distinctes et le détail du réglage. Convertir une copie aux octets identiques et vérifier le décompte d’une seule source pour le même réglage. Sélectionner les trois cibles dans ce rapport sans modifier la cible du lot. Vérifier l’export et la purge après consultation.
6. Après conversion, déplacer une sortie, remplacer une autre par un fichier de même taille et rendre un dossier de destination inaccessible. Actualiser le lot. Vérifier les statuts, le bilan du gain et les mesures historiques de chaque ligne. Remettre une sortie aux octets identiques et vérifier que le comparatif redevient disponible pour une conversion éligible.
7. Créer plusieurs lots et retrouver leurs rapports après réouverture. Tester les actions par sélection après tri et filtre, la relance liée et l’effacement d’un seul rapport ou du journal. Vérifier la préservation des sources, des sorties et des exports. [Recette de l’historique](qualification-historique.md)

## Recette de l’import récursif et de la file

1. Importer une racine d’au moins trois niveaux avec un sous-dossier illisible, une autre racine disparue, un lien, deux extensions en majuscules et un dossier de sortie imbriqué. Vérifier les compteurs, les motifs accessibles via **Voir les détails…** et la présence des vidéos saines. Annuler un inventaire puis relancer l’aperçu. Vérifier les branches retenues sur un arbre synthétique de 10 000 fichiers.
2. Sélectionner des vidéos et leur donner une cible et un mode audio différents du lot, une destination ou un suffixe spécifiques. Choisir comme destination le dossier source d’une autre vidéo du lot et vérifier que cette vidéo reste dans l’aperçu avec sa destination initiale. Vérifier les valeurs du jeton `{cible}`, les collisions et la reprise des choix après réouverture. Revenir aux réglages communs sur une autre sélection.
3. Démarrer un lot AV1, déplacer une ligne en attente, puis cliquer sur **Arrêter après cette vidéo**. Vérifier le résultat complet de celle en cours, la reprise des autres lignes dans l’ordre affiché et la stabilité des chemins, des identités et des empreintes des originaux. Répéter avec **Arrêter maintenant** et vérifier le nettoyage des temporaires et l’absence de publication pour la ligne interrompue.
4. Changer la langue depuis **Aide → Langue…** et relancer l’application. Ouvrir la fenêtre avec chaque langue livrée et vérifier en particulier les écritures chinoise et devanagari, les libellés longs, les paramètres localisés et la navigation au clavier. [Traductions](traductions.md)
5. Régler le lot à 95 et une vidéo à 99, puis lancer l’analyse sur extraits. Dans le détail de chaque vidéo, comparer la cible affichée à la cible réellement évaluée. Contrôler que le verdict et les mesures concernent les extraits. Vérifier la décision sur vidéo entière après conversion.
6. Dans une fenêtre de 760 × 660, parcourir le tableau, les réglages par vidéo et la file avec le clavier seul. Vérifier le nom de la colonne **Ordre**, l’identification des champs à la prise de focus, la disponibilité des commandes de déplacement et le retour du focus après validation ou annulation. Répéter dans une langue aux libellés longs. Consigner séparément les lecteurs d’écran effectivement testés.

La recette graphique du lot 13 sous Linux avec FFmpeg 8.1.4 a importé trois vidéos malgré un sous-dossier illisible. Le déplacement d’une vidéo en attente, l’arrêt après le fichier en cours, la réouverture et l’arrêt immédiat ont été exercés sur le même lot. À la dernière reprise, les trois sorties étaient plus petites que leurs originaux et leurs scores VMAF sur vidéo entière atteignaient respectivement 96,21, 97,64 et 96,97 pour une cible de 95. Les empreintes SHA-256 des originaux et de la sortie déjà enregistrée avant la reprise sont restées identiques.

La revue de performance sous Linux avec JavaFX 25 a comparé la reconstruction du tableau quand ses 10 000 lignes étaient sélectionnées. Avec la même arborescence synthétique de six niveaux, cette étape est passée de 3 051 à 77 ms et de 20 002 à 2 notifications de sélection. La mesure part d’un aperçu calculé et s’arrête à la sélection restaurée. L’inventaire sur disque a pris environ 0,4 s dans les deux versions.

La [recette de recherche par contenu et des premiers profils AVI/WMV](qualification-decouverte-contenu.md) couvre les vidéos renommées ou sans extension, les motifs de l’aperçu, les budgets de sondage, l’annulation et les mesures sur 10 240 fichiers.

La [recette des sorties vérifiées](qualification-sorties-verifiees.md) couvre la réouverture d’une collection, le rapprochement avec les rapports et la sélection approuvée après exclusion ou réintégration.

La [qualification de l’estimation du MKV](qualification-estimation-mkv.md) couvre l’analyse explicite, les plages de taille et les contrôles de publication.

La [qualification de la copie AAC](qualification-copie-aac.md) couvre le signal audio décodé, sa chronologie, les refus d’amorçage et l’extension de l’estimation aux profils vérifiés.

La [recette des collections de dossiers](qualification-collections.md) couvre leur réouverture après redémarrage, la protection des définitions et la découverte explicite depuis l’aperçu.

## Recette des réglages par sélection

La [recette de l’inventaire du brouillon](qualification-inventaire-brouillon.md) couvre le recalcul, l’actualisation et le modèle de nom propre à une sélection. Elle donne les mesures sur le corpus de recherche par contenu.

1. Préparer A avec une cible de 99 points, FLAC et un rendu par LUT. Préparer B avec une cible de 95 points, PCM et son rendu d’origine. Donner des dossiers distincts à A et B. Ajouter C, puis sélectionner seulement A et B. Vérifier les états de chaque champ, notamment **Valeurs différentes**. Choisir un suffixe commun et appliquer. Comparer les recettes et les chemins avant et après. Seuls les noms de sortie de A et B doivent porter le nouveau suffixe. Répéter en annulant le dialogue et après un tri et un filtrage du tableau.
2. Sélectionner A et rétablir uniquement son audio sur le réglage commun. Modifier l’audio du lot dans le brouillon. Vérifier que A suit cette valeur et que B utilise toujours PCM. Tester aussi une valeur explicite identique à la valeur commune, puis changer le réglage du lot pour confirmer que le choix explicite prime. Vérifier les réglages et destinations effectifs dans le détail, le jeton `{cible}` dans le nom et le signalement d’un conflit avant le lancement.
3. Avec de vrais outils FFmpeg, analyser sur extraits, puis lancer un lot issu de la sélection corrigée. Vérifier les cibles et recettes affichées ainsi que les flux audio obtenus. Arrêter après un résultat publié, fermer, rouvrir et reprendre le lot. Comparer ses recettes et chemins approuvés, les mesures intégrales VMAF et le gain de taille. Vérifier les empreintes SHA-256 des originaux et d’une destination occupée. Ouvrir aussi un état de lot créé par la version précédente et vérifier ses recettes spécifiques, ses chemins et son ordre.
4. À 760 × 660, utiliser le dialogue au clavier. Vérifier l’ordre de tabulation, les noms et états accessibles, le focus au retour au tableau, les libellés longs et la lisibilité de l’état mixte. Exécuter le contrôle des douze catalogues et consigner les essais graphiques et les lecteurs d’écran effectivement utilisés.
5. Mesurer l’actualisation de l’aperçu après la modification d’un seul champ sur un lot de 10 000 lignes sélectionnées. Consigner le volume, le poste, le périmètre chronométré et le temps observé. Vérifier que la sélection est rétablie et que les réglages effectifs de plusieurs lignes correspondent à leurs choix.

Sur Debian 13 avec JavaFX 25.0.2 sous Xvfb et neuf processeurs logiques accessibles sur un hôte AMD EPYC 9V74, cinq passages après un essai d’échauffement donnent une médiane de 606 ms sur `e89bab9` (559–630 ms) et de 647 ms avec la correction (589–675 ms). Le lot de 10 000 fichiers synthétiques sur `tmpfs` est préparé par le véritable écran. La mesure commence à **Appliquer** et se termine quand l’aperçu du nouveau suffixe et la sélection complète sont de nouveau disponibles. Elle inclut la temporisation de 250 ms. Sur la révision de référence, l’édition remplace les recettes et dossiers de A et B. Avec la correction, chaque vidéo conserve ses choix et les 10 000 lignes sont sélectionnées après le rafraîchissement.

## Recette des formats et des passages

1. Convertir un MP4 H.264/AAC avec amorçage et remplissage AAC en fin de piste, un MOV H.264/PCM avec un décalage audio volontaire et un MKV avec FLAC 7.1. Vérifier le codec de sortie, les valeurs décodées, l’ordre des canaux et la synchronisation. Comparer les octets des originaux et remesurer le VMAF intégral des sorties plus petites.
2. Faire varier le contenu ou la chronologie d’une piste candidate. Vérifier le refus de publication. Vérifier le motif pour un profil HDR 10 bits hors du périmètre actuel.
3. Vérifier le 5e centile et la fenêtre la plus faible avec une série connue et une mesure FFmpeg. Ouvrir le comparatif dans les deux langues. Contrôler que la même image est affichée des deux côtés et qu’un fichier modifié depuis la conversion empêche le comparatif.
4. Convertir un MP4 H.264 et PCM avec une piste `tmcd`. Vérifier le tag de timecode du MKV et contrôler les paquets et la configuration d’origine dans l’archive ZIP. Vérifier la conservation de la piste `rtmd` et de la boîte Sony `nrtm` sur un extrait caméra. Tester la reconstitution de l’archive fractionnée et les refus d’une piste additionnelle non reconnue ou d’une archive modifiée.
5. Convertir des sources SDR 4:2:0 en pleine plage et en 10 bits, dont un échantillon 3840 × 2160 à 50 images/s. Vérifier les plans des extraits, la profondeur et la plage de l’AV1 décodé, puis le compte d’images comparées sur le fichier entier. Un changement de profondeur ou de plage doit bloquer la publication. La recette du paquet convertit aussi une source FFV1 10 bits en pleine plage avec les outils embarqués.
6. Convertir un HEVC/AAC en MP4 et des VP9/Opus et VP9/Vorbis en WebM. Vérifier le gain de taille, la qualité intégrale, la piste audio attendue et l’empreinte des originaux.
7. Convertir une source H.264 4:2:2 10 bits avec libaom. Confirmer le profil AV1 Professional, le 4:2:2 et les 10 bits au décodage. Refaire la conversion avec une LUT 3D externe non neutre. Comparer la sortie à une référence traitée avec cette LUT et vérifier le rendu Rec.709. Contrôler l’empreinte de la LUT à la reprise et vérifier le refus de publier si elle a changé. Comparer les empreintes des fichiers source et des destinations préexistantes.
8. Soumettre au vérificateur des candidats AV1 désaturés qui restent au-dessus de 99 VMAF. Vérifier le rejet indépendant de la couleur, le comptage des images et le motif affiché. Vérifier qu’un rapport de comparaison incomplet bloque la publication et que la reprise relit le motif et les mesures connues. [Recette de chrominance](qualification-chrominance.md)

## Recette du diagnostic des passages courts

1. Rejouer la mire documentée avec FFmpeg et ffprobe épinglés. Vérifier la cible, la moyenne, le 5e centile, l’intervalle le moins bien noté et les deux verdicts de la mire. Le comparatif du cas admissible doit ouvrir une image de la seconde floutée. Comparer les empreintes des fichiers protégés. [Reproduction de référence](qualite-video.md#ce-que-le-score-permet-de-conclure)
2. Dans le bilan, sélectionner une sortie vérifiée et repérer le passage, son horodatage et le rôle de cette mesure. Ouvrir le comparatif au clavier. Répéter depuis l’historique après restauration d’un lot antérieur. Vérifier le retour du focus, le motif si une comparaison devient indisponible et le maintien du verdict enregistré.
3. Sélectionner une estimation sur extraits, puis un résultat de conversion sur vidéo entière. Repérer le périmètre de chaque mesure et contrôler la disponibilité du passage et du comparatif. Vérifier le comportement sur une ancienne preuve qui ne contient pas les statistiques locales.
4. Répéter à 760 × 660 en français et dans une langue aux libellés longs. Contrôler les noms accessibles, le focus et la lisibilité de l’horodatage. Lancer les tests des douze catalogues.
5. Rejouer le banc sur les sources de réglage, puis sur les sources réservées avec les critères préalablement fixés. Conserver les effectifs par type de défaut, le coût des mesures et les limites de l’essai. [Corpus et critères](qualification-passages-courts.md)

La recette graphique Linux sous Xvfb a ouvert le comparatif de la mire synthétique encodée par FFmpeg au clavier depuis le bilan actif et l’historique, à 760 × 660 en français, allemand et polonais. Elle a contrôlé l’intervalle dans le nom accessible, la fermeture avec Échap et le refus de comparer une sortie remplacée après l’ouverture du bilan. Les attributs JavaFX et le clavier ont été exercés. La lecture par un lecteur d’écran reste à qualifier.

## Recette de la progression

Observer une conversion assez longue pour distinguer l’encodage et la comparaison VMAF. Contrôler que la barre affiche une activité pendant les contrôles sans mesure directe, puis un pourcentage d’images traitées pour la phase mesurée. Vérifier que le compteur reste un nombre de vidéos du lot. Annuler pendant l’encodage et contrôler l’original, l’absence de publication et le retrait des fichiers temporaires.

## Recette du maintien en activité

Vérifier la préférence désactivée au premier lancement, l’état réel pendant l’opération et la libération après tous les modes d’arrêt et de reprise. Relever séparément le cycle de vie du lot, la demande dans l’API système et le comportement physique de la veille. [Recette Windows et Ubuntu](qualification-maintien-activite.md)

## Recette de l’analyse et des coûts

1. Importer plusieurs vidéos, dont une entrée avec une destination occupée, un format de pixels incompatible et un doublon. Lancer **Analyser le lot**. Vérifier le verdict de chaque ligne dans **Analyse sur extraits** et le conflit dans **État de la sortie**. Vérifier les scores, la taille vidéo estimée hors audio, les coûts ou le format de pixels détecté dans le détail de la ligne. Vérifier les octets des fichiers source et l’absence de création ou de modification au chemin de destination. Modifier le réglage pour effacer les anciens résultats, relancer et exercer l’annulation au clavier.
2. Convertir depuis le même brouillon. Vérifier le VMAF sur toute la vidéo, le gain de taille et les protections usuelles. Recharger le lot et vérifier que les durées et tailles observées sont encore lisibles. Un ancien rapport peut ne pas contenir de coûts.
3. Comparer avant et après sur les mêmes sources, cibles et outils. Relever les verdicts, tailles, scores, images décodées, appels média, durées et espace temporaire. Une mesure de place à intervalles de 250 ms donne un maximum observé des tailles logiques des fichiers temporaires. Un pic plus bref peut échapper aux relevés. Les durées de tentatives d’un même stade sont additionnées.

[Mesures avant et après le lot 06](mesures-lot06.md)

## Construction des candidats bêta

- **Windows.** Construire le `.exe` x64 avec JDK 25, `jpackage`, WiX et le SDK Windows. L’assistant choisit sa langue au lancement, présente Slimdeo et propose de l’ouvrir à la fin. L’installateur cible le compte utilisateur et ajoute le raccourci Bureau. Le runner Windows Server 2025 x64 vérifie le cycle complet et un second runner convertit avec le même EXE sous Windows 11 Arm en émulation x64. La recette interactive sur un PC Windows 11 x64 couvre le téléchargement, SmartScreen, l’assistant, le raccourci et Applications installées. [Distribution Windows](distribution-windows.md)
- **Ubuntu 24.04.** Construire le `.deb` x64 avec JDK 25 et `jpackage`. Le paquet fournit directement l’entrée de menu et son icône. La recette CI installe le paquet exact via APT, lance la fenêtre dans une session graphique virtuelle, puis vérifie la suppression et la purge du paquet. Le contrôle sous Ubuntu Desktop couvre l’ouverture du fichier depuis **Fichiers** avec le **Centre d’applications**, l’installation et le lancement depuis le menu. [Distribution Ubuntu](distribution-linux.md)
- **Runtime et outils.** Les deux paquets embarquent Java, FFmpeg et ffprobe. La qualification isole le `PATH` de l’application et vérifie que les exécutables réellement utilisés résident dans Slimdeo. Les binaires sont identifiés par leurs empreintes. L’archive de distribution fournit les sources correspondantes. [Construction des outils vidéo](../packaging/media/README.md)

Le workflow [Packaging](https://github.com/Cernunos/Slimdeo/actions/workflows/packaging.yml) archive les installateurs effectivement testés, leurs SHA-256, les sources et les justificatifs. La recette vérifie l’empreinte de l’installateur 0.1.6 téléchargé depuis GitHub Releases, l’installe, enregistre un lot à reprendre, puis installe le candidat 0.1.7 sur le même état local. Elle reprend le lot et vérifie la conversion avec les outils privés. [Matrice des paquets](qualification-distribution.md) · [Veille sur poste](recette-veille-poste.md)

`--state-dir=<chemin absolu>` permet de qualifier et de réutiliser un dossier d’état dédié. L’état local conserve des chemins absolus pour les médias et les sorties. Fermer Slimdeo avant de copier ce dossier et garantir que ces chemins restent accessibles dans le contexte de reprise.

## Suppression du programme et des données

Sur la version actuelle, **Aide → Effacer toutes les données locales…** retire le lot, les rapports archivés et le journal du compte concerné. Dans la bêta publique 0.1.6, **Journal des essais → Effacer les données locales…** efface le lot et le journal. La recette automatisée exerce le nettoyage via le lanceur avec `--purge-local-data=<chemin absolu du reçu>`. Le fichier de verrouillage vide reste dans le dossier d’état pour assurer la coordination entre instances. Le retrait du paquet supprime les fichiers installés et les raccourcis qu’il gère. Les vidéos, les exports, les outils partagés et les traces du système ont leur propre cycle de vie.

## Recette avant distribution

1. Partir d’un système propre sans Java ni FFmpeg préinstallés. Installer le paquet avec un compte du périmètre pris en charge et ouvrir l’application depuis son raccourci.
2. Analyser et convertir un média synthétique. Vérifier l’original, la sortie, le rapport de conversion et le comportement si l’outil requis est indisponible.
   Vérifier les versions affichées et les actions proposées en français et en anglais. Tester une destination occupée, un volume sans liens physiques et un volume plein. En cas de collision créée pendant la conversion, comparer les deux fichiers existants octet par octet à leurs versions avant publication.
3. Créer un lot avec la version publique précédente et son dossier d’état par défaut. Installer la version suivante, rouvrir le lot, puis vérifier les paramètres et le parcours de conversion. Pour le `.deb`, choisir une version de paquet supérieure à celle de la version précédente et vérifier l’ordre avec `dpkg --compare-versions`.
4. Désinstaller. Vérifier la suppression des fichiers et raccourcis gérés par le paquet, le résultat de l’action de nettoyage et la conservation des vidéos et outils partagés. Réinstaller sur le même système.
5. Publier le paquet effectivement testé, son SHA-256 et les sources des outils embarqués. Conserver le commit, les versions du JDK, de JavaFX, de WiX sous Windows et des outils vidéo, le système testé, la date et les résultats. Toute reconstruction produit un nouvel artefact à qualifier.
6. Depuis une session sans authentification au dépôt, ouvrir les liens publics de téléchargement, de confidentialité, de support et de sources. Télécharger l’artefact publié et comparer son SHA-256 à celui du paquet qualifié. Pour le MSIX signé par Microsoft, contrôler le parcours depuis la fiche du Store et vérifier l’identité du produit installé, l’éditeur affiché et la version livrée. [Recette du canal Microsoft Store](distribution-windows.md#première-publication-sur-le-microsoft-store)

[Prérequis de `jpackage`](https://docs.oracle.com/en/java/javase/25/jpackage/packaging-overview.html) · [Raccourcis et icônes](https://docs.oracle.com/en/java/javase/25/jpackage/manage-installation.html) · [Suppression et purge Debian](https://www.debian.org/doc/manuals/debian-faq/pkg-basics.en.html)
