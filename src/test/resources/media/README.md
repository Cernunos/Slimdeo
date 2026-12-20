All synthetic fixture data are AGPL-3.0-only. The generation commands and fingerprints below are unchanged from the audited reference; do not replace localized payload examples.

# QuickTime fixture with two mebx tracks

30 progressive H.264 frames at 25 fps, silent AAC LC mono 44.1 kHz, distinct metadata keys and starting times. Synthetic AGPL-3.0-only. Regenerate from repository root with FFmpeg n8.1.4-18-g22b33bc196-20261210 and libx264.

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

Decoded MOV SHA-256: `ac677a318853cc6b4b49a40199540bce39c8287eb344fc802cf20dbcea26ee34`.

## MP4 fixtures with two mett tracks

Same 30 HEVC Main full-range SDR BT.709 frames at 25 fps, silent AAC LC stereo 48 kHz. Android repeated MIME vs ISO empty encoding; offsets 94 and 263 ms. Same FFmpeg with libx265.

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

Android: `c7b7e038e54d936b4642c144cf59f72aee85f586759310ec6f6f9d2a5f4c2310`; ISO: `9a9310229a896ee3c4c8b0b03e07bde2427af98aef6ca5a800597cf72f022540`.

## Portrait Pixel HEVC with two mett tracks

30 full-range HEVC Main BT.709 frames, -90° rotation, silent stereo AAC LC 48 kHz. 90 kHz clock, 1 ms variation after frame 12, no edit list. Second mett has one zero-duration sample; archive bytes even when ffprobe reports no packet.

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

Decoded MP4 43,896 bytes, SHA-256 `1f66991553fcada6c2e6c21505830b89bd168c130497c5d8cafbf8a246e7b806`.

## HEVC slow-motion single mett fixtures

30 HEVC Main 96×72 full-range BT.709, -90°, 90 kHz clock with two cadence variations, capture 120 fps. AAC LC stereo 48 kHz has 312 ticks offset after first packet. Android repeated application/meta MIME, no explicit reference/edit; compare decoded PCM and timing. Valid one sample per frame, invalid one missing terminal sample. Regenerate with qualified libx265 and AAC.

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

Aligned 30 packets: `468f2a88e50e972daa70f1d858a978d1c66c5311052da5ab37de710d0638c0cd`; missing terminal (29): `02f338a590eddd491d143a1ced68b9150f2ca7f7f6f4a3e512317ddc0f4c70d1`. Other tests shift an internal timestamp, alter MIME/display matrix or conflict nclx vs stream BT.709. Frame 10 is 34.333 ms in source; Matroska block 33 ms and next PTS 34 ms later. Check adjacent PTS and final duration.

For `pixel-single-mett-srgb-24khz.mp4.gz.b64`, generate a 30-frame limited-range sRGB variant with stereo AAC LC at 24 kHz. The same metadata builder introduces the 312-tick gap after the first audio packet. The integration test sets the identity display matrix and adds an empty 77-tick audio edit. It verifies the complete output and rejects a 25 ms audio shift with unchanged decoded samples.

