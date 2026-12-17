# Lot C1 — 0.2.0-rc.1 candidate freeze (2026-12-17)

The starting main was `cc069a9306177177d692552415cacb60cae386e4` after PR #84. The candidate label is 0.2.0-rc.1. The application version, installer version and qualification expectations use the 0.2.0 version from the POM. The package workflow embeds and qualifies the exact candidate commit. The candidate PR records the exact source SHA, required checks, artifact IDs and SHA-256 values. [PR #84](https://github.com/Cernunos/Slimdeo/pull/84)

| Gate | Evidence required |
| --- | --- |
| Artifact identity | SHA-256 for the downloaded archive, installer, app image, corresponding media sources and component inventory. Verify the app version and source revision in the launcher and installed qualification receipt. |
| Installed paths | Public-beta upgrade, same-batch interruption and resume, current candidate reinstall, kept original and output bytes, Windows wizard and Windows 11 Arm smoke. The automated Ubuntu installer job uses a dedicated network namespace for the fresh-profile launch and conversion. |
| Component provenance | CycloneDX inventory from each built app image and its corresponding media sources. The runtime module image, actual Maven artifacts and upstream media-source archives have checksum evidence. The DEB declares its OS-provided dependencies. |
| Physical acceptance | Exact candidate EXE and DEB on Windows 11 x64 and Ubuntu Desktop 24.04 amd64. Record the disconnected first run, representative short and long mixed batches, deliberate stop and same-batch resume, source and destination preservation, UI and power behavior, upgrade and cleanup. |

## Dependency review

- OpenJFX moves from 25.0.2 to 25.0.5.1 within JavaFX 25. The October 25.0.5 update includes clipboard and drag-and-drop hardening and fixes in the shipped controls and graphics modules. The existing packaged UI and integration checks exercise the update. [JavaFX 25 release notes](https://docs.oracle.com/en/java/java-components/javafx/25/release-notes/)
- The runtime build and linked modules are verified from the candidate image and its launch receipt. Adoptium documents the November security update in Temurin 25.0.5.1+2. [Adoptium release notice](https://adoptium.net/en-GB/news/2026/11/eclipse-temurin-8u514-110331-170211-210131-25051-27011-available)
- FFmpeg 8.1.4 and its pinned media dependencies are checked against the corresponding source archive and packaged build inventory. The release channel ships this private LGPL media build. The separate FFmpeg binary used by the native development suite has its own identity. [FFmpeg releases](https://ffmpeg.org/download.html) · [FFmpeg security](https://ffmpeg.org/security.html) · [Source pins](../../packaging/media/sources.lock) · [Third-party notices](../../THIRD_PARTY_NOTICES.md)
- The FFmpeg review considered backported fixes and affected features. The 8.1.4 source archive includes the 8.1.3 TIFF and LCL fixes. The SVT-AV1 Dolby Vision output named in CVE-2026-137908 is outside Slimdeo's qualified output path. The source checks reject unsupported coded and frame side data before encoding. [OSV advisory](https://osv.dev/vulnerability/CVE-2026-137908)

Record the candidate SHA and observed results in the PR and the [physical receipt](../qualification-020-rc1-physical.md). Store assembly reuses the accepted Windows image. [Release gates](../release-0.2.0.md#lot-c--release-candidate-and-release-gates-p0)

The first hosted EXE qualification reached SBOM generation and stopped on the byte comparison of the source lock. The corresponding source archive carried LF and the Windows checkout used CRLF. A local checkout with `core.autocrlf=true` reproduced the mismatch. The path now has an explicit LF attribute so both platforms compare the same bytes. This correction requires a new candidate SHA and a complete qualified artifact set. [Initial run](https://github.com/Cernunos/Slimdeo/actions/runs/49995859509)
