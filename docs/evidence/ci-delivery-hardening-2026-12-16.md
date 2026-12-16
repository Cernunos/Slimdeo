# Delivery hardening — 2026-12-16

## Observed failure and scope

PR #75, head `62c108f8c1ea1fe3063875ad39aa05dd92eaa03c`:

| Evidence | First observed outcome |
| --- | --- |
| [CI 49759033056](https://github.com/Cernunos/Slimdeo/actions/runs/49759033056) | Ubuntu and Windows AV1 integration succeeded, including Linux JavaFX display tests. |
| [Installable beta 49759033070](https://github.com/Cernunos/Slimdeo/actions/runs/49759033070) | Both media payloads, Windows x64 EXE and Windows 11 Arm emulation succeeded; Ubuntu DEB failed. |
| [Ubuntu job 153294852556](https://github.com/Cernunos/Slimdeo/actions/runs/49759033070/job/153294852556) | Failed in Build the candidate DEB, after the media bundle and upgrade fixture had been downloaded successfully. Maven failed to resolve maven-dependency-plugin:3.9.0 from repo1.maven.org with HTTP 429; its built-in retries exhausted. No installer was qualified by that job. |

PR #74 already required an Ubuntu packaging rerun after a Maven Central HTTP 429, as recorded in [discovery evidence](lot-a-discovery-observability-2026-12-16.md). Changing the hostname for a single job was insufficient. Final workflow outcomes for PRs #70–#74 are green, but latest-attempt summaries do not establish historic first-pass yield. Do not infer a quantitative failure rate.

## Preventive corrective commit

Apply the [delivery quality gate](../qualification.md#delivery-quality-gate) to the same PR before resuming the release plan. The exact Maven packaging lifecycle is checked before native integration on both CI platforms and before native installer assembly. Warm cache builds are offline; a missing offline dependency triggers normal resolution; an evidenced HTTP 429 permits one alternate official Central hostname under strict checksum policy. After online resolution a final offline build is required. Native installer assembly then uses Maven offline. Both workflows use the same packaging-aware dependency cache definition. This does not bypass native qualification, alter application code, or add product scope.

## Local verification

Linux, Temurin 25.0.5.1+2 and cached Maven 3.10.3 matching the wrapper:
- 8 preflight-policy tests passed: warm cache, cold cache, classified rate limit, bounded alternate, post-resolution offline proof, ordinary compile errors, checksum errors, unrelated rate limiting and Windows command construction.
- Existing packaging tests: 12 discovered, 9 passed, 3 platform-conditioned skips; zero failures.
- Both modified workflow YAML files parse, and Git whitespace checks pass.
- A real local offline packaging attempt initially failed because maven-dependency-plugin:3.9.0 was not cached; the observed Maven error matches the missing-offline-artifact classifier. The exact Maven packaging goal then succeeded after online resolution through the executor proxy, using the cached Maven distribution because the local wrapper download failed. The final implementation's warm-cache preflight succeeded offline. A separate actual packaging command with `MAVEN_ARGS=--offline --strict-checksums` and an isolated packaging input directory succeeded; all six expected JavaFX JARs were collected.
- Native JavaFX/AV1 and exact installer checks were green or failed as stated above on the *previous* PR head, not on this corrective commit. The classified 429 alternate is exercised by deterministic tests; no rate limit was provoked on Maven Central. Complete target-platform CI and packaging workflows must run on the corrected revision. External repository outages can still block builds; do not claim first-pass reliability from one successful run.

The next development increment remains blocked until PR #75 is green and reviewed. No release or merge is performed automatically.
