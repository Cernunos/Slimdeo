# Fixture QuickTime avec deux pistes `mebx`

La mire synthétique contient 30 images H.264 progressives à 25 images/s, un signal muet AAC LC mono à 44,1 kHz et deux pistes de métadonnées QuickTime créées par `generate_timed_mov_corpus.py`. Les deux pistes portent des clés distinctes et commencent à des instants différents. Les données de cette mire sont produites pour Slimdeo et distribuées sous AGPL-3.0-only.

Reproduire la ressource textuelle depuis la racine du dépôt, dans un environnement de test avec FFmpeg `n8.1.4-18-g22b33bc196-20261210` et son encodeur `libx264`.

```bash
ffmpeg -nostdin -hide_banner -v error \
  -f lavfi -i 'testsrc2=size=96x72:rate=25,setparams=range=full:color_primaries=smpte432:color_trc=bt709:colorspace=smpte170m' \
  -f lavfi -i 'anullsrc=r=44100:cl=mono' -t 1.2 \
  -c:v libx264 -preset veryfast -profile:v high -crf 6 -pix_fmt yuv420p \
  -x264-params colorprim=smpte432:transfer=bt709:colormatrix=smpte170m:fullrange=on:chromaloc=0 -color_range pc \
  -c:a aac -profile:a aac_low -b:a 64k -threads:v 1 -fflags +bitexact -flags:v +bitexact -flags:a +bitexact fixture-base.mov
python3 - <<'PY'
from pathlib import Path
from runpy import run_path

append_metadata = run_path('tools/generate_timed_mov_corpus.py')['append_metadata']
append_metadata(Path('fixture-base.mov'), Path('fixture-dual-mebx.mov'), 0)
PY
base64 -w 76 fixture-dual-mebx.mov > quicktime-dual-mebx.mov.b64
```

L’empreinte SHA-256 du MOV décodé depuis la ressource est `ac677a318853cc6b4b49a40199540bce39c8287eb344fc802cf20dbcea26ee34`.

## Fixtures MP4 à deux pistes `mett`

Les deux mires synthétiques contiennent les mêmes 30 images HEVC Main SDR BT.709 en plage complète à 25 images/s et le même audio muet AAC LC stéréo à 48 kHz. Une mire déclare les MIME selon la forme Android à chaîne répétée et l’autre emploie la forme ISO à encodage vide. Les deux pistes conservent leurs références à la vidéo et leurs décalages de présentation de 94 et 263 ms. Les données synthétiques sont distribuées sous AGPL-3.0-only.

Reproduire les ressources depuis la racine du dépôt avec FFmpeg `n8.1.4-18-g22b33bc196-20261210` et son encodeur `libx265`.

```bash
ffmpeg -nostdin -hide_banner -v error \
  -f lavfi -i 'testsrc2=size=96x72:rate=25,setparams=range=full:color_primaries=bt709:color_trc=bt709:colorspace=bt709' \
  -f lavfi -i 'anullsrc=r=48000:cl=stereo' -t 1.20 \
  -c:v libx265 -preset medium -profile:v main -crf 9 -pix_fmt yuv420p \
  -x265-params 'pools=1:frame-threads=1:log-level=error:keyint=25:scenecut=0:range=full:colorprim=bt709:transfer=bt709:colormatrix=bt709' \
  -color_range pc -tag:v hvc1 -c:a aac -profile:a aac_low -b:a 64k \
  -fflags +bitexact -flags:v +bitexact -flags:a +bitexact pixel-base.mp4
python3 - <<'PY'
from pathlib import Path
from runpy import run_path

append_metadata = run_path('tools/generate_pixel_mett_corpus.py')['append_metadata']
base = Path('pixel-base.mp4')
for layout, first in (('android', True), ('iso', False)):
    destination = Path(f'pixel-dual-mett-{layout}.mp4')
    append_metadata(base, destination, sequence=2, metadata_first=first, layout=layout)
PY
for layout in android iso; do
  base64 -w 76 "pixel-dual-mett-$layout.mp4" > "pixel-dual-mett-$layout.mp4.b64"
done
```

