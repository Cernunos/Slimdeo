# Lot A — desktop execution checkpoints (2026-12-15)

**Scope:** fifth sequential increment, partial A1–A3. Exact base main `0409b0af943a177952407ba1f769b29bdbe5f145` (PR #67 merged; five successful pull-request workflows). Code/tests/tools commit `ce64ac585dedb961f1fef75ed4d8452bfcf41ff5`, tree `d8728027abdd46f6e4bebc00921e345973751859` (local and remote Git trees identical). Canonical contract: [desktop execution checkpoint](../architecture.md#desktop-execution-checkpoint).

## Implementation and local evidence

- Shared durable execution lifecycle for desktop, benchmark, retry and resume; one execution monitor and existing bounded presentation mechanisms. No change to encoding recipes, independent publication proofs, qualified media profiles or GPU routing.
- Atomic anonymous latest-run checkpoint from before preparation/recovery, immediate transitions and coalesced intermediate updates, explicit terminal status. Independent from the private durable queue. Exposed through Help in all twelve supported languages and removed by local-data purge.
- Targeted Java suite: 216 cases passed, zero failures/errors/skips, including architectural and complexity gates, both checkpoint tests, cancellation flag, state purge, pause/resume, localization and message formats.
- Python qualification suites: 26 CRF and 14 AMF cases passed, zero failures/errors.
- Full Java media/AV1 verify: 933 cases registered, 915 executed successfully, 18 skipped, zero failures/errors; BUILD SUCCESS in 3 min 13 s (Java 25, qualified local media tools; both integration flags enabled). Skips: 13 Windows-only cases, four dedicated disk-root cases and one Linux sleep-inhibitor assumption.

## Real synthetic CPU smoke

Qualified bundled FFmpeg and the newly compiled benchmark driver/overlays, one H.264 synthetic fixture, target 95, two processing threads; the same fixture as the preceding increment. Both arms created their own valid schema-1 checkpoint, COMPLETE with last row PUBLISHED and resolved count 1. Both checkpoints exclude the input filename, private path and source digest. The outer campaign summary was complete.

| Arm | Original bytes | Published bytes | Full-video VMAF | Original hash unchanged |
| --- | ---: | ---: | ---: | --- |
| Baseline | 584568 | 206341 | 96.249757 | yes |
| Adaptive | 584568 | 206341 | 96.249757 | yes |

Both saved 378,227 bytes (64.70%); colour checks also preserved identical measured results (75 frames, minimum Cb 37.808752 dB, Cr 37.064191 dB with required 20 dB). This is functional non-regression evidence, not a performance or broader media-profile qualification.

## Abrupt local process interruption

Two independent copies of the synthetic fixture were processed via the exact compiled driver in a newly isolated POSIX process group. A local polling observer parsed the checkpoint and sent SIGKILL to that owned group upon the named observed phase. The driver exit code was -9 in both cases; the latest JSON remained parseable, the source SHA-256 remained unchanged, and no MKV appeared in the publication directory.

| Observed interruption phase | Last stored run status | Last stored stage |
| --- | --- | --- |
| Before first row | PREPARING | absent |
| Full verification | RUNNING | VERIFYING |

An abrupt stop cannot report CANCELLED in advance; last-known RUNNING does not assert liveness. The deterministic Java pause/resume and cancellation tests also passed. This experiment is not a physical power-loss, Windows process-tree or exact-installed-application recovery qualification.

## Limits and handoff

The Help path was compiled and all localization keys/format arguments passed tests; rendered JavaFX was not exercised because no display/Xvfb was available. No physical Windows 11/OneDrive test or new installer/kit publication. The checkpoint starts on conversion lock acquisition, not application startup or lock contention. Draft analysis, preparation/recovery progress, remaining candidate integrity reads and known availability/refusal/fallback presentation are still release work; the standalone launcher boundary before Python is also unqualified. A last observation is not a live wait-cause diagnosis. No new media read; checkpoint-write overhead not yet isolated in a long-run measurement. The schema deliberately omits unavailable fields, including native invocation on terminal observations without that information. No A1–A3 gate is closed solely by this increment. Continue with the [next increment](../prompt-prochain-lot.md); A4/A5 follow. No merge or release.
