# Qualification de la conversion AV1 AMD AMF sous Windows

Base de référence : `631dbf2bebfad770ba5c51e611942ab29c0f4c3e` (PR #61 intégrée). Ce lot étend le [premier banc Radeon](https://github.com/Cernunos/Slimdeo/blob/c80558403bc6d8ba0d1ca1a68ccb932689e003d3/docs/qualification-av1-radeon.md), qui vérifiait un seul candidat à QP fixé. Le nouveau banc emploie la recherche sur extraits, l'encodage intégral, la preuve et la publication du moteur actuel.

## Capacité, recette et décision métier

| Capacités | Preuve |
| --- | --- |
| FFmpeg expose AV1 AMF | Liste native des encodeurs |
| Adaptateur Windows choisi | Indice DXGI explicite, identité PCI AMD dans le diagnostic Direct3D 11, modèle attendu et pilote observé via CIM |
| Encodage et fidélité sur 720p et 1080p | Deux petits fichiers AV1 réellement encodés et publiés par le moteur, avec preuve VMAF intégrale, chrominance, dimensions et chronologie |
| 4K, 10 bits, portrait, cadence variable, pleine plage, HDR et métadonnées supplémentaires | Qualification ultérieure par profil. Le banc actuel les achemine vers le CPU. |
| Sony 4:2:2 10 bits | Recette libaom native, témoin synthétique dans chaque lot |
| Décodage matériel | Expérience séparée à venir. Le décodage et la preuve actuels utilisent les outils logiciels qualifiés. |

La RX 7900 XTX expose un moteur AV1 Main 4:2:0. L'encodage AVC/HEVC 4:2:2 et l'encodage AV1 4:2:2 sont des capacités distinctes. Sur Ubuntu, le chemin VA-API demandera sa propre preuve matérielle. [AMD, capacités VCN](https://github.com/GPUOpen-LibrariesAndSDKs/AMF/wiki/GPU%20and%20APU%20HW%20Features%20and%20Support) · [FFmpeg, choix de l'adaptateur](https://ffmpeg.org/ffmpeg.html#Advanced-Video-options) · [FFmpeg, options AMF AV1](https://ffmpeg.org/doxygen/8.1/amfenc__av1_8c_source.html)

Le périmètre d'admission AMF est volontairement étroit : raster 1280 × 720 ou 1920 × 1080, 4:2:0 8 bits progressif, BT.709 explicitement déclaré, plage limitée, pixels carrés, cadence nominale cohérente, une piste vidéo et éventuellement AAC LC stéréo à 48 kHz. Les profils invalides ou hors périmètre passent par le parcours CPU, qui applique ses propres contrôles. Le choix reste indépendant de la décision de publication.

Le banc compile une copie expérimentale de `FfmpegAv1Encoder` et garde le code produit intact dans `src/main`. `AmfSourceProfile` porte l'admission. `AmfTrial` transforme seulement la commande native d'encodage et identifie la recette. La préparation des extraits, les pistes, le journal, les coûts, l'annulation, la vérification intégrale et la publication réutilisent les chemins existants. `PublicationPolicy` exige toujours une sortie strictement plus petite et les preuves intégrales, y compris les contrôles média et chromatiques. L'overlay sert au banc, jamais à l'installation.

AMF reçoit sa propre grille Q-index 224, 192, 160, 128, 96, 64, 32, en CQP balanced. Le champ CRF du journal expérimental transporte un numéro de cran compris entre 1 et 63. Le reçu anonymisé le traduit en Q-index réel à partir de la table Java. Un Q-index AMF ne représente aucune équivalence de CRF SVT. La commande charge explicitement l'adaptateur D3D11, convertit le rangement planaire en NV12 et charge les images sur cet adaptateur. Le vérificateur de production contrôle le signal AV1 décodé. La présence d'un encodeur dans FFmpeg ou l'ouverture de DXGI ne suffit pas pour autoriser l'expérience de conversion.

## Protocole reproductible

Le programme `compare_amf.py` crée un espace de travail neuf. Il génère deux sondes et trois sources réservées à la comparaison, dont la mire 1080p de 13 secondes à scènes changeantes. Un manifeste privé optionnel ajoute plusieurs originaux de prises indépendantes. Les deux parcours utilisent les mêmes sources, le même niveau VMAF 95, le même audio automatique et le même rendu d'origine.

Les lots alternent CPU puis candidat et candidat puis CPU. Le candidat classe ses sources et traite le groupe compatible avec AMF lorsque les deux sondes publient. Les autres sources et les rejets ou échecs d'encodage admissibles au repli forment un lot CPU avec son propre état. L'état matériel incomplet, une interruption ou une identité modifiée arrêtent le parcours expérimental concerné. Le reçu garde les deux essais et leurs motifs. Toutes les destinations sont temporaires et isolées, et les empreintes des originaux sont vérifiées avant et après la campagne. Les empreintes et chemins ne figurent pas dans le résultat partagé. Le reçu indique la révision Git locale et si les fichiers suivis étaient modifiés au démarrage ; qualifier une révision propre et compiler cette révision.

Le banc mesure la planification, l'inspection, la recherche préparée, l'encodage, la preuve, la publication, la restauration du bilan, les octets et les pics observables. Le chronomètre du parcours candidat inclut son classement, les tentatives et le repli. La détection du périphérique est comptée une fois par paire. La création des mires, les deux preuves de qualification initiales et la micro-mesure de transfert ont un coût distinct. La micro-mesure alterne deux passages CPU et deux allers-retours RAM–GPU–RAM, sans compression. Elle mesure l'écart de temps de ces parcours, avec création de session et décodage CPU, et ne prétend pas isoler la seule copie RAM–GPU pendant AMF. La vérification intégrale demeure la même dans les deux parcours.

Les statuts `ENCODER_NOT_IN_BUILD`, `WINDOWS_DEVICE_UNAVAILABLE`, `DEVICE_OPEN_FAILED`, `ADAPTER_NOT_AMD`, `ADAPTER_MODEL_MISMATCH`, `DRIVER_UNCONFIRMED`, `ENCODE_OR_PROOF_FAILED` et `PROVEN` décrivent les échelons observés. Le modèle et le pilote sont reconfirmés après la campagne matérielle. Une mesure sur une autre version de pilote constitue une nouvelle qualification.

## Mesures effectivement obtenues avant le poste Radeon

Dans l'environnement Debian 13 x64 sans périphérique AMD, le FFmpeg système ne liste pas AMF. La version d'essai qualifiée `n8.1.4-18-g22b33bc196-20261210` liste `av1_amf`. Un encodage natif d'une seule image a toutefois échoué à l'ouverture du runtime `libamfrt64.so.1`. Ce sont deux observations différentes. Le simulateur de recette ne fournit aucune performance GPU.

Deux paires natives avec le FFmpeg système absent de la matrice AMF ont donné les résultats suivants sur trois mires. Le calcul du repli inclut l'inspection du profil et la détection. Le temps peut fluctuer entre les passages qui exécutent tous le même encodeur CPU.

| Source réservée | Publications dans les deux bras | VMAF intégral | Taille publiée |
| --- | ---: | ---: | ---: |
| 720p · 3 s | 2/2 | 96,998868 | 1 183 420 octets |
| 1080p · 13 s | 2/2 | 96,743631 | 10 516 284 octets |
| 4:2:2 10 bits · 2 s | 2/2 | 97,522081 | 37 137 octets |
| **Lot** | **3/3 par passage** | 96,998868 / 96,743631 / 97,522081 | **27 005 578 octets économisés par passage** |

Le temps des deux passages de référence est de 28,79 et 30,47 s. Le parcours avec repli dure 28,41 et 29,74 s, soit une variation de chronométrage. Les octets publiés, les VMAF et les preuves sont identiques dans chaque paire. Les deux sources SDR 4:2:0 portent le motif d'absence de l'encodeur et le témoin 4:2:2 porte le motif de profil hors qualification.

Une paire supplémentaire utilise le FFmpeg qui liste AMF et dont l'ouverture native échoue. Elle publie les trois mêmes sorties via le repli, pour les mêmes économies. Un essai de panne forcée sur la sonde synthétique 720p déclenche réellement un échec du processus natif pendant la recherche (`FAILURE:SAMPLING:PROCESSING`). Le moteur CPU reprend dans un état neuf, publie 191 098 octets à VMAF 96,98321 et conserve l'identité de la source. Le lecteur de mesures accepte désormais les codes structurés de phase et cause, en conservant la validation des libellés anonymes.

Les contrats rapides exercent également les sessions inaccessibles, la coexistence de deux cartes, le choix d'une carte d'une autre marque, une version de pilote différente, le repli sur échec de conversion et l'arrêt du lot au lieu de recommencer après un délai expiré.

## Exécuter sur Windows 11

### Kit sans environnement de développement

La PR de qualification construit un EXE Slimdeo candidat et, dans l'action **AV1 hardware qualification**, le compagnon `Slimdeo-qualification-Windows-x64`. Installer l'EXE de la même révision, décompresser le kit, puis ouvrir `Tester-Slimdeo.cmd`. Le compagnon vérifie la révision de l'installation, utilise ses outils média embarqués pour le CPU et les preuves, télécharge et vérifie le binaire AMF d'essai, demande les originaux à comparer et lance trois paires alternées. Il contient le moteur et le banc précompilés, un runtime Java 25 et le runtime Python standard, sans Git, Maven ou JDK à installer. L'interface de Slimdeo normale conserve le CPU et ses garanties ; la qualification ne modifie ni son historique ni ses préférences. Le réglage expérimental reste hors de la version stable.

Le rapport `summary.json` dans Documents inclut le diagnostic anonymisé existant `slimdeo-batch-diagnostic` pour chaque lot, les tentatives, les durées, les économies, la révision, les caractéristiques CPU/RAM, le pilote et le périphérique. Les Q-index AMF remplacent les CRF expérimentaux dans les reçus de qualification. Ne partager que ce fichier. Commencer par quelques vidéos courtes ; les trois paires peuvent être longues sur des rushs volumineux. Le script .cmd autorise l'exécution PowerShell pour ce processus uniquement, sans modifier la politique du poste. La CI éprouve les composants du kit et le parcours de repli ; les preuves sur carte physique restent à obtenir.

### Depuis le dépôt (développement)

Prérequis de développement : Git, Java 25, Python 3.11 ou plus récent et PowerShell. Le wrapper Maven construit le moteur. Le script peut utiliser les deux outils d'une installation Slimdeo qualifiée et un FFmpeg d'essai externe. Sans chemins explicites, il télécharge la même archive d'essai Windows que l'action CI actuelle, vérifie son SHA-256, puis exécute la comparaison. L'archive est un outil d'essai local, sans changement du paquet Slimdeo.

Depuis le dépôt contenant le banc, vérifier d'abord les cartes et leurs pilotes.

```powershell
Get-CimInstance Win32_VideoController | Select-Object Name, DriverVersion
```

Choisir l'indice DXGI de la Radeon. Sur une machine avec une seule carte vidéo, commencer par 0. Le script exige une correspondance du modèle exact et du pilote; un indice inadéquat fournit un résultat de repli explicite. Modifier l'indice si nécessaire.

```powershell
.\tools\av1-hardware-benchmark\run-windows.ps1 -Adapter 0
```

Le script affiche le chemin du fichier `summary.json` à transmettre. Les fichiers sources privés peuvent être ajoutés avec `-Corpus`, chemin d'un TSV local comme celui-ci (tabulations entre les cinq colonnes, identifiants librement attribués, une session distincte par groupe).

```text
id	group	path	profile	cohort
capture01	groupe01	D:\Videos\Exemple.mp4	h264-sdr-420	reserve
capture02	groupe02	D:\Videos\Autre.mp4	hevc-sdr-420	reserve
```

Les chemins et noms réels restent exclusivement dans ce manifeste local et les états de travail privés. Seul `summary.json` est à joindre. Les valeurs d'identification sont des alias techniques anonymes. Choisir notamment des clips H.264 et HEVC 720p ou 1080p, courts et longs, SDR plage limitée sans rotation ni pistes supplémentaires, depuis des appareils et prises distincts. Les vidéos réelles indépendantes restent nécessaires au verdict. Le PC peut afficher le graphe Video Encode du Gestionnaire des tâches pendant la mesure. L'option `-Repeats` vaut 3 par défaut, et `-Processors` fixe le compteur de processeurs actifs Java (4 par défaut). Le recalage du nombre de processeurs et l'expérimentation sur davantage de profils sont des campagnes distinctes.

## Distribution et prochaine décision

Le binaire média embarqué désactive les composants GPL, nonfree et réseau, et n'embarque actuellement aucun encodeur AMF. L'archive CI d'essai est un build GPL externe. Le SDK/header AMF est publié sous MIT avec une notice relative aux standards et la bibliothèque d'exécution dépend du pilote. Avant d'embarquer un adaptateur, établir un inventaire de la compilation FFmpeg côté Windows, les licences et notices, la provenance et les sources correspondantes. Vérifier la disponibilité et la redistribution du runtime côté pilote sur les systèmes ciblés. [Fabrication Slimdeo](../packaging/media/README.md) · [Licence AMF](https://github.com/GPUOpen-LibrariesAndSDKs/AMF/blob/master/LICENSE.txt) · [FFmpeg et licences](https://ffmpeg.org/legal.html)

La mesure matérielle physique reste indispensable. Pour une future activation dans le produit, comparer le temps total de lots comprenant plusieurs groupes réellement indépendants, les pertes de publication, la qualité, les gains d'octets et le coût des replis, puis faire valider les compromis de taille/temps avec Alexandre. Établir la qualification sur une autre machine AMD avant de généraliser. Les profils 4K, 10 bits et NVIDIA ou VA-API réclament ensuite leurs propres preuves.