| Disposition des champs `mett` | SHA-256 du MP4 décodé |
| --- | --- |
| Android | `c7b7e038e54d936b4642c144cf59f72aee85f586759310ec6f6f9d2a5f4c2310` |
| ISO | `9a9310229a896ee3c4c8b0b03e07bde2427af98aef6ca5a800597cf72f022540` |

## Fixture Pixel HEVC en portrait à deux pistes `mett`

La mire synthétique contient 30 images HEVC Main BT.709 en plage complète, une rotation de −90° et un audio AAC LC stéréo muet à 48 kHz. Les images suivent une horloge de 90 kHz sans liste d’édition, avec un écart de cadence de 1 ms après la douzième image. La seconde piste `mett` contient un seul échantillon de durée nulle. L’archive doit restituer ses octets même lorsque FFprobe ne rapporte aucun paquet pour cette piste. Les données synthétiques sont distribuées sous AGPL-3.0-only.

```bash
ffmpeg -nostdin -hide_banner -v error -filter_threads 1 \
  -f lavfi -i 'testsrc2=size=96x72:rate=25' \
  -f lavfi -i 'anullsrc=r=48000:cl=stereo,atrim=end_sample=55296' -t 1.20 \
  -c:v libx265 -preset medium -profile:v main -crf 9 -pix_fmt yuv420p -g 25 -bf 0 \
  -x265-params 'pools=1:frame-threads=1:log-level=error:scenecut=0:range=full:colorprim=bt709:transfer=bt709:colormatrix=bt709' \
  -vf 'setsar=1,scale=in_range=tv:out_range=pc,settb=1/90000,setpts=N*3600+90*gte(N\,12)' \
  -fps_mode passthrough -enc_time_base:v filter -video_track_timescale 90000 \
  -color_range pc -tag:v hvc1 -c:a aac -profile:a aac_low -b:a 64k -use_editlist 0 \
  -fflags +bitexact -flags:v +bitexact -flags:a +bitexact pixel-portrait-base.mp4
PYTHONPATH=tools python3 - <<'PY'
from base64 import b64encode
from gzip import compress
from pathlib import Path
from textwrap import wrap
from generate_pixel_mett_corpus import append_metadata

fixture = Path('pixel-portrait.mp4')
append_metadata(Path('pixel-portrait-base.mp4'), fixture, sequence=4,
                metadata_first=True, layout='android', portrait=True)
encoded = b64encode(compress(fixture.read_bytes(), mtime=0)).decode('ascii')
Path('src/test/resources/media/pixel-portrait.mp4.gz.b64').write_text(
    '\n'.join(wrap(encoded, 76)) + '\n', encoding='ascii', newline='\n')
PY
```

Le MP4 décompressé fait 43 896 octets. Son SHA-256 est `1f66991553fcada6c2e6c21505830b89bd168c130497c5d8cafbf8a246e7b806`.

## Fixtures de ralenti HEVC à une piste `mett`

Les deux mires contiennent 30 images HEVC Main de 96 × 72, en BT.709 pleine plage, avec une rotation de −90°. L’horloge de lecture de 90 kHz présente deux écarts de cadence. Le fichier déclare une capture à 120 images/s. La piste audio AAC LC stéréo à 48 kHz présente un écart de 312 ticks après le premier paquet. La conservation du PCM décodé accompagne le contrôle de cette chronologie. La piste `mett` utilise le MIME Android `application/meta` répété, sans référence explicite ni montage. La mire admissible possède un paquet `mett` par image. La seconde s’arrête un paquet trop tôt. Les données de ces mires sont synthétiques et distribuées sous AGPL-3.0-only.

