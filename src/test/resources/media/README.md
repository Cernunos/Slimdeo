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
