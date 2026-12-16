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

## First corrective CI attempt and further correction

On head `9850443c16deca8a7280e32cc1fb7146ff4aedf1`, [CI 49765342478](https://github.com/Cernunos/Slimdeo/actions/runs/49765342478), Windows packaging preflight succeeded, but [Ubuntu job 153310252032](https://github.com/Cernunos/Slimdeo/actions/runs/49765342478/job/153310252032) failed before native integration. A cold cache required maven-enforcer-plugin:3.6.2: both official Maven Central hostnames returned HTTP 429 after Maven's retries. The bounded fallback correctly failed, but hostname alternation is insufficient when the runner cannot access either endpoint. Creating a new cache identity also increased the immediate cold-cache exposure. No source defect was identified in that failure.

Therefore the preventive correction goes further: each workflow has a reusable dependency preparation job on Windows, where the previous preflight actually reached Central. Resolve both JavaFX platforms and a real Surefire JUnit provider, then transfer only the Maven repository within that run. Consumers require an isolated, complete offline repository before tests and installer assembly; digest mismatch is fatal. All platform-native qualification remains on its original runner. This adds an early dependency gate and a short-lived internal artifact, not a package dependency or product change. No third-party Maven mirror is introduced. If the seed job also loses Central access when cache is missing, it must fail clearly; success on one Windows run is not a permanent network guarantee.

The first seed-workflow launch on `f2d345fd430525b3a8a69732f8276166ce18fe98` failed at runner setup, before checkout, because the newly copied checkout action SHA was incomplete ([CI 49766504151](https://github.com/Cernunos/Slimdeo/actions/runs/49766504151), [job 153314175789](https://github.com/Cernunos/Slimdeo/actions/runs/49766504151/job/153314175789)). This is a preventable workflow authoring defect, distinct from Maven rate limiting. The SHA is corrected to the same full, previously used pin as the other workflows. A local/CI regression checks complete 40-character immutable action pins and consistency across the three delivery workflows; the full policy suite now has 11 passing tests. The corrected workflows still require GitHub qualification.

## Local verification

Linux, Temurin 25.0.5.1+2 and cached Maven 3.10.3 matching the wrapper:
- Initial 8 preflight-policy tests passed: warm cache, cold cache, classified rate limit, bounded alternate, post-resolution offline proof, ordinary compile errors, checksum errors, unrelated rate limiting and Windows command construction.
- Existing packaging tests: 12 discovered, 9 passed, 3 platform-conditioned skips; zero failures.
- After the second correction, all 10 policy tests passed, including explicit Linux-classifier seed and offline-only consumer paths. All three workflow YAML files parse, isolated repository and offline flags are checked on consumer Maven commands, and Git whitespace checks pass.
- A real local offline packaging attempt initially failed because maven-dependency-plugin:3.9.0 was not cached; the observed Maven error matches the missing-offline-artifact classifier. The exact Maven packaging goal then succeeded after online resolution through the executor proxy, using the cached Maven distribution because the local wrapper download failed. The final implementation's warm-cache preflight succeeded offline. A separate actual packaging command with `MAVEN_ARGS=--offline --strict-checksums` and an isolated packaging input directory succeeded; all six expected JavaFX JARs were collected.
- Real Linux packaging with the explicit Linux classifier and JavaQualityTest succeeded (3 tests); a separate copied-repository offline consumer test was run locally. Cross-OS artifact transfer and source-native Windows/Ubuntu qualification must still run in GitHub; local success does not simulate the Windows runner.
- Native JavaFX/AV1 and exact installer checks were green or failed as stated above on the *previous* PR head, not on this corrective commit. The classified 429 alternate is exercised by deterministic tests; no rate limit was provoked on Maven Central. Complete target-platform CI and packaging workflows must run on the corrected revision. External repository outages can still block builds; do not claim first-pass reliability from one successful run.

The next development increment remains blocked until PR #75 is green and reviewed. No release or merge is performed automatically.
