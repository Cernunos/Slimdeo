# CRF search benchmarks

Research only, not production automatic policy. See [historical evidence](../../docs/evidence/README.md#performance-planning-and-search) and [deferred roadmap](../../docs/roadmap.md). Use qualified JDK 25 and media tools; output and source directories must be new.

## Chronological comparison

Compare the baseline and protected experimental orders, including earlier verified publications of the same target. Keep calibration isolated and strict capture order.

```bash
./mvnw -DskipTests compile
python3 tools/crf-search-benchmark/generate_history_corpus.py /tmp/crf-chronology
python3 tools/crf-search-benchmark/compare_history.py /tmp/crf-history \
  --corpus /tmp/crf-chronology/corpus.tsv --chronology /tmp/crf-chronology/chronology.tsv \
  --classes target/classes --targets 95 97 99 --repeats 3 --mixed-batch
```

Python >=3.11. Cohorts history and reserve; reserve capture_order strictly later than history in chronology TSV. Separate session groups. Use cutoff-lag-seconds in separate experiments. Only anonymized summary.json is shareable; private manifests and logs remain local.

## End-to-end conversion

```bash
./mvnw -DskipTests compile
python3 tools/crf-search-benchmark/generate_batch_corpus.py /tmp/crf-sources
python3 tools/crf-search-benchmark/compare_batches.py /tmp/crf-results \
  --corpus /tmp/crf-sources/corpus.tsv --classes target/classes \
  --targets 95 97 99 --repeats 2 --processors 4 --mixed-batch
```

Compare equal target/recipe/source, fresh plan/destination per arm, alternate order, one measured bench per host. Private manifest id, group, path, profile, cohort separated by tabs; group related captures. Processor count fixes JVM reported parallelism. `--keep-work` retains private outputs, otherwise removed after proof. Refusals can be valid measured results; incomplete process or invariant violation is not successful campaign. Report changed publication/size as well as time.

## Full grid replay

```bash
./mvnw -DskipTests compile
python3 tools/crf-search-benchmark/benchmark.py /tmp/slimdeo-crf \
  --java /path/to/jdk-25/bin/java \
  --classes target/classes --media /path/to/ffmpeg-and-ffprobe
```

Evaluate sampled search and each full-file candidate at targets 95, 97, 99. Results in summary.json and grids. `--jobs 3` parallelizes synthetic campaign; use same jobs across comparisons. Replay sums operations, not a fully orchestrated conversion. Production publication rules still require full proof.

| Method | Start | Search |
| --- | --- | --- |
| linear | Highest recipe CRF | Descending until excerpt reaches target |
| adaptive | Highest CRF | Bisection |
| history_seed | Predicted CRF | Bisection |
| direct_history | Predicted CRF full encode | Higher quality on failed full proof |

History unavailable defaults to adaptive; prediction uses same recipe/source codec, nearby bits/pixel/frame, min two groups max five votes, lower median. Full verification remains mandatory. Non-monotonic excerpt scores may miss a compact candidate; count inversions and compare published bytes/verdicts, not just attempts.

Grid generates six learning and seven independent test sources. Optional corpus TSV id (anonymous unique), group (session), path (local), profile (optional comparable technical label), order (optional integer capture rank). Exclude entire source group without order; with order use strictly previous groups. Keep private sources, paths and logs local. gain_percent covers published sources; batch_gain_percent covers all tested rows. See [qualification](../../docs/qualification.md).

For a narrow replay after a measured size and quality conflict, run the production encoder and verifier on just the disputed integer settings. Use a new private work directory and the media bundle from the exact version under examination. The excerpt columns stay empty. The helper rechecks the input fingerprint, deletes trial MKVs and never runs publication.

```bash
java -Dslimdeo.media.dir=/absolute/qualified/media --class-path target/classes \
  tools/crf-search-benchmark/MeasureCrfGrid.java /private/input.mp4 /private/new-work --full-only 24 25 26
```
