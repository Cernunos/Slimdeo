# Mesurer le rendu d’un MP4 HEVC aux transferts discordants

[Qualification dans Slimdeo](qualification-transferts-hevc-mp4.md) · [Mesures anonymisées](mesures-rendu-transferts-hevc.tsv)

## Références de rendu

La piste du témoin réel est en HEVC Main 8 bits, 4:2:0, 1920 × 1080, à environ 30 images/s en lecture. Les primaires, la matrice BT.709 et la plage limitée concordent entre la boîte `colr/nclx` et la VUI HEVC. Seul le transfert diffère. `nclx` indique 1 (BT.709) et la VUI indique 13 (IEC 61966-2-1, sRGB). [ITU-T H.273, tableau 3](https://www.itu.int/rec/T-REC-H.273)

ISO/IEC 14496-12:2015 §12.1.5.1 donne la priorité à `colr` sur le flux lorsque les deux renseignent la couleur. La même section décrit ces informations de rendu comme consultatives et laisse le lecteur choisir parmi les descriptions disponibles. Le transfert BT.709 est donc la référence signalée par le conteneur de ce fichier. En lecture réelle, le transfert retenu dépend de la chaîne. [ISO/IEC 14496-12:2015, §12.1.5](https://datahacker.blog/files/85/A-V-Containers/64/MPEG-4-Part-12-ISO-IEC-14496-12-2015-ISO-Base-Media-File-Format-2015.pdf#page=172)

Le champ `Colour/TransferCharacteristics` de Matroska admet une seule valeur par occurrence de `Colour`. La recommandation de mapping vidéo est de reporter au niveau Matroska les informations codées qui s’appliquent à l’ensemble du segment. Une sortie AV1 et MKV cohérente peut spécifier l’un des deux transferts. Les déclarations des deux couches doivent être observées séparément pour comprendre le refus. [RFC 9559, §5.1.4.1.28.26](https://www.rfc-editor.org/rfc/rfc9559.html#section-5.1.4.1.28.26) · [Mapping vidéo Matroska](https://www.matroska.org/technical/codec_specs.html#video-codec-mappings)

## Protocole

Trois mires monochromes de 256 × 32 et 25 images lues à 25 images/s isolent le transfert. Le dégradé couvre les codes Y′ 16 à 235 avec Cb et Cr à 128. Les contrôles cohérents portent les couples `1/1` et `13/13`, dans l’ordre conteneur/flux. La mire discordante `1/13` ne diffère de `13/13` que par un octet du transfert dans `nclx`. Le HEVC sans perte produit les mêmes plans YUV sur les trois mires, vérifiés par SHA-256 sur le flux décodé. Le jumeau du témoin réel `13/13` ne diffère de l’original `1/13` que par ce même octet. Les composantes audio et vidéo, leurs temps et les autres métadonnées restent identiques dans cette paire de mesure.

| Chaîne SDR sur Debian 13 x86-64 | Entrée de la conversion vers sRGB | Mesure |
| --- | --- | --- |
| GStreamer 1.26.2, `qtdemux` → `h265parse` → `libde265dec` → `videoconvert gamma-mode=remap` | Caps de couleur négociées jusqu’à la sortie du décodeur | RGB 8 bits pleine plage, images 0 à 2 du témoin réel |
| FFmpeg Debian 7.1.6, décodeur HEVC natif → `zscale` | Métadonnées de l’image décodée, puis deux transferts imposés avec `transferin` pour le contrôle | RGB 16 bits pleine plage, images prises aux positions 0, 15, 30, 45 et 60 s du témoin réel |
| FFprobe 8.1.4 du DEB de la PR #58 | Métadonnées piste et images décodées rapportées séparément | 2 212 images du témoin réel |

Les deux premières chaînes réalisent une conversion effective en RGB sRGB à la définition source. Elles représentent deux comportements reproductibles de traitement des métadonnées. Les mesures portent sur les tampons RGB produits avant l’affichage. La qualification ne couvre ni l’affichage d’un lecteur grand public, ni la gestion des couleurs du système, ni l’écran. FFplay/SDL choisit le mode de conversion YUV selon la plage et la matrice. Une capture de ce mode ne départagerait pas ce conflit de transfert. [GStreamer `videoconvert`](https://gstreamer.freedesktop.org/documentation/videoconvertscale/videoconvert.html) · [FFmpeg `zscale`](https://ffmpeg.org/ffmpeg-filters.html#zscale) · [FFplay 8.0, `set_sdl_yuv_conversion_mode`](https://ffmpeg.org/doxygen/8.0/ffplay_8c_source.html)

À titre de corroboration dans le code source, l’analyseur MP4 de Chromium lit les couleurs de la configuration HEVC, puis les remplace par un `nclx` valide. Le décodeur D3D11 possède ensuite sa propre règle et privilégie un espace couleur valide fourni par l’image. Ce chemin dépend de la configuration et de la plateforme du lecteur. [Analyseur MP4 Chromium](https://chromium.googlesource.com/chromium/src/media/+/master/formats/mp4/box_definitions.cc) · [Décodeur D3D11 Chromium](https://chromium.googlesource.com/chromium/src/+/a277eb94802a47a425b9b7cd8aa3d23405feb02f/media/gpu/windows/d3d11_video_decoder.cc)

## Résultats

| Chaîne | Rendu de la mire `1/13` identique à | Contrôle dont le rendu diffère | Écart maximal sur la mire |
| --- | --- | --- | ---: |
| GStreamer | `1/1` | `13/13` | 16 / 255 |
| FFmpeg avec `zscale` | `13/13` | `1/1` | 12,80 / 255 |

GStreamer propage `bt709` de `qtdemux` jusqu’au décodeur sur le témoin réel. Le jumeau `13/13` négocie `2:3:7:1`, soit plage limitée, matrice BT.709, transfert sRGB et primaires BT.709. Sur les trois premières images, l’écart moyen de rendu entre les deux fichiers est de 12,15 à 12,16 niveaux RGB sur 255. Le 95ᵉ percentile est de 16 niveaux. Le conteneur seul suffit à changer le rendu dans cette chaîne.

Dans FFmpeg 7.1.6 avec `zscale`, les cinq images du témoin réel et de son jumeau produisent les mêmes octets en mode automatique. Les rendus sont aussi identiques au contrôle forcé sRGB. Forcer BT.709 sur ces mêmes images produit un écart moyen de 6,93 à 7,77 niveaux RGB sur 255 et un 95ᵉ percentile de 11,89 à 12,14 niveaux. `zscale` s’appuie ici sur `zimg`, qui utilise le modèle d’affichage de référence BT.1886 pour BT.709, avec une conversion sRGB en sortie. [Implémentation des fonctions de transfert de `zimg`](https://github.com/sekrit-twc/zimg/blob/master/src/zimg/colorspace/gamma.cpp)

Sur le témoin réel, FFprobe 8.1.4 du DEB rapporte BT.709 au niveau piste et sRGB pour les 2 212 images. FFprobe 7.1.6 rapporte sRGB au niveau piste après analyse. La lecture de la déclaration du conteneur doit par conséquent s’appuyer sur la boîte `nclx`. La lecture de la VUI et le sondage des images fournissent des preuves distinctes.

Le modèle VMAF `vmaf_v0.6.1` du DEB donne 99,323546 sur les six premières images de l’original comparé à lui-même. Il donne exactement le même score lors de la comparaison avec le jumeau `13/13`. Le score est calculé dans les deux cas sur les plans décodés. Les écarts RGB montrent que ce contrôle de qualité ne décide pas à lui seul de l’équivalence d’affichage.

| Opération | Temps mural observé |
| --- | ---: |
| FFprobe du DEB, informations piste et des 2 212 images | 28,823 s |
| FFmpeg du DEB, lecture de la VUI de configuration via `trace_headers` sans décodage | 0,010 à 0,034 s, médiane 0,015 s |
| GStreamer, décodage et conversion RGB des 3 premières images | 0,297 à 0,378 s par fichier |
| FFmpeg avec `zscale`, décodage et conversion d’une image choisie après recherche temporelle | 0,137 à 0,201 s par appel |

Le temps de lecture de la VUI provient de trois appels natifs qui ont relevé un SPS et décodé zéro image. Les autres temps proviennent d’un passage par appel, démarrage du processus et écriture des résultats inclus. Ils caractérisent le protocole dans cet environnement. Les écarts du TSV sont calculés canal par canal sur la même image dans une même chaîne, dans l’intervalle de 0 à 255. Pour le RGB 16 bits, les écarts sont divisés par 257. Le 95ᵉ percentile est le premier écart qui couvre au moins 95 % des valeurs triées. La colonne `rms` donne la racine de la moyenne des carrés. Les maxima sont sensibles à la conversion de chaque chaîne.

## Reproduction

Générer la mire avec FFmpeg et `libx265`, puis fixer les champs de la VUI et du conteneur dans les contrôles. Les mesures ci-dessus utilisent deux interprétations qui conservent exactement les pixels codés.

```bash
ffmpeg -v error -f lavfi \
  -i "nullsrc=size=256x32:rate=25,geq=lum='16+219*X/(W-1)':cb='128':cr='128'" \
  -frames:v 25 -an -c:v libx265 -preset ultrafast \
  -x265-params lossless=1:pools=none:frame-threads=1 \
  -color_range tv -colorspace bt709 -color_primaries bt709 -color_trc iec61966-2-1 \
  -movflags +write_colr -tag:v hvc1 mire.mp4

ffmpeg -v error -i mire.mp4 -map 0:v:0 -c copy \
  -bsf:v hevc_metadata=colour_primaries=1:transfer_characteristics=13:matrix_coefficients=1:video_full_range_flag=0 \
  -color_range tv -colorspace bt709 -color_primaries bt709 -color_trc iec61966-2-1 \
  -movflags +write_colr -tag:v hvc1 mire-13-13.mp4

ffmpeg -v error -i mire-13-13.mp4 -map 0:v:0 -c copy \
  -bsf:v hevc_metadata=transfer_characteristics=1 -color_trc bt709 \
  -movflags +write_colr -tag:v hvc1 mire-1-1.mp4
```

Pour obtenir `mire-1-13.mp4`, remplacer uniquement le transfert de la boîte `nclx` de `mire-13-13.mp4`. Pour le témoin réel, le même procédé dans le sens inverse produit le jumeau `13/13`. Le script ne modifie que des copies de mesure et vérifie que la boîte attendue est unique.

```python
from pathlib import Path
from struct import pack


def colr_box(transfer):
    return pack(">I4s4s3HB", 19, b"colr", b"nclx", 1, transfer, 1, 0)


def patch_transfer(source, output, old, new):
    original = source.read_bytes()
    marker = colr_box(old)
    assert output != source and not output.exists()
    assert original.count(marker) == 1
    updated = original.replace(marker, colr_box(new))
    assert len(original) == len(updated)
    output.write_bytes(updated)


patch_transfer(Path("mire-13-13.mp4"), Path("mire-1-13.mp4"), 13, 1)
```

Les commandes suivantes utilisent `source_mp4` pour l’entrée, `position` pour la recherche temporelle et `transfert` pour le contrôle imposé (`bt709` ou `iec61966-2-1`). Retirer `transferin` du filtre pour le mode automatique. Comparer les résultats dans chaque chaîne à partir des tampons RGB et des caps affichées par GStreamer. Le banc GStreamer a exécuté ce graphe via l’API GStreamer.

```bash
ffprobe -v error -select_streams v:0 \
  -show_entries stream=color_transfer:frame=color_transfer -of compact "$source_mp4"

ffmpeg -v error -threads 2 -ss "$position" -i "$source_mp4" -map 0:v:0 \
  -frames:v 1 -vf "zscale=transferin=$transfert:transfer=iec61966-2-1:matrix=gbr:range=full,format=gbrp16le" \
  -pix_fmt rgb48le -f rawvideo rendu-ffmpeg.rgb

gst-launch-1.0 -v filesrc "location=$source_mp4" ! qtdemux name=demux \
  demux.video_0 ! h265parse ! libde265dec ! videoconvert gamma-mode=remap ! \
  'video/x-raw,format=RGB,colorimetry=sRGB' ! identity eos-after=3 ! \
  filesink location=rendu-gstreamer.rgb
```
