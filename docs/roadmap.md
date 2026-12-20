# Post-0.2.0 roadmap

The [0.2.0 release plan](release-0.2.0.md) is the only current release scope. All items here are **deferred** unless the maintainer explicitly approves a release-blocking exception. Their eventual version/order is determined by independent evidence and user value after 0.2.0; 0.2.x/0.3.0 are planning horizons, not promises.

| Theme | Deferred work | Evidence needed / dependency |
| --- | --- | --- |
| AMD hardware | First resolve the [1080p dimensions rejection](evidence/amd-amf-pilot-2026-12-15.md), then retry short synthetic and independently captured eligible clips; product AMF integration, additional GPU/driver and 4K/10-bit/portrait/full-range profiles | [Standalone qualification](qualification-av1-amf-windows.md), valid physical comparison on eligible real clips, no lost publications, size/time trade-offs and licensing/packaging; CPU fallback maintained |
| More hardware | AMD VA-API on Ubuntu, NVIDIA NVENC, independent hardware decoding | OS/API/device/driver/profile-specific session, verified output and end-to-end benefit; multiple-device and driver-change cases |
| CRF search research | Compare adaptive search and local statistics with lightweight predictors and an optional collective prior | [Adaptive encoding study](research-adaptive-crf.md), independent chronological cohorts at targets 95/97/99, paired CPU time and savings, preserved proof, and an independently reviewed privacy and offline design before any upload pilot |
| Local visual fidelity | Stronger worst-passage rule | Calibrate using independent SDR real clips and blinded A/B; preserve existing full-video gate; characterize overhead |
| Minimum size reduction | Let users set the minimum saving that justifies a conversion, with examples of 5%, 15%, 25% and 40%. Publish a result only when its verified saving and its full-video quality each meet the selected threshold. | Define saving as `(original bytes − output bytes) / original bytes`. Test exact threshold boundaries, batch reporting for insufficient savings, and original preservation. |
| New formats | AV2/MKV, verified lossless mode; HDR and expanded audio/track handling | Independent decode/mux interoperability, pixel/sample equality for lossless, appropriate HDR metrics; separate qualification |
| Archive media | Motion JPEG QuickTime (Olympus), earlier Sony MP4/AVCHD/TS, unqualified mett/audio 24 kHz, disputed HEVC rendering | Prioritize using actual inventory and independent authorized captures; explicit transform consent where required |
| Performance | Further analysis/space projection profiles, read consolidation and CRF/scheduling changes beyond release needs | Before/after measures, unchanged proofs, independent reserve, observed costs and resource budgets |
| Quality engineering | Broader mutation testing, selected static-analysis/dependency checks, stronger crash/power-loss testing | Extend baseline from Lot B; use meaningful decision coverage; qualify real filesystem limits |
| Distribution | Broader CPU/OS matrix, Snap Store strict confinement, Flatpak/Flathub, improved signing pathways | Independent physical install/access/upgrade/recovery and licensing; separate channel decision |
| Product refinements | Other usability/feature requests after RC | Record outcome, priority, acceptance and evidence first; no silent expansion of release scope |

Historical experiments and delivered capabilities are indexed in [evidence](evidence/README.md). An experiment is not a production feature. Avoid revisiting research until new evidence changes the decision.
