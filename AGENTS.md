# Development

- Work in one coherent lot at a time; update code, tests and relevant documentation together. Read [the documentation index](docs/README.md), [architecture](docs/architecture.md), [domain model](docs/domain-model.md), [qualification](docs/qualification.md) and active [release plan](docs/release-0.2.0.md).
- Keep documentation and engineering artifacts in English; user-facing localization is a separate concern. Each contract has one canonical home. Link dated evidence instead of copying decisions into successive documents.
- JavaFX calls application use cases. Domain owns business rules. Infrastructure implements filesystem, native-process and media ports. Bootstrap assembles components. Keep invariants close to the values they protect.
- Review an action from input to persisted result. Separate responsibilities that evolve independently; refactor only with a concrete benefit and tests. Avoid new dependencies or rewrites without justification.
- Preserve originals and occupied destinations. Verify full-media quality and strict size reduction before publication. Destructive original management requires explicit consent, revalidation and recoverable operations.
- Keep ArchUnit and [Java quality checks](docs/qualite-java.md) active. Run targeted tests, then `./mvnw verify -Dmedia.integration=true -Dav1.integration=true` with qualified tools (Windows: `.\mvnw.cmd verify "-Dmedia.integration=true" "-Dav1.integration=true"`). Tighten or remove legacy complexity limits when improved.
- On changed UI journeys, test keyboard, focus, accessible names/status, minimum size and a long-label locale. On import/table/queue changes, exercise a representative large batch; measure before/after when optimizing.
- Qualify exact installer artifacts using the [qualification protocol](docs/qualification.md). Record the tested revision, environment, results and limits; do not infer physical qualification from CI alone.
- Keep one active development PR. Never merge or publish automatically. Leave it in draft until CI and Installable beta succeed on the exact current revision. Inspect the first failed step and classify the cause before any rerun. Apply the [delivery quality gate](docs/qualification.md#delivery-quality-gate); a recurring failure warrants a preventive fix, not repeated blind retries. Preserve in-flight experimental artifacts and explicitly document any exception.
- The 0.2.0 scope is frozen in the [release plan](docs/release-0.2.0.md). Add new ideas to the [post-release roadmap](docs/roadmap.md); admit exceptions only after explicit maintainer approval for release-blocking risk or demonstrated necessity.

## Handoff

At the end of each lot, inspect current main, PR, qualification and release plan. Record exact SHAs, tests, results and limits. Update the [next-lot prompt](docs/prompt-prochain-lot.md) with the verified starting revision, one user outcome, scope, invariants, acceptance scenarios and evidence. Refer to canonical requirements rather than duplicating them. If a necessary proof is missing, hand off a focused recovery prompt. Start the next lot only when requested.
