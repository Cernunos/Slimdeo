# Qualifier le candidat autonome sur poste

Exécuter la recette sur **Windows 11 x64** et **Ubuntu 24.04 Desktop x64 avec GNOME**, depuis un compte standard dédié. Employer les installateurs et les reçus de la même exécution du [workflow d’empaquetage](https://github.com/Cernunos/Slimdeo/actions/workflows/packaging.yml). Les opérations sur les données et le retour arrière s’effectuent dans un profil d’essai, avec des médias dédiés. Relever le modèle du poste ou le type de machine virtuelle, la version du système, la session graphique, la langue, le facteur d’échelle et la présence éventuelle d’autres outils vidéo. [Qualification des paquets](qualification-distribution.md)

## Paquets 0.1.7 de la PR #40

Le commit `a8bcd0067ed3f20077ae16a4306fc871d71aebee` intègre la PR #40 à `main`. Il a le même arbre Git (`da115dba1812d0c1f144f2e859f6e7cfb3fb7920`) que la révision de construction `50f37fa8f57a43cc184c1e7dba3a89bc44edad19`. Sur ces paquets, la révision de construction est celle attendue dans **À propos**, avec la version `0.1.7` et FFmpeg et ffprobe `8.1.4`. [PR #40](https://github.com/Cernunos/Slimdeo/pull/40) · [CI de main](https://github.com/Cernunos/Slimdeo/actions/runs/49130683579)

| Installateur et reçu | SHA-256 recalculé | Signature observée |
| --- | --- | --- |
| [EXE 0.1.7 x64](https://github.com/Cernunos/Slimdeo/actions/runs/49127102202/artifacts/16681588523) | `58ace4e2f3a86bf8f16b5ceb367cd5018e6d700b9730f6e4e72070306c4e63d1` | Authenticode `NotSigned`. Répertoire de certificats PE vide. |
| [DEB 0.1.7 amd64](https://github.com/Cernunos/Slimdeo/actions/runs/49127102202/artifacts/16682595391) | `41d191e605054d6f9482415390bf3961857e1988816303326f842840e2f55b88` | Archive locale sans membre de signature embarquée. |

Les octets des installateurs et les membres figurant dans chaque manifeste `SHA256SUMS` ont été contrôlés après téléchargement. Le `Slimdeo.cfg` extrait du DEB et celui de l’image Windows du même artefact confirment la révision. La lecture d’**À propos** dans la session graphique de chacun des deux postes reste à relever. La recette automatisée a exercé l’état par défaut dans un profil isolé, le retour arrière sur copie de schéma 4 avec refus `CORRUPT`, la reprise après interruption et la purge. [Recettes des paquets exacts](https://github.com/Cernunos/Slimdeo/actions/runs/49127102202)

Le rejeu du lanceur durable du DEB à 4 096 octets libres a révélé un défaut supplémentaire. Sur un tmpfs dédié de 8 Mio, deux sources valides (H.264 muet et FFV1 avec PCM) ont reçu `MEDIA_TRACKS`. Aucun MKV n’a été publié. Le marqueur de commande vide, le répertoire de travail, son témoin de propriété et sa fiche de récupération sont restés après libération du volume et nouvelle conversion. Les sources et la destination occupée ont gardé leurs empreintes. Les contrôles H.264 à zéro et 8 192 octets libres rendaient déjà `INSUFFICIENT_SPACE` et nettoyaient le volume.

Le dernier bloc disponible est pris par le marqueur de propriété. L’écriture du marqueur de lancement échoue avant le démarrage de l’outil natif et la récupération considère ensuite le fichier vide comme incertain. Le correctif retire la tentative de marqueur dont il connaît l’origine. À 4 096 octets libres, le test avec état durable confirme `INSUFFICIENT_SPACE`, l’absence de registre orphelin et la restitution du bloc. Après libération, une tentative explicite liée à la ligne publie 101 197 octets à partir de 562 581, avec un VMAF intégral de 96,883469 sur 100 images et les empreintes protégées intactes. [Banc de capacité et reprise](../tools/qualify_disk_space_linux.sh)

La paire du lot correctif doit être identifiée par son reçu, ses empreintes et sa signature. Vérifier la révision correspondante dans **À propos** et reprendre la recette des postes sur ces octets.

## Identifier les fichiers et préparer la recette

1. Récupérer les binaires du candidat, leurs reçus, les archives sources des outils, ainsi que l’EXE ou le DEB de la bêta publique 0.1.6 et son manifeste `SHA256SUMS`. Comparer les empreintes des fichiers reçus à celles de leur reçu ou manifeste. Relever la version du paquet, le SHA Git complet, l’identifiant du build, la provenance et le statut de signature. Toute signature qui modifie les octets donne un fichier à qualifier avec son propre SHA-256. [Bêta publique 0.1.6](https://github.com/Cernunos/Slimdeo/releases/tag/v0.1.6-beta.1)
2. Sous Windows, utiliser `Get-FileHash -Algorithm SHA256 -LiteralPath <EXE>` et `Get-AuthenticodeSignature -LiteralPath <EXE>`. Conserver le statut, le signataire et l’horodatage disponibles. Sous Ubuntu, utiliser `sha256sum -- <DEB>` et `dpkg-deb -f <DEB> Package Version Architecture`. Consigner séparément la vérification d’une éventuelle signature du fichier ou du canal. [Contrôle du canal EXE](distribution-windows.md#contrôle-du-canal-exe)
3. Préparer sur une autre machine les vidéos autorisées de la recette et un fichier témoin au chemin d’une sortie prévue. À VMAF 95, utiliser la vidéo filmée de la recette des paquets, la mire `ondes-qualification.mkv` pour le refus de qualité et `compact-qualification.mkv` pour le refus de gain. Prévoir un média assez long pour interrompre la conversion. Renseigner un manifeste avec nom d’essai, SHA-256, taille source, recette, cible VMAF et verdict attendu. Qualifier les mêmes fichiers sur les deux postes. [Vidéo filmée](../packaging/prepare-real-media.py) · [Générateur des deux refus](../packaging/qualification_verdicts.py)

   ```bash
   python3 packaging/prepare-real-media.py /chemin/vers/filme.mkv --ffmpeg /chemin/vers/ffmpeg
   python3 packaging/qualification_verdicts.py /chemin/vers/refus --ffmpeg /chemin/vers/ffmpeg
   ```

Générer le corpus une fois et transférer les mêmes octets. Les CI de la PR #40 ont généré leurs mires séparément. La mire compacte fait 17 277 octets sous Ubuntu et 17 226 sous Windows Server. Les empreintes de cette table identifient le corpus commun issu du rejeu du DEB exact, copié sans réencodage pour la recette sur les deux postes. La vidéo filmée est un extrait de `Elephant.webm`, par OJjnr, sous CC0 1.0. [Source du film](https://commons.wikimedia.org/wiki/File:Elephant.webm)

| Fichier | Octets | SHA-256 | Verdict attendu à 95 VMAF |
| --- | ---: | --- | --- |
| `filme-qualification.mkv` | 20 044 787 | `aeeb1a661118ed751a4c49a244ed17788602bf29741bd01d37f27bb910317b1c` | Publication et gain strict. |
| `ondes-qualification.mkv` | 15 211 838 | `01ccff2ed55cbef7f63ac4c1ef3b4948c981a30b9e4218ca09725b006f213be2` | Refus sous la cible. |
| `compact-qualification.mkv` | 17 277 | `189cb475c068d5bc15ac56782ec73be59fa34bd7011b9be2057d44dce584b472` | Refus faute de gain malgré la qualité. |
| `sortie-a-conserver.mkv` | 24 | `8f771fe5865faa77d8b1e3d6277f605720818430f3f35a7977aa262adb68a61d` | Conflit et empreinte inchangée. À placer à la destination prévue. |

Le rejeu CLI du DEB exact avec ces quatre fichiers a utilisé un compte isolé sous Debian avec la seule interface de boucle locale. Il a produit 1 091 472 octets à VMAF intégral 95,966774. Les deux refus ont donné 92,437363 et 98,039001 en VMAF intégral. Pour la mire compacte, le candidat de 57 302 octets dépassait la source. Les empreintes des trois sources et du chemin occupé sont restées identiques.

## Installation, lancement et conversion hors réseau

| Poste | Action graphique et traces à recueillir |
| --- | --- |
| Windows 11 x64 | Ouvrir l’EXE téléchargé depuis l’Explorateur avec les politiques habituelles. Relever le message SmartScreen ou le blocage éventuel et les choix de l’assistant. Lancer depuis **Démarrer** et vérifier le raccourci Bureau. |
| Ubuntu 24.04 Desktop | Dans **Fichiers**, ouvrir le DEB avec **Centre d’applications**, choisir **Installer** et noter tout dialogue d’autorisation ou blocage. Lancer depuis le menu GNOME dans la session du compte standard. Consigner séparément un éventuel essai d’installation par APT. |

1. Une fois les paquets et médias préparés, couper le réseau du seul poste d’essai avant le premier lancement sur profil vierge. Débrancher Ethernet et désactiver Wi-Fi, VPN et autres accès actifs, ou déconnecter la carte du poste virtualisé. Conserver un relevé avant le lancement et après les conversions avec les interfaces et les routes IPv4 et IPv6, par exemple `Get-NetAdapter` et `Get-NetRoute` sur Windows, `ip -brief link`, `ip route` et `ip -6 route` sur Ubuntu. Les preuves doivent montrer l’absence de route vers un réseau extérieur pendant l’essai.
2. Ouvrir **Aide → À propos** et comparer la version et la révision Git avec le reçu. Attendre la détection de FFmpeg et de ffprobe, relever leurs versions et comparer au reçu. Relever aussi l’absence d’outils externes dans le `PATH` ou leur présence éventuelle. La recette requiert une première conversion avec les exécutables installés par Slimdeo.
3. Dans l’application, convertir chaque cas du manifeste. La ligne publiée donne le score VMAF intégral, atteint la cible et produit un MKV strictement plus petit que l’original. Pour le refus qualité, relever le score intégral inférieur à la cible et constater l’absence de MKV. Pour le refus taille, relever une qualité intégrale satisfaisante et une taille candidate supérieure ou égale à la source, avec absence de MKV. La destination occupée reste identique octet pour octet. Comparer les SHA-256 des originaux et de l’occupant avant et après. Conserver le bilan, les tailles en octets et les scores avec leur portée intégrale. Rétablir la connexion après le relevé final.
4. Amener la fenêtre à sa taille minimale de **760 × 660** en unités logiques. Au clavier, accéder à **Aide → À propos**, parcourir et lire les valeurs affichées, fermer le dialogue, puis vérifier le retour du focus au parcours d’origine. Refaire le passage dans les douze catalogues si le dialogue évolue. Relever un éventuel texte tronqué, le focus visible et le nom des contrôles via l’accessibilité de la session.

## Mise à niveau, incident et retrait

Utiliser le chemin d’état normal du compte, `%LOCALAPPDATA%\Slimdeo` sous Windows et `${XDG_STATE_HOME:-$HOME/.local/state}/slimdeo` sous Ubuntu. Vérifier le chemin effectif sans option `--state-dir`. Fermer Slimdeo avant chaque copie de l’état. Le plan contient des chemins absolus, préserver leur disponibilité au cours du test. [État local et suppression](qualification.md#suppression-du-programme-et-des-données)

1. Dans la bêta 0.1.6 installée, créer un historique visible dans **Journal des essais** et un lot dont une ligne a publié et une autre reste à traiter. Interrompre cette dernière, fermer la bêta, relever l’identité du lot, les chemins, l’ordre, les recettes, les états, ainsi que les empreintes de l’original et de la sortie déjà publiée. Mettre à niveau avec le candidat identifié et rouvrir depuis le raccourci. Retrouver le journal et le même lot, puis vérifier ses lignes et leurs identités. Exercer les archives de lots sur le candidat, qui permet de les créer et de les relire.
2. Interrompre une conversion du candidat pendant l’encodage ou la vérification avec l’arrêt proposé. Refaire le scénario sur une autre sortie en terminant uniquement le processus de la session d’essai à une phase relevée. Redémarrer Slimdeo, observer les lignes publiées, interrompues et en attente, puis reprendre. Vérifier la réutilisation des identités du lot et des lignes, l’absence de nouvelle tentative pour la ligne déjà publiée, la disparition des fichiers temporaires du traitement arrêté et la protection des fichiers existants. Relever la phase et les heures avant arrêt, après redémarrage et après reprise.
3. Réinstaller le même candidat et vérifier état, historique et raccourci. Pour le retour arrière, faire deux copies fermées de l’état récent, l’une gardée comme référence, l’autre placée à l’emplacement normal d’un profil ou poste d’essai dédié. Tenter d’installer et de lancer la bêta sur la copie de travail. Consigner séparément le verdict de l’installateur et le message éventuel de lecture de l’état récent. Comparer les empreintes de l’état, des originaux et des sorties après la tentative. Réinstaller le candidat et vérifier que l’état récent reste lisible et récupérable. Garder la copie de référence disponible si la bêta modifie l’état.
4. Désinstaller via **Applications installées** sous Windows, ou le gestionnaire de paquets sous Ubuntu. Vérifier que le programme et le raccourci ont été retirés et que l’état est toujours présent. Réinstaller, rouvrir et retrouver les données. Utiliser **Aide → Effacer toutes les données locales…** avec la confirmation explicite, puis vérifier l’absence de lot, rapports et journal après redémarrage. Vérifier séparément le retrait du paquet Ubuntu par purge APT. Le fichier de verrouillage vide de Slimdeo peut rester après la purge des données. Dans tous les cas, relever les SHA-256 des vidéos, sorties et exports protégés.

## Espace et veille

- **Un seul bloc libre.** Utiliser un volume d’essai dédié à la destination. Relever la taille d’allocation et les octets utilisables par le compte avant l’essai. Rejouer avec un seul bloc libre, puis sans pression. Vérifier le motif affiché, la restitution de l’espace utilisé par le travail temporaire, l’absence de sortie après refus et les empreintes des fichiers protégés. Consigner la place effective si un seul bloc ne peut être reproduit. Le script Linux ci-dessous reproduit la pression sur des volumes tmpfs isolés. [Banc de capacité](qualification-espace-temporaire-videos-longues.md#parcours-clavier-et-reprise)

  ```bash
  tools/qualify_disk_space_linux.sh
  ```

- **Veille et réveil.** Sur matériel réel, relever la condition secteur ou batterie, le délai de veille, la demande native et la progression. Faire un contrôle au repos, puis pendant un traitement avec le maintien en activité actif. Relever une vraie transition système de veille et de réveil ainsi que l’état à la reprise. La mesure d’une demande native ou un essai en machine virtuelle peut compléter la preuve. [Protocole d’alimentation](recette-veille-poste.md)

## Relevé à joindre à la PR

Consigner la date et le fuseau, le système et le type de session, les SHA-256 des deux paquets utilisés (bêta et candidat), la provenance et la signature, puis un verdict avec sa preuve pour chaque parcours ci-dessus. Joindre les tailles, scores et empreintes des médias, les identifiants de lot et de ligne contrôlés, l’état de l’espace et les traces de veille utiles. Masquer les identifiants personnels et les chemins privés dans les copies partagées des captures et journaux.

| Vérification | Windows 11 x64 sur poste | Ubuntu 24.04 Desktop sur poste |
| --- | --- | --- |
| Installation graphique, lanceur, À propos et clavier | À observer | À observer |
| Conversion hors réseau, deux refus et protection du chemin occupé | À observer | À observer |
| Migration depuis la bêta, état par défaut et reprise | À observer | À observer |
| Réinstallation, retour arrière sur copie et purge explicite | À observer | À observer |
| Un bloc libre et veille réelle | À observer | À observer |

Lors du contrôle du 13 décembre 2026, les deux sessions graphiques cibles étaient indisponibles. La CI Windows Server 2025 x64, Windows 11 Arm et le banc Ubuntu sous Xvfb ont chacun leur périmètre et leur reçu. Un conteneur Docker Desktop peut compléter les essais Linux. Les verdicts ci-dessus demandent une session graphique du système cible et le relevé de veille demande le matériel concerné. La création de la release GitHub reste conditionnée à la réussite de la recette des deux postes sur les fichiers retenus. Le calendrier du Microsoft Store ne change rien aux essais des installateurs autonomes. Alexandre garde la décision de publication et du canal.
