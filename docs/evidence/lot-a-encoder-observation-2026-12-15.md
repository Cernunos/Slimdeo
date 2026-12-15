# Lot A — native encoder and attempt observation (2026-12-15)

**Scope:** second sequential increment, partial A1/A2, not release qualification. Base `809687685a2ebc71176596b8d2910d1e052fb0df` (PR #64 merged; five successful GitHub workflows). Tested code/tests/tools commit `b5cbd36e8bca87113fc7e67b60b5610fc8cdbcb4`; tree `6d89d74afb5379c251fffeda541dffbe1dc63619` verified identical locally and on GitHub. See [architecture](../architecture.md#execution-observations-native-invocation-and-attempts) for the contract.

## Implementation and test evidence

- Shared typed snapshots, observed effective native argv, separate excerpt and full-file attempt bounds, compiled with existing Java 25. No new dependency, no application policy change. No parsing of native logs or use of private arguments as display strings. Python mirror accepts legacy and extended fixed-schema records; unknown/unsupported native settings remain absent.
- Targeted Java tests: 165 cases passed on the first implementation. The full verify below includes the subsequent 12-language bounded-attempt formatting assertions and real native launch assertions. Architecture and Java complexity rules were not relaxed.
- Python: 19 batch/search tests, 14 AMF qualification tests, one Windows packaging-resource test, all passed. Compiled the adaptive, protected/history and AMF overlays against the changed production classes; the AMF executable command contract passed, including identification of actual `av1_amf` and Q index 160 after rewrite. This is a command contract only; no AMF encode or physical GPU qualification was performed.
- Qualified Linux verify: JDK Temurin 25.0.5.1+2, Maven 3.10.3 matching the wrapper (offline), FFmpeg/ffprobe n8.1.4-18-g22b33bc196-20261210. `mvn --offline --batch-mode --no-transfer-progress -Dmedia.integration=true -Dav1.integration=true -Dslimdeo.media.dir=<qualified-bin> verify`: **912 cases, 894 executed, 18 skipped, 0 failures or errors, BUILD SUCCESS, 3m43s.** Skips: 13 Windows-only tests, four tests requiring separate test volumes, one Linux session-bus/GIO peer unavailable due to sandbox socket restrictions.

## Synthetic two-row real pipeline smoke

Used the qualification driver with target 95 and only base CPU classes, both sources in a new local directory. First source is the same H.264 synthetic clip as the first fingerprint increment (640×360, 25 fps, 3 s, 75 frames, silent). Second generated with qualified FFmpeg:

```sh
ffmpeg -f lavfi -i testsrc2=size=352x288:rate=25,format=yuv422p10le -t 1.24 -c:v libx264 -preset ultrafast -profile:v high422 -crf 8 -pix_fmt yuv422p10le -x264-params colorprim=bt709:transfer=bt709:colormatrix=bt709 -an source422.mkv
```

| Synthetic source | Observed encoder | Original bytes | Published bytes | Integral VMAF | Original hash unchanged |
| --- | --- | ---: | ---: | ---: | --- |
| H.264 SDR 4:2:0 | libsvtav1, CRF 38 | 584568 | 206341 | 96.249757 | yes |
| H.264 SDR 4:2:2 10-bit | libaom-av1, CRF 38 | 367106 | 38079 | 97.517724 | yes |

Both PUBLISHED. All 33 anonymous progress records matched the Python schema. For both rows, the actual native encoder appeared during SAMPLING, ENCODING and VERIFYING. The observed encoding and verification updates retained the same native setting; no setting was invented before process launch. The bound was five possible settings, not five predicted attempts. Full-source hashes were unchanged. The clips are very short synthetic pipeline smokes, not representative compression ratios, physical performance comparisons or new media-profile qualification.

## Remaining work and limits

A1–A3 remain open: measured stage/row/run timing, robust ETA or unknown, heartbeat and evidenced wait, remaining fingerprint/availability paths, explicit fallback reasons, early durable anonymous checkpoints and interruption/resumption. The application still uses CPU-first production policy. Experimental AMF launch observations do not prove GPU initialization, hardware acceleration or successful completion. No existing prepared qualification kit or installer was regenerated. The JavaFX text formatting was tested, but rendered layout, accessibility, physical large-batch responsiveness, Windows PowerShell 5.1 and exact installer artifacts remain to be qualified. The results projection and final summary UI (A4/A5) follow this work. See the [release plan](../release-0.2.0.md) and [next increment](../prompt-prochain-lot.md).
