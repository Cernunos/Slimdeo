# Pixel 6 Windows pilot — 2026-12-16

## Scope and artifact identity

The maintainer tested the Windows x64 development installer from PR #72, Installable beta workflow [49661823825](https://github.com/Cernunos/Slimdeo/actions/runs/49661823825), artifact `slimdeo-beta-windows-x64` ID 16938716793, GitHub archive digest SHA-256 `aafef357ca16b1dc5ebce79ba34ac12618dabccdb08bb7ae82703b2161c98a07`. The user-provided anonymized batch export identifies version 0.1.7 and build revision `bc102dc2f889f6c0573bff151554a5e859dd3a92`. GitHub comparison shows zero file changes from reviewed PR head `f2bc593c5d3a2decf9fbbc3306ed524b12993183` to that build revision and to merged main `a1eafc05e4c0c3c77d4737ee8ed6e912afddf0a9`. The exact downloaded ZIP digest was not independently supplied by the maintainer. Both PR workflows passed. No source media, thumbnails, filenames, paths, private metadata or media hashes are published here.

Physical pilot: nine authorized Pixel 6 MP4 clips, H.264 and HEVC, landscape and portrait, source sizes 1,863,083–197,189,261 bytes. No very large files. The maintainer explicitly accepted the results UI and reported all nine conversions visually satisfactory. This is a partial physical receipt, not complete release acceptance.

## Reported batch outcome

| Measure | Observed |
| --- | ---: |
| Rows / published / output status MATCHES | 9 / 9 / 9 |
| Source bytes | 361,281,296 |
| MKV bytes | 94,437,035 |
| Potential savings | 266,844,261 bytes (73.8605%) |
| Recorded full-video VMAF | 95.039628–98.963997 points; 9/9 at target 95 |
| Recorded chroma gates | 9/9 measured and met; lowest recorded chroma PSNR 39.336319 dB |
| Cumulative measured stage costs | 596.592617 s (9 min 56.593 s) |
| Per-row cumulative costs | 10.245–220.894 s |
| Actual batch wall duration | Unknown |
| Complete durable proof receipts | Unknown on 9/9 published rows |

The savings are potential, not reclaimed disk usage. Output MATCHES is the application's recorded availability check, not an independent full original integrity receipt. The tester validated the UI but did not report all individual analysis progress, cancellation/recovery, minimum-size, keyboard, offline, cloud or startup tests.

### Measured cost distribution

| Stage | Cumulative s | Share |
| --- | ---: | ---: |
| Validating | 73.070 | 12.2% |
| Sampling / excerpt search | 318.348 | 53.4% |
| Final encoding | 68.985 | 11.6% |
| Verifying | 133.201 | 22.3% |
| Publishing | 2.988 | 0.5% |

This is a stage-cost attribution, not total wall-clock or CPU utilization, and it does not identify disk/network wait or exact GPU opportunity. The screenshots indicate a synchronization-folder path; no evidence establishes hydration or I/O delay. Preserve full-video verification and original safety. The largest measured cost is excerpt search, so later performance work should profile its native operations/attempts on identical media before changing recipes; do not extend the frozen release scope solely due to perceived slowness.
