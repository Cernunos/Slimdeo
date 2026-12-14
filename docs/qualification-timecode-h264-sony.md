# Qualification du marqueur Picture Timing des MP4 Sony

## Observations sur les originaux

La référence `f375d95ed9c` refuse les deux MP4 pendant la vérification des images, avant encodage. Le rapport de lot identifie l’étape `source_verification` et le motif `UNSUPPORTED_SOURCE_UNSUPPORTED_VIDEO_FRAME_METADATA`. L’inspecteur présente les caractéristiques déclarées des pistes. La vérification de conversion examine aussi les images et, pour ce cas, les en-têtes du flux H.264.

| Profil mesuré | Durée | Images déclarées | Paquets vidéo inspectés | Messages Picture Timing du profil | Verdict de la référence |
| --- | ---: | ---: | ---: | ---: | --- |
| Sony α7 III · H.264 High UHD 25p | 128,64 s | 3 216 | 3 216 | 3 216 | Refus avant encodage |
| Sony α7 V · H.264 High 1080p50 | 48,96 s | 2 448 | 2 448 | 2 448 | Refus avant encodage |

Les mesures des paquets et des champs du flux utilisent FFmpeg et FFprobe `n8.1.4-18-g22b33bc196-20261210` sous Linux. Sur chaque original, FFprobe restitue des données d’image de type `SMPTE 12-1 timecode` avec la valeur formatée `00:00:00:00`. L’inspection des en-têtes avec `filter_units` et `trace_headers` parcourt la piste vidéo du premier au dernier paquet, en lecture seule. La trace établit la même structure d’horloge dans chaque message Picture Timing des deux flux. [Filtres de flux binaire FFmpeg](https://ffmpeg.org/ffmpeg-bitstream-filters.html#filter_005funits) · [Filtre `trace_headers`](https://ffmpeg.org/ffmpeg-bitstream-filters.html#trace_005fheaders)

| Champs de Picture Timing | Valeurs observées sur les deux originaux |
| --- | --- |
| Structure de l’image et de l’horloge | `pic_struct=0`, un seul `clock_timestamp_flag[0]=1`, `ct_type=0`, `nuit_field_based_flag=1` |
| Mode du compteur | `counting_type=3`, `discontinuity_flag=1`, `cnt_dropped_flag=0` |
| Composants de l’heure | `full_timestamp_flag=0`, `seconds_flag=0`, `n_frames=0`, `time_offset=0` sur 24 bits |
| Délais de décodage et de présentation | `cpb_removal_delay` sur 16 bits et `dpb_output_delay` sur 6 bits, avec des valeurs variables |

`full_timestamp_flag=0` sélectionne la syntaxe partielle. Ici, `seconds_flag=0` exclut la déclaration des secondes, des minutes et des heures. Un horodatage partiel peut en général dépendre d’un horodatage précédent. Dans les deux flux étudiés, chaque paquet porte le même marqueur incomplet, en discontinu et avec un compteur nul. La valeur formatée par le décodeur ne permet pas de reconnaître ce cas. Un véritable timecode réglé à zéro peut aussi produire une valeur formatée nulle. [Recommandation ITU‑T H.264, annexe D, § D.2.2](https://www.itu.int/rec/dologin_pub.asp?id=T-REC-H.264-200305-S%21%21PDF-E&lang=s&type=items#page=254)

Les deux originaux ont une piste `rtmd` avec un timecode déclaré. La piste vidéo ne déclare pas de tag `timecode` et aucun des deux fichiers ne contient de piste `tmcd`. Le timecode de piste, les octets et horodatages des données caméra et la boîte Sony `nrtm` lorsqu’elle est présente relèvent de la filière d’archivage des métadonnées. Le rythme et l’ordre des images résultent de la chronologie de présentation et sont vérifiés séparément.

## Règle de qualification

Le contrôle cible la vidéo H.264 `avc1` d’un MP4 avec une piste `rtmd` et sans traitement particulier de géométrie d’affichage ni profil dédié de données horodatées. La qualification s’appuie sur la structure du média et du flux binaire. Le modèle du boîtier et la présence de la boîte facultative `nrtm` sont indépendants de cette décision.

Le contrôle examine la piste entière lorsque le décodeur signale un timecode SMPTE dans ce profil. Chaque image décodée doit signaler exactement une métadonnée de ce type. La trace conserve les unités SEI et les paramètres du flux. Elle exige un seul jeu de paramètres de séquence et un message Picture Timing de neuf octets par paquet. Le nombre de paquets reconnus doit correspondre au nombre d’images décodées. Les autres SEI observés sont le tampon de décodage, l’identification de l’encodeur et le point de récupération. Un vrai timecode image, un autre type de message SEI ou une preuve incomplète bloquent la conversion. Les contrôles existants de cadence, de format, de couleur et des métadonnées décodées s’appliquent à chaque image.

L’encodage lit l’original. Pour publier le MKV, Slimdeo exige la vérification de la chronologie, de l’audio et des données caméra, l’atteinte du VMAF intégral demandé et une sortie strictement plus petite. Les métadonnées et les horodatages de la piste `rtmd` sont comparés via l’archive jointe au MKV.

## Recette de conversion intégrale

Essais en **Audio automatique**, **Rendu d’origine**, VMAF 95, avec FFmpeg et FFprobe embarqués sous Linux x86-64. La machine de test virtualisée expose neuf processeurs logiques AMD EPYC. Les conversions et d’autres essais se sont chevauchés. Les temps caractérisent ces exécutions et dépendent du poste et de sa charge.

Le bilan de livraison consigne aussi le rejeu UHD et les références exactes des paquets. [PR du lot Sony](https://github.com/Cernunos/Slimdeo/pulls?q=is%3Apr+head%3Afeature%2Fh264-camera-frame-timing)

| Source | Images vérifiées | Octets avant → après | Mo économisés (10⁶ octets) | Gain | VMAF intégral | CRF |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Sony α7 V · 1080p50 | 2 448 | 402 951 906 → 107 887 769 | 295,06 | 73,23 % | 95,755969 | 20 |
| Sony α7S · 1080p50 indépendant | 1 104 | 144 491 504 → 35 239 308 | 109,25 | 75,61 % | 95,330008 | 20 |

| Source | Précontrôles | Recherche sur extraits | Encodage | Vérification intégrale | Publication | Temps écoulé |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Sony α7 V | 36,59 s | 154,83 s | 83,08 s | 111,47 s | 0,44 s | 386,4 s |
| Sony α7S | 14,70 s | 148,16 s | 24,76 s | 23,90 s | 0,21 s | 211,7 s |

Le rejeu indépendant du Sony α7S provient de **DerranNL**, qui autorise les essais et la publication de résultats avec attribution. La référence refusait ce fichier au même stade que les deux premiers originaux. Les résultats incluent la chronologie, le nombre d’images, le timecode de piste, l’audio PCM décodé et les octets du `rtmd` et du `nrtm`. Les données caméra et leur chronologie archivées correspondent au fichier source. Les originaux ont conservé leur identité. [Source du témoin indépendant](https://derrannl.blogspot.com/2014/08/sony-a7s-hands-on-review-footage.html)

Les mires exercent le marqueur incomplet, un vrai timecode à minuit, un vrai timecode introduit sur la dernière image et le marqueur incomplet hors du profil avec `rtmd`. La mire admissible passe à 97,44 de VMAF. Sous Linux, la recette JavaFX en français et allemand, à 760 × 660, vérifie l’ouverture de l’inspecteur par Espace, le retour du focus après Échap et l’export réel depuis **Actions**. Le rapport exporté distingue la publication du refus `source_verification / UNSUPPORTED_SOURCE_UNSUPPORTED_VIDEO_FRAME_METADATA` et contient les caractéristiques techniques. L’essai a vérifié l’absence de chemins, de noms et de données caméra brutes dans le rapport. La recette des paquets exerce aussi le cas admis et le refus avec les outils distribués.
