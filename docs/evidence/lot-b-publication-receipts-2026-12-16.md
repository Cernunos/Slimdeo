# Lot B — versioned publication receipts (2026-12-16)

Baseline `f1c0530b9c89c44cd706e12a8e05766a34aabde7` is merged main after [PR #79](https://github.com/Cernunos/Slimdeo/pull/79), matching tree `b0ad7dae583945cfb6f2c31d863a7b419ea57ab6` on qualified head `0d758e881c5d0393091b4a00da0d947432fff2aa`. Exact-head [CI](https://github.com/Cernunos/Slimdeo/actions/runs/49804546620) and [Installable beta](https://github.com/Cernunos/Slimdeo/actions/runs/49804546628) passed on the first attempt. The [post-merge CI](https://github.com/Cernunos/Slimdeo/actions/runs/49809269003) passed. The maintainer reported successful local testing of the merged change. Detailed physical release acceptance stays scheduled for Lot C.

## Result

The previous row result preserved score, chroma and passage measurements, but it dropped the full-file coverage, model, frame counts and media gates that allowed the decision. The attempt journal can contain measurements for settings or candidates that were never published. Batch proof coverage consequently marked every publication as unknown.

The eligible result now carries a small versioned publication receipt. It is persisted in the existing result record when PREPARED is written after the candidate match. The publication and recovery paths preserve it with the result, while refused or interrupted candidates contribute no published proof. The receipt adds no verification pass or filesystem read. The [domain contract](../domain-model.md#outcome-and-estimates) describes how historical proof coverage, target compliance and present output availability are presented. Only the approved anonymous projection enters the export.

## Verification

- Offline packaging preflight passed with a fresh wrapper home seeded from the SHA-256-verified Maven 3.10.3 distribution.
- Focused native-enabled Maven run declared 318 tests, passed 317 and skipped one platform-specific case. ArchUnit and Java quality limits passed. The focused run used the CI-pinned Linux FFmpeg archive, SHA-256 `29e752328512a07c005c119a08569aec1698e4250479730aad0e06da7a5cc3d9`.
- The real batch conversion verifies the actual model, frame count and encoder recipe after restart. Tests cover live/restored equality, prepared-to-published and archived receipts, proof coverage after a changed or inaccessible destination, old and unrecognized receipts, required fields for a recognized receipt, the effective per-row recipe, and report parity and privacy. The independent source and candidate read-count assertions remain active.
- JavaFX checks passed with a virtual display. They exercised French and German result layouts, mixed proof coverage, narrow layout, keyboard focus and the progress view. Message-format checks exercised the proof summary in all 12 languages. The `Messages` legacy size cap decreased from 566 to 542 lines.
- Python checks passed for Maven preparation (18/18), packaging (9 passed, three platform skips), Windows resources (1/1), CRF (28/28) and AMF (15/15).
- Full local and exact-head delivery qualification are tracked in the pull request.
