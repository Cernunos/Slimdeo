# Modèle métier de la conversion

L’analyse expose `VideoInfo`, une vue en lecture des propriétés du fichier. `PublicationPolicy` implémente la décision métier à partir de `QualityTarget` et `PublicationEvidence`. `ConvertAv1` choisit un réglage, encode une sortie temporaire, obtient les preuves et applique cette décision. Les paramètres FFmpeg et les opérations sur les fichiers relèvent des adaptateurs.

## Données d’une conversion

| Objet | Données et rôle |
| --- | --- |
| Source analysée | Fichier choisi, identité observée, taille en octets, piste vidéo, piste audio éventuelle. La description vidéo contient les dimensions, le format de pixels, la couleur et la chronologie nécessaires aux contrôles. |
| Demande de conversion | Source, destination, codec choisi et cible de qualité. Une cible perceptuelle porte un seuil en points et la métrique utilisée. Le mode exact aura une cible distincte. |
| Candidat | Fichier temporaire sur le volume de destination, créé pour cette opération. Il passe de créé à encodage terminé, puis à vérifié si tous les contrôles aboutissent. Il devient une sortie publiée par une opération distincte. |
| Rapport de vérification | Périmètre mesuré, méthode et version du modèle, score, contrôles des images, de la chronologie et des pistes, tailles en octets et motif d’un éventuel rejet. Associer le rapport à la source et au candidat vérifiés. |
| Résultat | Publié avec emplacement et rapport, rejeté avec motif, annulé, ou échoué avec étape et cause. Conserver les mesures disponibles pour expliquer un rejet. Calculer le gain à partir des deux tailles. |
| Essai sur extraits | Réglage de la recette et mesure partielle, liée aux extraits observés. Oriente le prochain essai ou le premier encodage intégral. |
| Observation historique | Preuve et coût d’un essai passé dans un contexte technique identifié. Une observation comparable peut orienter l’ordre des essais d’une autre vidéo. |

L’adaptateur système relève l’identité du fichier, sa taille, son horodatage de modification et son empreinte SHA-256 avant la conversion. Il recalcule ces informations juste avant la publication. Une différence entraîne un échec.

## Plan de sortie d’un lot

La demande fixe les fichiers et dossiers importés, les paramètres de parcours, le dossier de sortie éventuel et le suffixe. Le plan affiche le chemin de destination de chaque ligne. Les fichiers choisis directement précèdent les résultats des scans et une seule ligne par source peut être prête. Les doublons sont signalés. La détection des collisions applique une comparaison sans tenir compte de la casse et utilise la normalisation Unicode sur Windows comme sur Linux.

L’import continue dans les branches accessibles et rend les autres chemins consultables avec leur motif. Les compteurs décrivent les dossiers et fichiers examinés ainsi que les vidéos repérées. Une annulation arrête la préparation et laisse la liste d’entrées du brouillon disponible pour une nouvelle analyse.

L’aperçu relève les attributs de la source sans calculer d’empreinte et sans créer de dossiers. Au lancement, la liste et les réglages sont figés. Chaque ligne prête revérifie les attributs de la source puis prépare ses éventuels sous-dossiers sous le dossier de sortie. Les empreintes calculées pendant la conversion gardent leur rôle de preuve avant la publication.

Une sélection peut fixer une cible, une politique audio, un rendu avec sa LUT éventuelle, un dossier ou un suffixe. Le dialogue indique pour chaque champ si les valeurs de la sélection sont communes, héritées du lot ou différentes. Les changements sont indépendants par champ. Ils peuvent conserver les choix des lignes, leur attribuer une valeur explicite ou leur faire suivre le réglage commun. Avant l’approbation, une valeur héritée suit les modifications du lot. Une valeur explicite reste prioritaire même si elle est égale à la valeur du lot.

L’aperçu présente les réglages effectifs par ligne. Il calcule la destination, y compris le jeton `{cible}`, puis vérifie les collisions sur l’ensemble des sorties. L’analyse sur extraits utilise cette recette. Le plan approuvé fige la recette et les chemins effectifs, ainsi que l’empreinte des LUT sélectionnées. La conversion, le bilan et la reprise relisent les valeurs approuvées.

