// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import cernunos.slimdeo.application.batch.StoredBatch;
import cernunos.slimdeo.application.batch.StoredRow.Phase;
import cernunos.slimdeo.application.history.AttemptHistory.Journal;
import cernunos.slimdeo.application.history.AttemptHistory.Observation;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recipe;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.QualityTarget;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Encoder;
import cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;
import cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import cernunos.slimdeo.infrastructure.files.LocalBatchStore;

/** Freezes the eligible observations from one closed, target-specific calibration run. */
final class SealedCrfCalibration {
    private final QualityTarget target;
    private final List<Candidate> candidates;
    private final Map<Path, Optional<SeedMedia>> inspected = new HashMap<>();

    private SealedCrfCalibration(QualityTarget target, List<Candidate> candidates) {
        this.target = target;
        this.candidates = List.copyOf(candidates);
    }

    static SealedCrfCalibration load(Path state, Path manifest, Map<String, Integer> chronology, Instant cutoff)
            throws IOException {
        if (!Files.isDirectory(state)) {
            throw new IOException("Missing calibration state");
        }
        var catalog = HistoryHintManifest.sources(manifest);
        var stored = readCalibration(state);
        var batch = stored.batch();
        var target = QualityTarget.forPoints(batch.targetVmaf());
        var eligible = publishedSources(batch, catalog, chronology);
        var candidates = new ArrayList<Candidate>();
        for (Observation observation : stored.journal().observations()) {
            var seed = eligible.get(observation.sourceSha256());
            if (seed != null && observation.recordedAt().isBefore(cutoff) && matchesPublished(seed.result(), observation)) {
                candidates.add(new Candidate(seed, observation));
            }
        }
        return new SealedCrfCalibration(target, candidates);
    }

    private static StoredCalibration readCalibration(Path directory) throws IOException {
        try (var locked = new LocalBatchStore(directory).open()) {
            var batch = locked.load().orElseThrow(() -> new IOException("Calibration run is absent"));
            if (batch.resumable() || batch.audioMode() != AudioMode.AUTO
                    || !batch.videoTreatment().equals(VideoTreatment.PRESERVE) || !locked.history().isEmpty()) {
                throw new IOException("Expected one completed calibration run using the reference recipe");
            }
            return new StoredCalibration(batch, locked.readAttemptHistory());
        }
    }

    private static Map<String, Seed> publishedSources(StoredBatch batch, Map<Path, HistoryHintManifest.Source> catalog,
                                                       Map<String, Integer> chronology) throws IOException {
        if (batch.rows().size() != catalog.size()) {
            throw new IOException("Calibration sources differ from the sealed manifest");
        }
        var eligible = new HashMap<String, Seed>();
        for (int index = 0; index < batch.rows().size(); index++) {
            Path path = HistoryHintManifest.absolute(batch.plan().entries().get(index).source());
            var source = catalog.get(path);
            if (source == null || !chronology.containsKey(source.group())) {
                throw new IOException("Calibration source has no matching capture group");
            }
            var row = batch.rows().get(index);
            if (row.phase() != Phase.PUBLISHED || row.sourceSha256().isEmpty()
                    || !batch.recipeFor(index).equals(batch.defaultRecipe())) {
                continue;
            }
            String digest = row.sourceSha256().orElseThrow();
            eligible.putIfAbsent(digest,
                    new Seed(source, chronology.get(source.group()), digest, row.result().orElseThrow()));
        }
        return eligible;
    }

    private static boolean matchesPublished(Av1ConversionResult result, Observation observation) {
        var evidence = observation.evidence();
        return result.crf() == observation.group().crf() && result.sourceBytes() == evidence.sourceBytes()
                && result.candidateBytes() == evidence.candidateBytes()
                && evidence.measurement().filter(measurement -> result.vmafScore()
                    .filter(score -> score.compareTo(measurement.score()) == 0).isPresent()).isPresent();
    }

    boolean matchesTarget(QualityTarget expected) {
        return target == expected;
    }

    List<HistoryCrfPolicy.Entry> matching(HistoryCrfPolicy.Request request, List<AudioTrack> audio)
            throws InterruptedException {
        var entries = new ArrayList<HistoryCrfPolicy.Entry>();
        for (Candidate candidate : candidates) {
            var seed = candidate.seed();
            var observation = candidate.observation();
            if (!HistoryCrfPolicy.independent(seed.source().group(), seed.order(), observation, request)
                    || !HistoryCrfPolicy.matchesObservation(observation, request)) {
                continue;
            }
            var media = inspect(seed);
            if (media.filter(value -> value.audio().equals(audio)).isPresent()) {
                entries.add(new HistoryCrfPolicy.Entry(seed.source().group(), seed.order(), target,
                        media.orElseThrow().recipe(), observation));
            }
        }
        return entries;
    }

    private Optional<SeedMedia> inspect(Seed seed) throws InterruptedException {
        Path path = seed.source().path();
        var cached = inspected.get(path);
        if (cached != null) {
            return cached;
        }
        Optional<SeedMedia> result;
        try {
            result = new LocalBatchFiles().sha256(path).equals(seed.digest())
                    ? inspectPublished(path) : Optional.empty();
        } catch (IOException unavailable) {
            if (Thread.interrupted()) {
                throw new InterruptedException("Calibration media inspection interrupted");
            }
            result = Optional.empty();
        }
        inspected.put(path, result);
        return result;
    }

    private static Optional<SeedMedia> inspectPublished(Path path) throws IOException, InterruptedException {
        var inspected = new Ffprobe().inspect(path);
        if (inspected.details().isEmpty()) {
            return Optional.empty();
        }
        var recipe = new FfmpegAv1Encoder().recipe(path, Path.of("").toAbsolutePath());
        return Optional.of(new SeedMedia(recipe, audio(inspected.details().orElseThrow())));
    }

    static List<AudioTrack> audio(VideoInfo.Details details) {
        return details.tracks().stream().filter(track -> track.type().equals("audio"))
                .map(track -> new AudioTrack(track.codec(), track.tag(), track.profile(), track.sampleRate(),
                        track.channels(), track.channelLayout(), track.bitsPerSample())).toList();
    }

    record AudioTrack(String codec, String tag, String profile, OptionalInt sampleRate, OptionalInt channels,
                      String layout, OptionalInt bitsPerSample) { }

    private record SeedMedia(Recipe recipe, List<AudioTrack> audio) { }

    private record Seed(HistoryHintManifest.Source source, int order, String digest, Av1ConversionResult result) { }

    private record Candidate(Seed seed, Observation observation) { }

    private record StoredCalibration(StoredBatch batch, Journal journal) { }
}
