# Qualification AV1 sur Radeon

Ce banc qualifie un premier parcours AMD. La [qualification publique](feuille-de-route.md#qualification-pour-la-diffusion-publique) prévoit aussi un parcours CPU de référence et des recettes NVIDIA vérifiées sur leurs propres configurations. Celles-ci peuvent réutiliser le vérificateur de production et le protocole de comparaison des candidats.

## Où la RX 7900 XTX peut intervenir

La RX 7900 XTX dispose d’un moteur vidéo VCN 4.0. AMD annonce l’encodage AV1 en 4:2:0 sur 8 et 10 bits. Les 24 Go de mémoire vidéo ne changent pas les formats pris en charge. Windows expose un accès avec `av1_amf` dans FFmpeg. Sur Ubuntu, `av1_vaapi` est un autre chemin à vérifier avec le pilote Mesa et un essai d’encodage réel. Les deux utilisent le profil AV1 Main. [Fiche AMD](https://www.amd.com/en/products/graphics/desktops/radeon/7000-series/amd-radeon-rx-7900xtx.html) · [Matrice VCN](https://github.com/GPUOpen-LibrariesAndSDKs/AMF/wiki/GPU%20and%20APU%20HW%20Features%20and%20Support) · [AMF dans FFmpeg 8.1](https://ffmpeg.org/doxygen/8.1/amfenc__av1_8c_source.html) · [VA-API dans FFmpeg 8.1](https://ffmpeg.org/doxygen/8.1/vaapi__encode__av1_8c_source.html)

| Traitement | Qualification à mener |
| --- | --- |
| Proposer et encoder un candidat AV1 4:2:0 | Comparer `av1_amf` aux réglages SVT-AV1 habituels à même cible et avec les mêmes contrôles. Les réglages CRF de SVT-AV1 et les indices de quantification d’AMF sont propres à leur encodeur. |
| Décoder les sources 4:2:0 | Mesurer séparément D3D11 et la remise des images au code d’encodage ou de vérification. Vérifier les images, la colorimétrie, les horodatages et les informations associées. La copie de la mémoire GPU vers la RAM entre dans le temps. [FFmpeg et AMF](https://github.com/GPUOpen-LibrariesAndSDKs/AMF/wiki/FFmpeg-and-AMF-HW-Acceleration) |
| Préserver le Sony 4:2:2 10 bits | Utiliser la recette CPU `libaom` actuelle pour produire l’AV1 4:2:2. Un éventuel rendu 4:2:0 constitue une autre demande de conversion et doit être qualifié séparément. |
| Vérifier le fichier entier | Conserver la chronologie, les pistes, la couleur, le contrôle chromatique, la couverture et le VMAF intégral. Le filtre `libvmaf` utilisé par Slimdeo tourne sur CPU. FFmpeg documente une variante CUDA qui attend des images CUDA. [Documentation FFmpeg](https://ffmpeg.org/ffmpeg-filters.html#libvmaf_005fcuda) |

Les outils embarqués de Slimdeo incluent SVT-AV1 et libaom. Un candidat AMF requiert un binaire FFmpeg de qualification qui expose cet encodeur et un pilote capable de l’exécuter. Le banc utilise ce binaire à part et garde le FFmpeg qualifié pour la preuve. [Fabrication du binaire embarqué](../packaging/media/build.sh)

## Découpage et critères

`PublicationPolicy` conserve la décision finale à partir d’une preuve portant sur les images et pistes du candidat entier. Un encodeur et son mode de décodage appartiennent à une recette technique. Le choix de recette tient compte du format à conserver et d’un essai réel du périphérique. Les observations d’historique identifient la recette, l’encodeur, les versions et, pour le matériel, le pilote. Ainsi une observation SVT-AV1 peut servir de référence de comparaison et ses CRF restent propres à SVT-AV1.

1. **Isoler l’encodage.** Comparer le CPU de référence et le décodage CPU suivi d’un encodage AMF, en commençant par du 4:2:0 SDR progressif et des cadences stables. Exercer des clips courts, du 1080p50 et de l’UHD. Pour chaque famille, sélectionner des extraits représentatifs et plusieurs réglages propres à l’encodeur. Garder les films privés sur le poste, avec des sorties temporaires et un rapport sans chemins.
2. **Comparer des décisions complètes.** Vérifier les candidats avec la preuve de production. Pour chaque cible 95, 97 ou 99 exercée, relever les sorties admissibles, les octets et le VMAF intégral, et les refus motivés. Mesurer aussi la préparation, les extraits, l’encodage, la vérification, les reprises et le total. La comparaison de l’étape d’encodage seule aide à décider si le coût d’une intégration complète est justifié.
3. **Mesurer le chemin entier.** Une fois l’encodeur qualifié, faire employer la même recette matérielle aux extraits et au film entier. Comparer les temps répétés à même cible et même préservation, puis évaluer un décodage D3D11 séparément. Enregistrer un repli CPU lorsqu’un périphérique, un format ou un candidat matériel échoue. Le temps comparatif inclut ce repli et les tentatives précédentes.

## Référence CPU mesurée

Le gain sur le lot doit rester visible après l’ensemble des étapes. Sur la mesure Windows déjà relevée, l’encodage intégral prend 2,012 s sur 14,400 s. Pour ce fichier, accélérer cette seule étape économiserait au plus 14 % du total mesuré. [Étude de la recherche sur extraits](qualification-recherche-crf.md)

Rejeu natif sous Linux de deux Pixel HEVC 1080p paysage déjà admis, avec FFmpeg `n8.1.4-18-g22b33bc196-20261210` et le moteur de la PR #56. Cible 95, rendu d’origine, audio automatique. Les deux sorties retrouvent les réglages, tailles et scores intégraux des conversions de référence.

| Étape | Clip de 20,77 s | Clip de 79,47 s |
| --- | ---: | ---: |
| Précontrôles et inspection | 11,45 s | 39,53 s |
| Préparation et recherche sur extraits | **61,21 s** | **79,04 s** |
| Encodage intégral | 9,20 s | 38,74 s |
| Vérification intégrale | 10,91 s | 42,24 s |
| Publication | 0,06 s | 0,40 s |
| **Temps de bout en bout** | **92,85 s** | **199,96 s** |
| Taille originale | 51,49 Mo | 197,19 Mo |
| Taille du MKV | 13,12 Mo | 59,27 Mo |
| VMAF intégral | 95,373179 | 95,416199 |

Sur ces deux rejeux, la préparation et la recherche représentent **66 %** et **40 %** du temps. L’encodage intégral en représente **10 %** et **19 %**. La mesure renseigne les étapes à comparer avec l’encodeur matériel. Une mesure sur la Radeon reste nécessaire pour estimer le gain réel.

## Corpus et exécution

Les nouveaux ralentis Pixel à une piste `mett` et les témoins Sony avec marqueur d’horloge H.264 restent des cas de compatibilité à qualifier. Le banc matériel commence sur des clips admis par le vérificateur courant. Pour une mesure prospective, utiliser plusieurs sessions de capture et figer les versions et réglages, puis alterner l’ordre CPU et GPU sur les mêmes médias. Sous Windows, vérifier le graphe **Video Encode** de la Radeon pendant l’essai. [Moteurs GPU dans le Gestionnaire des tâches](https://devblogs.microsoft.com/directx/gpus-in-the-task-manager/)

Le [banc autonome](../tools/CompareAv1Hardware.java) accepte une source SDR BT.709 en plage limitée, avec pixels carrés, une piste vidéo 4:2:0 sur 8 bits, cadence nominale et moyenne identiques, et éventuellement une piste AAC LC stéréo à 48 kHz. La preuve de production vérifie ensuite la chronologie effective et toutes les caractéristiques requises. Le banc écrit des candidats dans un nouveau sous-dossier temporaire et nettoie ce dossier. Son relevé fournit les secondes, les octets, le VMAF et le verdict sans chemins de fichiers.

Exemple PowerShell avec Java 25, les classes compilées, les outils de qualification Slimdeo et un FFmpeg d’essai compatible AMF. Choisir un répertoire de travail existant.

```powershell
.\mvnw.cmd -DskipTests compile
$options = @('--enable-native-access=ALL-UNNAMED', '-Dslimdeo.media.dir=C:\Slimdeo\media', '--class-path', 'target/classes')
$sourceVideo = 'D:\Essais\clip-sdr.mp4'
$essai = 'D:\Essais\Travail'
java @options tools/CompareAv1Hardware.java baseline $sourceVideo $essai 95
java @options tools/CompareAv1Hardware.java candidate 'C:\Outils\FFmpeg-AMF\ffmpeg.exe' amf $sourceVideo $essai 100 95
```

`baseline` mesure le parcours CPU complet. `candidate` mesure l’inspection, un seul encodage externe à QP fixé et la vérification intégrale de son résultat. Comparer les temps d’étape et les preuves. Une comparaison complète des stratégies de recherche matérielle demande un banc distinct. `100` sert de point d’essai AMF, avec les mêmes choix d’audio et de traitement pour les deux parcours. Le banc a vérifié des candidats SVT-AV1 sur deux mires, muette et AAC stéréo. L’essai réel AMF retourne `AMF_DEVICE_UNAVAILABLE` dans l’environnement Linux de vérification, dont le FFmpeg expose l’encodeur mais dont le runtime AMD est absent.