```bash
ffmpeg -nostdin -hide_banner -v error -filter_threads 1 \
  -f lavfi -i 'testsrc2=size=96x72:rate=30' \
  -f lavfi -i 'aevalsrc=0.1*sin(2*PI*440*t)|0.1*sin(2*PI*733*t):s=24000' -t 1.0 \
  -c:v libx265 -preset medium -profile:v main -crf 9 -pix_fmt yuv420p -g 6 -bf 0 \
  -x265-params 'pools=1:frame-threads=1:log-level=error:info=0:scenecut=0:range=limited:colorprim=bt709:transfer=iec61966-2-1:colormatrix=bt709' \
  -vf 'setsar=1,setparams=range=limited:colorspace=bt709:color_trc=iec61966-2-1:color_primaries=bt709,settb=1/90000,setpts=N*3000+90*gte(N\,10)-90*gte(N\,20)' \
  -fps_mode passthrough -enc_time_base:v filter -video_track_timescale 90000 -movie_timescale 24000 \
  -color_range tv -colorspace bt709 -color_trc iec61966-2-1 -color_primaries bt709 -tag:v hvc1 \
  -af 'atrim=end_sample=22528' -c:a aac -profile:a aac_low -ac 2 -b:a 64k \
  -avoid_negative_ts disabled -use_editlist 0 -movflags +write_colr+use_metadata_tags \
  -metadata 'com.android.capture.fps=120.000000' \
  -fflags +bitexact -flags:v +bitexact -flags:a +bitexact single-mett-srgb-24khz-base.mp4
PYTHONPATH=tools python3 - <<'PY'
from base64 import b64encode
from gzip import compress
from pathlib import Path
from textwrap import wrap

from generate_pixel_mett_corpus import append_slow_motion

fixture = Path('pixel-single-mett-srgb-24khz.mp4')
append_slow_motion(Path('single-mett-srgb-24khz-base.mp4'), fixture)
encoded = b64encode(compress(fixture.read_bytes(), mtime=0)).decode('ascii')
Path('src/test/resources/media', f'{fixture.name}.gz.b64').write_text(
    '\n'.join(wrap(encoded, 76)) + '\n', encoding='ascii', newline='\n')
PY
```

Decoded MP4 47,789 bytes, SHA-256 `ad6b0cd5d407665837a04e98b28f34219046deb10865c102608abaed341a9948`.

The leading-edit fixture has 15 video frames and 14 `mett` samples whose intervals match the video starting at its second frame. The version 1 edit describes a 167-tick gap at the 10 kHz movie clock. Its presentation reports start at 1503 ticks at 90 kHz. The unedited packet reports start at zero. The test checks both reports and the original movie box.

```bash
ffmpeg -nostdin -hide_banner -v error -filter_threads 1 \
  -f lavfi -i 'color=c=red:size=96x72:rate=60' \
  -f lavfi -i 'anullsrc=channel_layout=stereo:sample_rate=48000' -t 0.25 \
  -c:v libx265 -preset medium -profile:v main -crf 9 -pix_fmt yuv420p -g 6 -bf 0 \
  -x265-params 'pools=1:frame-threads=1:log-level=error:info=0:scenecut=0:range=full:colorprim=bt709:transfer=bt709:colormatrix=bt709' \
  -vf 'setsar=1,scale=in_range=tv:out_range=pc,setparams=range=full:colorspace=bt709:color_trc=bt709:color_primaries=bt709,settb=1/90000,setpts=N*1500+30*gte(N\,5)-30*gte(N\,10)' \
  -fps_mode passthrough -enc_time_base:v filter -video_track_timescale 90000 -movie_timescale 10000 \
  -color_range pc -colorspace bt709 -color_trc bt709 -color_primaries bt709 -tag:v hvc1 \
  -c:a aac -profile:a aac_low -ac 2 -b:a 64k -avoid_negative_ts disabled -use_editlist 0 \
  -movflags +write_colr -fflags +bitexact -flags:v +bitexact -flags:a +bitexact mett-leading-base.mp4
PYTHONPATH=tools python3 - <<'PY'
from base64 import b64encode
from gzip import compress
from pathlib import Path
from textwrap import wrap

from generate_pixel_mett_corpus import append_slow_motion

fixture = Path('pixel-single-mett-leading-edit.mp4')
append_slow_motion(Path('mett-leading-base.mp4'), fixture, leading_edit=True)
encoded = b64encode(compress(fixture.read_bytes(), mtime=0)).decode('ascii')
Path('src/test/resources/media', f'{fixture.name}.gz.b64').write_text(
    '\n'.join(wrap(encoded, 76)) + '\n', encoding='ascii', newline='\n')
PY
```

The decoded fixture is 2,996 bytes with SHA-256 `d0287461ea458f6a6a6f7bc7018fba8b9d492f8adff2dfedc167e03ec8bf731c`.

## Pixel Motion Photo with three mett tracks

30 H.264 High full-range BT.709 frames at 25 fps, -90° rotation, two sine waves AAC LC stereo 48 kHz. Initial audio gap, last video/audio table duration zero. Archive three zero-duration mett samples, including point track omitted by ffprobe packet reports.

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