Régénérer les ressources depuis la racine du dépôt avec FFmpeg `n8.1.4-18-g22b33bc196-20261210` et les encodeurs `libx265` et `aac`.

```bash
ffmpeg -nostdin -hide_banner -v error -filter_threads 1 \
  -f lavfi -i 'testsrc2=size=96x72:rate=30' \
  -f lavfi -i 'sine=frequency=443:sample_rate=48000' -t 1.0 \
  -c:v libx265 -preset medium -profile:v main -crf 9 -pix_fmt yuv420p -g 6 -bf 0 \
  -x265-params 'pools=1:frame-threads=1:log-level=error:info=0:scenecut=0:range=full:colorprim=bt709:transfer=bt709:colormatrix=bt709' \
  -vf 'setsar=1,scale=in_range=tv:out_range=pc,setparams=range=full:colorspace=bt709:color_trc=bt709:color_primaries=bt709,settb=1/90000,setpts=N*3000+90*gte(N\,10)-90*gte(N\,20)' \
  -fps_mode passthrough -enc_time_base:v filter -video_track_timescale 90000 -movie_timescale 10000 \
  -color_range pc -colorspace bt709 -color_trc bt709 -color_primaries bt709 -tag:v hvc1 \
  -af 'atrim=end_sample=44032' -c:a aac -profile:a aac_low -ac 2 -b:a 64k \
  -avoid_negative_ts disabled -use_editlist 0 -movflags +write_colr+use_metadata_tags \
  -metadata 'com.android.capture.fps=120.000000' \
  -fflags +bitexact -flags:v +bitexact -flags:a +bitexact single-mett-base.mp4
PYTHONPATH=tools python3 - <<'PY'
from base64 import b64encode
from gzip import compress
from pathlib import Path
from textwrap import wrap

from generate_pixel_mett_corpus import append_slow_motion

for case, missing in (('slow-motion', False), ('missing-sample', True)):
    fixture = Path(f'pixel-single-mett-{case}.mp4')
    append_slow_motion(Path('single-mett-base.mp4'), fixture, missing_terminal=missing)
    encoded = b64encode(compress(fixture.read_bytes(), mtime=0)).decode('ascii')
    Path('src/test/resources/media', f'{fixture.name}.gz.b64').write_text(
        '\n'.join(wrap(encoded, 76)) + '\n', encoding='ascii', newline='\n')
PY
```

| Disposition synthétique | SHA-256 du MP4 décodé |
| --- | --- |
| 30 paquets `mett` alignés | `468f2a88e50e972daa70f1d858a978d1c66c5311052da5ab37de710d0638c0cd` |
| 29 paquets `mett` | `02f338a590eddd491d143a1ced68b9150f2ca7f7f6f4a3e512317ddc0f4c70d1` |

Les autres cas déplacent un horodatage interne à durée totale constante, remplacent le MIME, déforment la matrice d’affichage ou changent le transfert déclaré par `nclx` en gardant la valeur BT.709 du flux. Le test de publication compare les intervalles via les PTS adjacents et vérifie aussi la dernière durée. La dixième image dure 34,333 ms dans la source. À l’horloge Matroska, son bloc indique 33 ms et l’image suivante apparaît 34 ms plus tard.

## Fixture Pixel Motion Photo à trois pistes `mett`

La mire synthétique contient 30 images H.264 High BT.709 en plage complète à 25 images/s, une rotation de −90° et deux sinusoïdes sur une piste AAC LC stéréo à 48 kHz. La première durée audio crée un intervalle sans échantillons et les tables vidéo et audio finissent toutes deux par un échantillon de durée brute nulle. L’archive doit conserver les octets des trois échantillons `mett` de durée nulle, dont la piste ponctuelle qui n’apparaît pas dans les rapports de paquets FFprobe. Les données synthétiques sont distribuées sous AGPL-3.0-only.

