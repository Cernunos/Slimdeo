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
