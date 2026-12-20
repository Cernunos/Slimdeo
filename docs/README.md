# Documentation

The active documentation is written in English. UI translations and localized media fixtures are intentionally unchanged. Every rule or decision has an authoritative home; link to it instead of restating it.

| Need | Reference | What belongs here |
| --- | --- | --- |
| Use Slimdeo | [User guide](user-guide.md) | Integrated features and user workflows |
| Install / distribute | [Distribution](distribution.md) | Channels, package building, installation and upgrade |
| Understand privacy | [Privacy](confidentialite.md) | Data collection, local state and sharing |
| Understand the design | [Architecture](architecture.md) | Boundaries, ports, responsibility and design direction |
| Understand functional invariants | [Domain model](domain-model.md) | Conversion, proof, file safety, states and result semantics |
| Maintain engineering quality | [Java quality](qualite-java.md), [Localization](localization.md) | Automated controls and contribution practices |
| Qualify code and installers | [Qualification](qualification.md) | Common test protocol and evidence requirements |
| Run AMD research | [AMD AMF qualification](qualification-av1-amf-windows.md) | Experimental hardware protocol, not production behavior |
| Study adaptive encoding | [Adaptive encoding and offline learning](research-adaptive-crf.md) | Measured CRF search, local statistics, model evaluation and optional collective prior |
| Deliver 0.2.0 | [Release plan](release-0.2.0.md) | Frozen P0 scope, ordered lots, release gates |
| Prioritize later work | [Roadmap](roadmap.md) | Deferred work and conditions for reprioritization |
| Start the next development lot | [Next lot](prompt-prochain-lot.md) | Handoff and executable acceptance scope |
| Find historical evidence | [Evidence register](evidence/README.md) | Dated findings, measurements, immutable historical records |

## Documentation rules

- Keep current contracts separate from proposed changes and dated evidence. Do not copy release gates into every protocol.
- Update the relevant owning document with code and tests in the same focused lot.
- Record claims with scope, exact revision, environment, measurements, limitations and a reproducible procedure. Historical evidence is immutable; add a dated record when new results supersede it.
- Preserve old reports and raw data, including failed experiments. The previous mixed-language corpus remains available at [the pre-reorganization revision](https://github.com/Cernunos/Slimdeo/tree/d924bdbaf92bb882f1325f7c392a45e6518a1c8c/docs); the English evidence register indexes each report with outcome and limits. Raw TSVs are preserved byte-for-byte in [evidence](evidence/README.md). Do not reinterpret historic data as results of the current release.
- The release plan owns scope; new ideas belong in the roadmap unless an explicit documented exception is approved. The next-lot prompt is a short handoff referencing the owning documents, not another specification.