Une ligne prête passe en cours puis à un résultat. Le résultat peut être publié, refusé, en conflit, en échec ou interrompu. L’ordre d’exécution utilise les indices du plan et peut déplacer les lignes en attente, en préservant leur identité, leurs chemins et leur rang de nommage. **Arrêter après cette vidéo** attend sa décision, puis laisse les lignes restantes reprenables. **Arrêter maintenant** demande l’interruption. Les résultats publiés restent disponibles. Les lignes bloquées à l’aperçu gardent leur motif et sont ignorées pendant l’exécution.

## Reprise et historique des essais

Le plan compare les destinations sur leur forme Unicode NFC et sans distinction de casse. Deux lignes autrement prêtes qui demandent le même nom sont bloquées. L’ordre d’exécution contient chaque ligne prête une seule fois. La file peut déplacer une ligne encore en attente entre les autres lignes en attente, en conservant les indices approuvés et leurs destinations.

Le lot enregistré porte des réglages communs, les éventuelles recettes propres aux lignes, les sources et chemins approuvés, l’ordre d’exécution et l’état de chaque ligne. La reprise d’un lot sauvegardé par une version précédente utilise les valeurs approuvées, y compris ses recettes propres aux lignes, et son ordre d’origine. Quand une ligne a commencé, l’empreinte de sa source est conservée et comparée avant un nouvel encodage. Une ligne ayant atteint la publication porte aussi le résultat vérifié et l’empreinte du candidat. Si une interruption survient à cette étape, la présence à destination d’un fichier ayant cette empreinte confirme le résultat enregistré. Si le nom est occupé par un autre fichier, la ligne signale un conflit. Si la sortie est absente, la ligne peut repartir de la source.

Chaque essai porte la cible, la phase sur extraits ou fichier entier, les versions des outils, le réglage, la durée et les mesures obtenues. Enregistrer aussi les essais refusés, échoués ou interrompus. Lorsque le moteur les connaît, la preuve inclut le modèle VMAF, le nombre d’images, le score, les tailles et les contrôles média. Un essai admissible décrit la qualité et le gain mesurés. L’état de la ligne indique si la publication a abouti.

### Réglages observés

Chaque nouvel essai peut porter l’identité versionnée du réglage FFmpeg. Elle distingue l’encodeur, les variantes UHD et le parallélisme lorsqu’il fait partie de la configuration. Le journal garde le CRF et le preset, le profil déclaré de la source et le choix d’appliquer une LUT. Une évolution du réglage d’encodeur doit faire évoluer cette identité.

Le rapport retient les mesures intégrales exploitables en rendu d’origine. Slimdeo reconfirme l’empreinte de la source avant d’enregistrer ces mesures. Le rapport groupe les essais par caractéristiques déclarées de la vidéo, recette, politique audio, versions FFmpeg et ffprobe et modèle VMAF. Il conserve la première observation intégrale vérifiée d’une même empreinte source pour chaque groupe. Les entrées techniques ignorées et les répétitions sont décomptées. Les anciens essais restent disponibles dans le CSV.

À 95, 97 ou 99 points, la règle de publication évalue la preuve intégrale du réglage. Le rapport affiche le nombre de sources mesurées, le nombre de résultats admissibles et le gain de taille médian de ces résultats. L’admissibilité est mesurée sur le candidat. Une collision tardive peut empêcher sa publication. Le moteur s’arrête au premier résultat admissible dans la recherche actuelle. Les réglages affichés peuvent donc avoir été essayés sur des sources différentes. La qualification des futures stratégies utilise un corpus réservé et des essais comparables.

## Périmètre des sources et des sorties