```bash
ffmpeg -nostdin -hide_banner -v error -filter_threads 1 \
  -f lavfi -i 'smptebars=size=160x128:rate=25,setsar=1,scale=in_range=tv:out_range=pc,setparams=range=full:color_primaries=bt709:color_trc=bt709:colorspace=bt709' \
  -f lavfi -i 'aevalsrc=0.1*sin(2*PI*440*t)|0.1*sin(2*PI*733*t):s=48000' -t 1.20 \
  -c:v libx264 -preset medium -profile:v high -crf 6 -pix_fmt yuv420p -g 1 -bf 0 -threads:v 1 \
  -video_track_timescale 90000 -x264-params 'range=full:colorprim=bt709:transfer=bt709:colormatrix=bt709' \
  -color_range pc -c:a aac -profile:a aac_low -b:a 64k -use_editlist 0 \
  -fflags +bitexact -flags:v +bitexact -flags:a +bitexact ls-base.mp4
PYTHONPATH=tools python3 - <<'PY'
from base64 import b64encode
from gzip import compress
from pathlib import Path
from textwrap import wrap
from generate_pixel_mett_corpus import append_motion_photo

fixture = Path('ls-motion-photo.mp4')
append_motion_photo(Path('ls-base.mp4'), fixture)
encoded = b64encode(compress(fixture.read_bytes(), mtime=0)).decode('ascii')
Path('src/test/resources/media/pixel-motion-photo.mp4.gz.b64').write_text(
    '\n'.join(wrap(encoded, 76)) + '\n', encoding='ascii', newline='\n')
PY
```

Le MP4 décompressé fait 31 089 octets. Son SHA-256 est `46dc5ef2cd2e9d05bb66a172b43508a442a510b1e6beea0e7b82afa5a69f35e6`.

## Fixtures MP4 à sous-titres `tx3g`

Les deux mires synthétiques comportent 60 images H.264 progressives à 25 images/s et un audio AAC LC stéréo muet à 48 kHz. La vidéo commence à 120 ms et les cinq sous-titres en français reprennent ces 120 ms dans leurs horodatages MP4. La première mire contient du texte brut et la deuxième ajoute un enregistrement de style gras au premier sous-titre. Les données synthétiques sont distribuées sous AGPL-3.0-only.

Pour régénérer les deux ressources, utiliser FFmpeg `n8.1.4-18-g22b33bc196-20261210` et les encodeurs `libx264`, `aac` et `mov_text` depuis la racine du dépôt. Les tests chargent les MP4 encodés pour pouvoir être lancés également avec le FFmpeg embarqué par Slimdeo.

```bash
ffmpeg -nostdin -hide_banner -v error \
  -f lavfi -i 'testsrc=size=96x72:rate=25,format=yuv420p,setparams=range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709' \
  -f lavfi -i 'anullsrc=r=48000:cl=stereo' -t 2.40 \
  -c:v libx264 -preset veryfast -profile:v high -crf 9 -pix_fmt yuv420p -g 8 \
  -x264-params colorprim=bt709:transfer=bt709:colormatrix=bt709:chromaloc=0 \
  -c:a aac -profile:a aac_low -b:a 64k -threads:v 1 -fflags +bitexact -flags:v +bitexact -flags:a +bitexact tx3g-base.mp4
cp src/test/resources/media/tx3g-fixture.srt tx3g-plain.srt
sed 's/Été à l’écran\./<b>Été à l’écran.<\/b>/' tx3g-plain.srt > tx3g-styled.srt
for kind in plain styled; do
  ffmpeg -nostdin -hide_banner -v error \
    -itsoffset 0.120 -i tx3g-base.mp4 -i tx3g-base.mp4 -itsoffset 0.120 -i "tx3g-$kind.srt" \
    -map 0:v:0 -map 1:a:0 -map 2:s:0 -c:v copy -c:a copy -c:s mov_text \
    -metadata:s:s:0 language=fra -disposition:s:0 default+forced -fflags +bitexact -flags:s +bitexact "tx3g-$kind.mp4"
  base64 -w 76 "tx3g-$kind.mp4" > "tx3g-$kind.mp4.b64"
done
```