Decoded MP4 31,089 bytes, SHA-256 `46dc5ef2cd2e9d05bb66a172b43508a442a510b1e6beea0e7b82afa5a69f35e6`.

## MP4 tx3g subtitle fixtures

60 progressive H.264 frames at 25 fps, silent stereo AAC LC 48 kHz; video and five French subtitle events start with 120 ms offset. Plain versus first-event bold style. French test content is deliberately retained. Use qualified libx264, AAC, mov_text; encoded resources allow private FFmpeg tests.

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

Plain: `adf3998bb7b7e194747c60002b122b1f9a09c855603b198a987fea0652358ee8`; styled: `6ea06d5da3e3d657db96bfd839722ef9d821da5c77a8443b9b3f581a897d1bd3`.

## QuickTime crop and rotation

24 progressive H.264 frames at 20 fps, 1440×1080 cropped to 1308×980 then -90° rotation; two mebx tracks with six samples, silent mono AAC LC 44.1 kHz. Intra encoding provides size headroom. Independent reserve generated by tools/generate_quicktime_display_corpus.py. Generate with FFmpeg 7.1.6 libx264/AAC; Maven checks with 8.1.4.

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

Decoded MOV 39,928 bytes, SHA-256 `05afa1e6784c875986ea898307a3b19747d119eebd7fe50aba431854fcb9ac44`. Adjacent geometry tests modify display matrix or clean aperture.

## Variable-cadence QuickTime variants

QuickTimeVariableTestMedia changes only stts in the cropped/rotated fixture. Clock 600 ticks/s, duration 720 ticks. Durations: 20, 40, 25, 35, 18, 42, 20, 40, 25, 35, 18, 42, 20, 40, 25, 35, 18, 42, 20, 40, 25, 35, 24, 36 ticks. Last packet starts 684 ticks and lasts 36 (=60 ms). Test intermediate AV1 MP4 lost terminal duration; compare every MKV start/duration/end. A +1 ms last PTS and +1 ms duration causes 2 ms terminal drift and must reject before VMAF. Negative variants: duplicate/reordered ctts PTS, zero final duration. Quasi-constant: two 31 ticks, 22 30 ticks; Linux cancellation and recovery protect files.

## Fractional 29.97 fps QuickTime

For quicktime-fractional.mov.gz.b64 regenerate crop fixture at rate=30000/1001, -t 3.07, -movie_timescale 600, sequence=0, 92 frames; unchanged signal. Decoded MOV 128,458 bytes, SHA-256 `647d6b55b1943f841fe026aee2c95c04800589805c1717cbb176e5b059a50e20`. Place 21-tick intervals at indices 23 and 72 (tie-even rounding); drift variant adjacent intervals same total; duplicate PTS, missing final duration and shortened video edit reject. Source replacement and interrupted recovery exercised.

## Sony AVC picture timing fixtures

Four MP4s, 30 progressive H.264 frames at 25 fps, stereo PCM sine waves 48 kHz. Three have synthetic rtmd and XAVC mark, fourth video-only clock. Picture Timing: pic_struct=0, clock_timestamp_flag=1, ct_type=0, nuit_field_based_flag=1, counting_type=3, discontinuity_flag=1, cnt_dropped_flag=0, n_frames=0, 24-bit zero time_offset. Nominal omits hours/minutes/seconds; midnight explicitly 00:00:00:00 at first frame; ffprobe same label. Late marker 00:00:01:00 at frame 30; camera archive verified. Regenerate with qualified FFmpeg/libx264 and Python.

```bash
python3 tools/generate_sony_picture_timing_fixtures.py src/test/resources/media
```

| Fixture | Decoded MP4 SHA-256 |
| --- | --- |
| Empty Sony clock | `426c12b4b05b0a6cd6f6025715ecbbebb67a82543effc9d1fab57be170bee64d` |
| Explicit midnight | `7a761f550d7bedf41ea5a3c4d917f553bb4bd25948b6bf98d9e40606aa05bebf` |
| Late clock | `9016c795a92372d9bdc36705561f26b0ebfda79c484b62712db8c2010e4a1079` |
| Empty clock without camera track | `2defaa489bb018ab06b9375e346b071986213f90ae21adefcd355ca4cb23a1ba` |