- Entrée locale MP4, MOV, Matroska ou WebM avec une seule piste vidéo progressive à cadence constante. Le moteur utilise SVT-AV1 pour le 4:2:0 SDR en 8 ou 10 bits et libaom pour le 4:2:2 10 bits. Les formats autorisés couvrent les plages pleine et limitée.
- Entrée locale AVI MPEG-4 Part 2 ou ASF WMV2 pour les premières archives qualifiées en SDR 4:2:0 8 bits, progressives et à cadence constante. La [matrice de qualification](qualification-decouverte-contenu.md#premiers-profils-avi-et-wmv) précise les combinaisons vidéo et audio exercées.
- Sortie AV1 dans Matroska, avec dimensions, chronologie, profondeur et échantillonnage couleur contrôlés. Le rendu d’origine est conservé par défaut. Une conversion vers Rec.709 peut être demandée avec une LUT externe.
- Refuser les entrées hors périmètre avec une raison explicite. Les vidéos HDR, entrelacées, à cadence variable, dans un autre format de pixels, les pistes multiples et les sous-titres seront traités dans des incréments qualifiés. Déclarer les métadonnées contrôlées avant d’étendre le périmètre.

Si FFprobe relève un format de pixels hors du périmètre qualifié, Slimdeo affiche son nom dans le refus d’analyse ou de conversion. Le lot enregistré conserve ce nom lorsqu’il est disponible.

Pour un timecode lisible, le MKV reçoit le tag vidéo `TIMECODE`. L’archive ZIP contient les paquets et la configuration d’origine des pistes QuickTime `tmcd` et Sony `rtmd` avec leurs horodatages. Pour une source Sony dotée d’une piste `rtmd`, elle inclut aussi la boîte `nrtm` si elle est présente. Cette boîte peut contenir la LUT embarquée. Le tag et les données de l’archive remplissent des rôles différents dans les logiciels de montage. Slimdeo conserve les tags S-Log3 et S-Gamut3 exposés par le démultiplexeur ou lus dans les métadonnées Sony en mode d’origine. Lorsque la LUT est appliquée, les tags de prise de vue restent dans l’archive de provenance.

Au-delà de 64 Mio, l’archive est répartie en pièces jointes de 64 Mio au maximum, jusqu’à 1,5 Gio au total. Slimdeo vérifie l’empreinte de chaque pièce et leur ordre avant publication. Pour reconstituer le ZIP, concaténer les fichiers dans l’ordre `.part-001`, `.part-002` et suivants. Le traitement d’une source hors de ces limites s’arrête en conservant l’original.

Le choix de rendu est figé dans le lot avec le chemin de la LUT et son empreinte. La LUT `.cube` externe doit être une table 3D destinée à la gamme d’entrée choisie et à la sortie Rec.709 RGB pleine plage. La chaîne vérifiée lit du 4:2:2 10 bits avec une matrice BT.709 et une plage explicitement déclarées. Elle produit un signal YUV Rec.709 en plage limitée. Le fichier LUT n’est pas appliqué d’office. Une LUT embarquée peut être récupérée comme fichier `.cube` via le flux Sony. [LUT Sony et métadonnées](https://helpguide.sony.net/di/pp/v1/en/contents/TP1000756721.html)

Le lot conserve la politique audio approuvée. La copie conserve le codec, les paquets et leur chronologie. Le mode automatique traite l’AAC pris en charge en FLAC et utilise la copie pour les autres codecs lorsque la vérification aboutit. En mode PCM, la sortie est du PCM signé 24 bits mono ou stéréo. En mode FLAC, la comparaison porte aussi sur le PCM signé 24 bits et la disposition de canaux jusqu’au 7.1 pour les configurations connues. Passer d’un PCM entier d’au plus 24 bits à cette référence conserve les échantillons. Pour l’AAC, la référence utilise le signal décodé et la longueur effectivement présentée. Une conversion qui saturerait le signal AAC est refusée.

## Choix automatique du réglage

L’utilisateur choisit 95, 97 ou 99 points VMAF, avec 95 par défaut. Slimdeo essaie les CRF 38, 32, 26, 20 puis 14. Il utilise le preset SVT-AV1 8 en 4:2:0 et `cpu-used=6` pour libaom en 4:2:2 sous l’UHD. À partir de l’UHD, libaom utilise `cpu-used=8` en mode rapide sans anticipation pour réduire la mémoire nécessaire. Un encodage complet dans ce profil dispose de 24 heures par tentative et peut être annulé depuis le lot. Pour une vidéo d’au moins 12 secondes, Slimdeo analyse trois extraits de trois secondes répartis au début, au milieu et à la fin. Pour une vidéo plus courte, il utilise un extrait central de trois secondes au plus. La moyenne des extraits est pondérée par leurs nombres d’images. Le premier réglage qui atteint la cible choisie sur les extraits est testé sur le fichier entier. À défaut, Slimdeo essaie le CRF 14 sur le fichier entier. Si la qualité intégrale est insuffisante, il peut essayer des CRF inférieurs dans la même liste. Les extraits servent à choisir le réglage. Le verdict dépend du résultat intégral.

La recherche automatique vise à diminuer le coût du traitement tout en préservant la capacité de publier une sortie plus petite à la qualité choisie. Sa qualification compare, pour les mêmes sources, le nombre de sorties admissibles, les octets économisés, le nombre d’encodages complets et le temps de traitement. La politique de recherche choisit l’ordre des essais au sein de la recette. `PublicationPolicy` décide de l’admissibilité à partir des preuves du candidat intégral. [Comparaison des stratégies](qualification-recherche-crf.md)

L’analyse explicite du brouillon mesure les extraits. Pour les recettes qualifiées, elle en déduit une plage de taille du MKV complet, avec le conteneur et, en copie AAC qualifiée, le volume de la piste audio. Les autres recettes indiquent une estimation indisponible. Le total inclut uniquement les lignes estimées et indique leur nombre. Le résultat intégral de conversion porte ses propres mesures. Une destination indisponible ne bloque pas la lecture de la source pour cette analyse. [Estimation du MKV](qualification-estimation-mkv.md) · [Qualification AAC](qualification-copie-aac.md)

Le 5e centile prend le rang supérieur de 5 % du nombre d’images dans la série ordonnée des scores par image, avec une précision d’un centième de point arrondi vers le bas. La fenêtre la plus faible est celle dont la moyenne est la plus faible parmi les fenêtres glissantes d’environ une seconde. L’intervalle est ramené à la durée du clip s’il dure moins d’une seconde. La première fenêtre est retenue en cas d’égalité. Ces observations complètent le score global de publication.

Pour une source H.264 sans indication de plage de signal, la vérification applique la plage limitée définie par défaut dans H.264. Une sortie en plage pleine reste un changement de colorimétrie. [ITU-T H.264, annexe E](https://www.itu.int/rec/T-REC-H.264)

Le format `yuvj420p` de FFmpeg représente du 4:2:0 8 bits en plage pleine. Slimdeo emploie la représentation équivalente `yuv420p` avec la plage pleine explicite, en conservant les valeurs des plans. La mesure VMAF s’effectue à la profondeur native. La vérification refuse un changement de profondeur ou de plage. À partir de la surface UHD, Slimdeo réduit le parallélisme de l’encodeur pour les flux 10 bits afin de limiter la mémoire utilisée. [Formats de pixels FFmpeg](https://ffmpeg.org/doxygen/trunk/pixfmt_8h.html)

## Invariants et états

1. **La conversion lit l’original.** Elle peut nettoyer uniquement les fichiers temporaires qu’elle a créés. Une destination désignant la source est refusée. L’archivage ou la mise à la corbeille relève d’une action distincte, confirmée par l’utilisateur après la conversion. Elle exige les preuves enregistrées de la source et de sa sortie, toujours conformes au moment de l’action.
2. **La preuve vient du fichier complet.** Le vérificateur compare le nombre d’images, leurs positions et leurs durées, avec une tolérance d’au plus une milliseconde liée au changement de conteneur. Il contrôle la géométrie et les propriétés couleur. Il vérifie les paquets audio en copie ou les échantillons décodés en PCM ou FLAC, ainsi que la capacité de lecture et la synchronisation du début à la fin. Le filtre VMAF compare ensuite les images par indice avec le modèle `vmaf_v0.6.1` et un comptage complet. Une mesure absente, partielle ou invalide interdit la publication.
3. **La cible et le gain doivent être atteints.** Le score VMAF du fichier complet est comparé à la cible choisie avant arrondi. La sortie complète doit comporter strictement moins d’octets que l’entrée. Un score VMAF estime une qualité perceptuelle. [Documentation VMAF](https://github.com/Netflix/vmaf/blob/master/resource/doc/ffmpeg.md)
4. **La publication est atomique et sans remplacement.** Le fichier vérifié est préparé dans un répertoire temporaire voisin de la destination. Un lien physique ajoute le nom final au fichier complet. Une destination déjà occupée ou un système de fichiers incompatible fait échouer la publication. [API Java 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/nio/file/Files.html#createLink(java.nio.file.Path,java.nio.file.Path))
5. **La publication clôt l’annulation.** L’annulation prise en compte avant la publication empêche la création de la sortie. Après publication, le résultat reste publié et une erreur de nettoyage éventuelle est signalée à part.

Le suivi de progression décrit les étapes d’analyse, d’encodage, de vérification et de publication. L’aperçu devient durable quand l’utilisateur approuve le plan. Les états et preuves alors enregistrés permettent de restaurer le lot après fermeture.

Le verdict de la conversion et la présence de sa sortie ont des durées de vie différentes. Une publication enregistrée reste consultable avec ses mesures. À l’ouverture du lot, une observation indique si les mêmes octets sont encore accessibles au chemin approuvé. Le bilan compte le gain des seules sorties conformes à cette observation. L’utilisateur peut actualiser le lot après avoir reconnecté un disque ou remis la sortie à sa place.

Une ligne enregistrée garde son identité quand le bilan est trié ou filtré. L’historique conserve le plan approuvé, les verdicts et la date d’archivage. Un rapport archivé se consulte en lecture seule. La relance crée un autre lot issu d’une sélection de lignes et d’un nouvel aperçu approuvé. Le lot issu de la relance conserve le lien vers le rapport d’origine. Un lot actif inachevé reste disponible jusqu’à sa reprise ou à son archivage explicite.

## Critères d’acceptation

| Situation | Résultat attendu |
| --- | --- |
| Cible atteinte, sortie plus petite et tous les contrôles réussis | Publication et rapport avec seuil, score et gain réel. |
| 96,999 points pour une cible de 97 | Rejet de ce candidat et score effectivement mesuré dans le rapport final si aucun autre réglage ne passe. |
| Taille identique ou supérieure, même si la qualité est suffisante | Rejet pour absence de gain. |
| Chronologie divergente ou piste attendue absente | Rejet pour non-conformité. |
| Lecture ou mesure impossible | Échec de la vérification et aucune publication. |
| Source modifiée ou destination créée pendant le traitement | Abandon de la publication, sans modification de l’existant par l’application. |
| Annulation avant publication ou manque d’espace | Aucune sortie finale et original intact. Nettoyage des temporaires créés par l’opération. |
| Une sortie publiée est ensuite déplacée ou modifiée | Statut actualisé et verdict historique conservé. Le comparatif attend une sortie conforme et aucun réencodage de cette ligne ne se déclenche à la reprise. |
| Une sélection est relancée avec un autre nom ou dossier | Aperçu et accord explicites, nouveau lot lié au rapport d’origine et mêmes contrôles de publication. |
| Le rapport d’un lot précédent est supprimé | Seul le rapport choisi et ses enregistrements de ligne disparaissent. Les fichiers, le lot actif et le journal technique restent disponibles. |

Tester les décisions avec des données simples, puis le parcours complet avec de petits médias synthétiques sur Windows 11 et Ubuntu. Vérifier les octets de l’original et de toute destination préexistante après les scénarios représentatifs.

## Extensions

Qualifier AV2 comme une combinaison encodeur, conteneur et lecteur. Pour le mode « Sans perte vérifié », comparer toutes les images décodées dans leur format natif, tous plans compris, ainsi que le nombre, l’ordre et la chronologie des images. Contrôler les pistes et les métadonnées séparément et indiquer précisément le périmètre de la preuve.