| Sous-titre | SHA-256 du MP4 décodé |
| --- | --- |
| Texte brut | `adf3998bb7b7e194747c60002b122b1f9a09c855603b198a987fea0652358ee8` |
| Premier sous-titre en gras | `6ea06d5da3e3d657db96bfd839722ef9d821da5c77a8443b9b3f581a897d1bd3` |

## Fixture QuickTime avec recadrage et rotation

La mire contient 24 images H.264 progressives à 20 images/s. Le raster de 1 440 × 1 080 est recadré à 1 308 × 980 puis tourné de −90°. Deux pistes `mebx` contiennent six échantillons synthétiques. La piste AAC LC mono à 44,1 kHz est silencieuse. Les images sont codées en intra pour que la conversion dispose d’une marge de taille avec un contenu déterministe. La compression gzip limite la place du MOV dans le dépôt. La réserve de qualification indépendante est produite par `tools/generate_quicktime_display_corpus.py`.

Reproduire la ressource depuis la racine du dépôt avec FFmpeg 7.1.6 `libx264` et AAC. La recette Maven utilise ensuite FFmpeg 8.1.4 et le vérificateur de Slimdeo.

```bash
ffmpeg -nostdin -hide_banner -v error -filter_threads 1 \
  -f lavfi -i 'smptebars=size=1440x1080:rate=20' -f lavfi -i 'anullsrc=r=44100:cl=mono' -t 1.20 \
  -c:v libx264 -preset veryfast -profile:v high -crf 20 -pix_fmt yuv420p -g 1 -bf 0 -threads:v 1 \
  -vf 'scale=1440:1080:flags=bicubic:out_range=full,setparams=range=full:color_primaries=smpte432:color_trc=bt709:colorspace=smpte170m' \
  -x264-params colorprim=smpte432:transfer=bt709:colormatrix=smpte170m:fullrange=on:chromaloc=0 -color_range pc \
  -video_track_timescale 600 -c:a aac -profile:a aac_low -b:a 64k \
  -fflags +bitexact -flags:v +bitexact -flags:a +bitexact fixture-display-base.mov
PYTHONPATH=tools python3 - <<'PY'
from base64 import b64encode
from gzip import compress
from pathlib import Path
from textwrap import wrap
from generate_quicktime_display_corpus import append_display_metadata

fixture = Path('fixture-displayed.mov')
append_display_metadata(Path('fixture-display-base.mov'), fixture, sequence=0)
encoded = b64encode(compress(fixture.read_bytes(), mtime=0)).decode('ascii')
Path('src/test/resources/media/quicktime-cropped-rotated.mov.gz.b64').write_text(
    '\n'.join(wrap(encoded, 76)) + '\n', encoding='ascii', newline='\n')
PY
```

Le MOV décompressé fait 39 928 octets. Son SHA-256 est `05afa1e6784c875986ea898307a3b19747d119eebd7fe50aba431854fcb9ac44`. Les mires de géométrie voisines sont construites par les tests en modifiant la matrice ou l’ouverture propre.

## Variantes QuickTime à cadence variable

`QuickTimeVariableTestMedia` reprend le MOV à recadrage et rotation ci-dessus et remplace uniquement la table vidéo `stts`. L’horloge de 600 ticks/s et la durée totale de 720 ticks sont conservées. Les 24 durées sont `20, 40, 25, 35, 18, 42, 20, 40, 25, 35, 18, 42, 20, 40, 25, 35, 18, 42, 20, 40, 25, 35, 24, 36` ticks. Le dernier paquet commence à 684 ticks et dure 36 ticks, soit 60 ms.

