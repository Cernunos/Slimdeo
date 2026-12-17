# Lot B — recovery coverage (2026-12-16)

## Starting revision and protection

The starting revision was `86756cd401b737f70199fceedaeaf3658d9286bf` with tree `f8c14e6eb3671955356ebcef0ed4520ebaf98811`. PR #82 passed both required workflows on head `5128ca91a1fb8115f2e96e61f108f0ef1d6bca64` on their first attempt. Push CI passed on the merge revision and the maintainer reported a successful local software test. [PR #82](https://github.com/Cernunos/Slimdeo/pull/82) · [CI](https://github.com/Cernunos/Slimdeo/actions/runs/49834748345) · [Installable beta](https://github.com/Cernunos/Slimdeo/actions/runs/49834748347) · [Merge CI](https://github.com/Cernunos/Slimdeo/actions/runs/49896711830)

GitHub readback showed `main` protected and ruleset `29735146` active. It targets `refs/heads/main`, requires an up-to-date PR and both status checks from GitHub Actions (integration `15368`), blocks deletion and force pushes, and requires zero approvals with an empty bypass list. [Active ruleset](https://github.com/Cernunos/Slimdeo/rules/29735146)

## Decisions audited

| Boundary | Executable evidence |
| --- | --- |
| Finish the current row or stop during verification | `DurableAv1BatchTest` verifies saved order, pending rows, interrupted state and original bytes. |
| Process death before and after the link | `LocalBatchCrashTest` kills a separate worker during encoding or at the link boundary. A matching published output retains its evidence without re-encoding. An occupied destination remains intact. |
| Interrupted channel while flushing the verified candidate | The new durable batch case injects `ClosedByInterruptException` with the worker interrupt flag set at the publication port after PREPARED and before linking. On the baseline the terminal row was `FAILED` and resume skipped it. The corrected row is `INTERRUPTED`, with no publication and zero complete publication receipts. Resume uses the same batch, row identities, order and target, publishes two verified outputs and keeps the original files and the competing destination. |
| I/O interruption signal with and without a worker interrupt | `ConvertAv1Test` verifies both outcomes for `InterruptedIOException`. The cause survives, a flagged interruption becomes `InterruptedException`, and the ordinary I/O failure is propagated. |
| Mixed queue on one and two volumes | The previous fixture counted validation progress updates as new row starts and failed on the exact starting revision. It now checks terminal row order, queue and row identity, proof and digest preservation, occupied and unavailable destinations, and workspace cleanup. The same-volume case runs in the default suite. The two-volume case requires a configured second file store. |

`ConvertAv1` recognizes the NIO closure with the existing worker-interrupt test and preserves the exception as the cause. The durable result and checkpoint use the existing interrupted and cancelled states. The recovery test exercises real temporary files and the real store. The channel exception is injected to select the cancellation boundary deterministically. [Java NIO exception](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/nio/channels/ClosedByInterruptException.html) · [Batch recovery contract](../domain-model.md#batch-planning-ordering-and-recovery)

## Local qualification

JaCoCo 0.8.14 with Temurin 25.0.5.1 measured 108 targeted tests in `DurableAv1BatchTest`, `ConvertAv1Test` and `LocalConversionWorkspaceTest`, all successful. The changed cancellation condition covered all 6 bytecode branches, and the conversion method containing it covered 19 of 20. The main recovery loop covered 18 of 18, PREPARED reconciliation 5 of 6, and the durable terminal row write 4 of 4. These counts describe the selected methods under the stated test suite. [JaCoCo Java 25 support](https://www.jacoco.org/jacoco/trunk/doc/changes.html#rel0814)

Offline Maven packaging preflight, all 18 Maven preparation policy tests and the native Maven verify passed. Maven 3.10.3 ran 980 of 1,002 declared Java tests with zero failures or errors, including the architecture and complexity checks. The 22 conditional skips cover platform-specific Windows capabilities (13), virtual-display JavaFX tests (4), controlled disk-space tests (3), a second file store (1) and the Linux session bus peer (1). The pinned qualified FFmpeg archive was verified against SHA-256 `29e752328512a07c005c119a08569aec1698e4250479730aad0e06da7a5cc3d9`.

The explicit mixed-queue run uses `-Dtest=LocalBatchCrashTest -Dslimdeo.disk.testRoot=<isolated-directory>` with `a/` on a file store distinct from the test temporary directory. All six recovery tests passed with this configuration, including both volume cases. The default verify also passed the same-volume case. [Native integration flags](../qualification.md#build-and-tests)

Exact-head workflow results and remaining physical gates are recorded in the PR.
