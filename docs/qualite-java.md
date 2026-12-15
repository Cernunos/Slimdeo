# Java engineering quality

The executable controls are [ArchitectureTest](../src/test/java/cernunos/slimdeo/architecture/ArchitectureTest.java), [JavaQualityTest](../src/test/java/cernunos/slimdeo/architecture/JavaQualityTest.java) and the [legacy baseline](../src/test/resources/java-quality-baseline.tsv). This filename remains stable because test failure messages refer to it.

| Metric | Ordinary ceiling |
| --- | ---: |
| Method/constructor cyclomatic complexity | 12 |
| Method/constructor physical lines | 60 |
| Type declaration physical lines | 400 |
| Declared methods/constructors per type | 35 |

The parser uses javac 25 syntax trees. Complexity begins at 1, adding decisions for if, loops, catch, ternary, &&, ||, non-default case and guards. Lambda branches count in their declaring method; local/anonymous types are measured separately. Physical length includes internal blanks/comments and nested declarations. Declared operations include constructors, with or without body. Legacy caps apply to one symbol and metric only; a new method follows the normal limit. Reduce/remove caps when improved, not generic exemptions.

```bash
./mvnw --batch-mode --no-transfer-progress -Dtest=JavaQualityTest,ArchitectureTest test
```

On Windows use `mvnw.cmd`. The detail report is `target/java-quality.tsv`. An architecture or threshold violation fails verification. See the [December 15 baseline](evidence/audit-2026-12-15.md) for counts, concentration and actual test results. Metrics locate review work; a low LOC or high coverage number is not a correctness claim.

For 0.2.0, capture coverage (including branches) and target missing paths in the quality policy, identity checks, migrations, cancellation and publication. Keep the existing rules, refactor only with behavioral evidence. Broader mutation/static analysis is deferred to [roadmap](roadmap.md). Publish reports with tested revision and configuration. No arbitrary global coverage gate.