Le test reproduit la perte de durée dans un MP4 AV1 intermédiaire ordinaire. Il compare ensuite chaque début, durée et fin dans le MKV du parcours normal. Un nouveau remux décale le dernier PTS de 1 ms et allonge aussi sa durée de 1 ms. L’écart cumulé de 2 ms sur sa fin doit entraîner un refus avant la mesure VMAF.

Les variantes défavorables gardent les mêmes données vidéo. Deux tables `ctts` placent la deuxième image sur le PTS de la troisième ou au-delà, et une dernière durée nulle exerce le contrôle des durées. Le témoin quasi constant utilise deux durées de 31 ticks et 22 durées de 30 ticks. Son horloge reste à 600 ticks/s. La recette Linux d’annulation interrompt le remux de la mire variable et reprend la même ligne avec les fichiers protégés intacts.

## Fixture QuickTime à cadence fractionnaire de 29,97 images/s

La ressource `quicktime-fractional.mov.gz.b64` reprend la mire de recadrage avec 92 images et une horloge vidéo et film de 600 ticks/s. Pour la régénérer, reprends la commande ci-dessus avec `rate=30000/1001`, `-t 3.07` et ajoute `-movie_timescale 600`. Le reste du signal reste identique. Dans le script Python, écris la ressource `quicktime-fractional.mov.gz.b64` avec `sequence=0`. La taille du MOV décompressé est de 128 458 octets et son SHA-256 est `647d6b55b1943f841fe026aee2c95c04800589805c1717cbb176e5b059a50e20`.

Le test reprend les données et le calendrier audio et `mebx` de cette ressource. Il place les intervalles de 21 ticks aux indices 23 et 72 pour exercer les deux arrondis au pair. La variante de dérive place ces deux intervalles l’un après l’autre avec la même durée totale. Les autres variantes doublent un PTS, retirent la durée terminale ou raccourcissent l’édition vidéo. Les recettes de remplacement de source et de reprise après annulation exercent aussi ce profil.

## Fixtures AVC avec horloge de cadencement Sony

Quatre MP4 synthétiques contiennent les mêmes 30 images progressives H.264 à 25 images/s et deux sinusoïdes en PCM stéréo à 48 kHz. Trois déclarent une piste auxiliaire `rtmd` synthétique et la marque XAVC. La quatrième fournit le même marqueur vidéo sans piste caméra. Les données synthétiques sont distribuées sous AGPL-3.0-only.

Le message Picture Timing répète `pic_struct=0`, `clock_timestamp_flag=1`, `ct_type=0`, `nuit_field_based_flag=1`, `counting_type=3`, `discontinuity_flag=1`, `cnt_dropped_flag=0`, `n_frames=0` et un `time_offset` nul codé sur 24 bits. La mire nominale omet toute heure, minute ou seconde à chaque image. La mire « minuit » déclare explicitement 00:00:00:00 à la première image. FFprobe affiche le même libellé pour ces deux mires. La mire tardive déclare explicitement 00:00:01:00 à la trentième image. La piste auxiliaire contient uniquement un échantillon synthétique dont le test compare les octets et le minutage avec l’archive de la sortie.

Reproduire les ressources depuis la racine du dépôt avec FFmpeg `n8.1.4-18-g22b33bc196-20261210`, son encodeur `libx264` et Python 3.

```bash
python3 tools/generate_sony_picture_timing_fixtures.py src/test/resources/media
```

| Mire | SHA-256 du MP4 décodé |
| --- | --- |
| Horloge vide Sony | `426c12b4b05b0a6cd6f6025715ecbbebb67a82543effc9d1fab57be170bee64d` |
| Minuit explicite | `7a761f550d7bedf41ea5a3c4d917f553bb4bd25948b6bf98d9e40606aa05bebf` |
| Horloge tardive | `9016c795a92372d9bdc36705561f26b0ebfda79c484b62712db8c2010e4a1079` |
| Horloge vide sans piste caméra | `2defaa489bb018ab06b9375e346b071986213f90ae21adefcd355ca4cb23a1ba` |
