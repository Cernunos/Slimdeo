# Lot B — Windows installer UI gate (2026-12-16)

## Baseline

The starting revision was `d19e310dae8e6cfaa3e66ab163ccbeec78b6f45e`. Its tree `5ced83d8771cf1231c98413652382f5ebc2a7388` matches the head `ef626f6772b596ace5fb0f2f54854dfe11d1a16e` of PR #80. Both required qualification workflows succeeded on that head on their first attempt, and CI passed again on the merge revision. The maintainer reported a successful local software test. [PR #80](https://github.com/Cernunos/Slimdeo/pull/80) · [CI](https://github.com/Cernunos/Slimdeo/actions/runs/49814051467) · [Installable beta](https://github.com/Cernunos/Slimdeo/actions/runs/49814051433) · [Merge CI](https://github.com/Cernunos/Slimdeo/actions/runs/49822196884)

The six preceding PRs ran both wizard checks on the `windows-2025-vs2026` image. Each pair of checks printed a matching EXE SHA-256, a verified English wizard in automatic mode, a verified wizard in forced French, and successful cancellation in both cases. Both steps used `continue-on-error`, so a failed assertion could still have allowed a qualified artifact upload.

| PR | Windows x64 qualification log |
| --- | --- |
| #75 | [Wizard checks](https://github.com/Cernunos/Slimdeo/actions/runs/49767299913/job/153339421241) |
| #76 | [Wizard checks](https://github.com/Cernunos/Slimdeo/actions/runs/49780165523/job/153365918255) |
| #77 | [Wizard checks](https://github.com/Cernunos/Slimdeo/actions/runs/49787998347/job/153395869133) |
| #78 | [Wizard checks](https://github.com/Cernunos/Slimdeo/actions/runs/49794516919/job/153415974441) |
| #79 | [Wizard checks](https://github.com/Cernunos/Slimdeo/actions/runs/49804546628/job/153451010068) |
| #80 | [Wizard checks](https://github.com/Cernunos/Slimdeo/actions/runs/49814051433/job/153485348807) |

## Delivery checks

- The package qualifier compares the staged installer with the SHA-256 recorded before the installation tests. The wizard gate selects the single staged EXE, reads its manifest entry, and checks its SHA-256 before and after each interaction. [Package qualification](../../packaging/qualify.py) · [Wizard gate](../../packaging/windows/qualify_ui_gate.ps1)
- The gate requires automatic language selection, forced French, the localized welcome controls, branded screenshots and clean cancellation. A third launch forces English and checks that the qualifier verifies the English controls, cancels cleanly and refuses the intentionally incorrect French expectation. A timeout, any other error or acceptance of that expectation fails the gate. [Wizard check](../../packaging/windows/qualify_ui.ps1)
- The qualified Windows x64 bundle is uploaded only after the gate succeeds. It includes a transcript, both verified screenshots and the exact EXE. A failed gate can upload its transcript and any verified screenshots separately. Windows Arm qualification depends on the Windows x64 job. [Installable beta workflow](../../.github/workflows/packaging.yml)

## Verification

- The workflow passed `actionlint` and both PowerShell scripts passed parser validation. Eight local control-flow fixtures exercised successful qualification, a missing dialog, unexpected language, acceptance of an incorrect expectation, an unrelated error, a wrong digest, duplicate entries and multiple EXEs. The fixtures use a simulated wizard on Linux and verify the exit status, transcript and isolation of failure diagnostics.
- Offline Maven packaging preflight succeeded with Temurin 25.0.5.1 and wrapper-pinned Maven 3.10.3. The Python suites passed 18 Maven preparation, 9 package qualification, 1 Windows resource, 28 CRF and 15 AMF tests, with 3 platform-dependent package qualification cases skipped locally.
- Offline Maven verify with native media and AV1 integration enabled passed 976 of 998 Java tests, with 22 conditional skips and zero failures or errors. The qualified Linux FFmpeg tool archive had SHA-256 `29e752328512a07c005c119a08569aec1698e4250479730aad0e06da7a5cc3d9`.
- Exact-head Windows UI Automation, native installation qualification and CI results belong to the PR and its GitHub Actions runs. Physical Windows and Ubuntu acceptance of the release candidate is scheduled in Lot C. [Release qualification](../qualification.md#physical-candidate-instructions)
