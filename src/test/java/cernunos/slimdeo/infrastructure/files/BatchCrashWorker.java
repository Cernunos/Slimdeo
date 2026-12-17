// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import cernunos.slimdeo.application.batch.BatchRequest;
import cernunos.slimdeo.application.batch.ConvertAv1Batch;
import cernunos.slimdeo.application.batch.DurableAv1Batch;
import cernunos.slimdeo.application.batch.PlanAv1Batch;
import cernunos.slimdeo.application.conversion.Av1Encoder;
import cernunos.slimdeo.application.conversion.Av1Verifier;
import cernunos.slimdeo.application.conversion.ConversionWorkspace;
import cernunos.slimdeo.application.conversion.ConversionWorkspace.CandidateFingerprint;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.quality.ChromaMeasurement;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.domain.quality.VmafMeasurement;
import cernunos.slimdeo.domain.quality.VmafMeasurement.Coverage;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

/** Runs the real persistence and publication flow with deterministic media evidence in a separate JVM. */
public final class BatchCrashWorker {
    enum Cut { DURING_ENCODING, BEFORE_LINK, AFTER_LINK }

    static final int TARGET = 97;
    static final BigDecimal SCORE = new BigDecimal("98.5");
    private static final Duration DURATION = Duration.ofSeconds(2);
    private static final long FRAMES = 50;

    public static void main(String[] args) throws Exception {
        var fixture = new Fixture(Path.of(args[0]));
        var cut = Cut.valueOf(args[1]);
        fixture.controller(Optional.of(cut)).start(fixture.plan(), TARGET, update -> { });
        throw new AssertionError("Worker finished without blocking at the requested boundary");
    }

    record Fixture(Path root) {
        Path source() {
            return root.resolve("originaux").resolve("Été.mkv");
        }

        Path outputDirectory() {
            return root.resolve("sorties");
        }

        Path output() {
            return outputDirectory().resolve("Été-av1.mkv");
        }

        Path state() {
            return root.resolve("état privé");
        }

        Path encodes() {
            return root.resolve("encodes.log");
        }

        Path ready() {
            return root.resolve("worker-ready");
        }

        Path stagingPath() {
            return root.resolve("worker-staging");
        }

        Path workerLog() {
            return root.resolve("worker.log");
        }

        BatchPlan plan() throws IOException, InterruptedException {
            return new PlanAv1Batch(new LocalBatchFiles()).plan(new BatchRequest(List.of(source()), List.of(),
                    Optional.of(outputDirectory()), false, "-av1"));
        }

        DurableAv1Batch controller(Optional<Cut> cut) {
            var files = new LocalBatchFiles();
            var workspace = new LocalConversionWorkspace(Optional.of(state()));
            ConversionWorkspace conversionWorkspace = cut.filter(phase -> phase != Cut.DURING_ENCODING)
                    .<ConversionWorkspace>map(phase -> new StoppingWorkspace(workspace, this, phase)).orElse(workspace);
            var encoder = new FakeEncoder(this, cut.filter(phase -> phase == Cut.DURING_ENCODING).isPresent());
            var converter = new ConvertAv1(encoder, new FakeVerifier(), conversionWorkspace,
                    () -> new EncodingToolStatus(Optional.of("8.1.4"), Optional.of("8.1.4"), true, true));
            return new DurableAv1Batch(new ConvertAv1Batch(converter, files), files,
                    path -> new VideoInfo("ffv1", 320, 180, "yuv420p", Optional.of(DURATION), Files.size(path)),
                    new LocalBatchStore(state()));
        }
    }

    private record StoppingWorkspace(ConversionWorkspace delegate, Fixture fixture, Cut cut)
            implements ConversionWorkspace {
        @Override
        public Staging open(Path source, Path destination) throws IOException, InterruptedException {
            return new BlockingPublication(delegate.open(source, destination), fixture, cut);
        }

        @Override
        public void recover() throws IOException, InterruptedException {
            delegate.recover();
        }
    }

    private record FakeEncoder(Fixture fixture, boolean stopAfterWritingCandidate) implements Av1Encoder {
        @Override
        public BigDecimal sampleScore(Path source, Duration duration, Path directory, int crf) {
            return SCORE;
        }

        @Override
        public void encode(Path source, Path candidate, int crf) throws IOException {
            Files.writeString(fixture.encodes(), "encoded\n", CREATE, APPEND);
            Files.writeString(candidate, "verified candidate", CREATE_NEW);
            if (stopAfterWritingCandidate) {
                waitForTermination(fixture, candidate.getParent());
            }
        }

        @Override
        public void encode(Path source, Path candidate, int crf, AudioMode audioMode) throws IOException {
            encode(source, candidate, crf);
        }
    }

    private static final class FakeVerifier implements Av1Verifier {
        @Override
        public Duration validateSource(Path source, Path directory) {
            return DURATION;
        }

        @Override
        public PublicationEvidence verify(Path source, Path candidate, Path directory) throws IOException {
            var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
            for (var check : MediaCheck.values()) {
                checks.put(check, CheckResult.PASSED);
            }
            var measurement = new VmafMeasurement("vmaf", "vmaf_v0.6.1", SCORE, Coverage.FULL_FILE,
                    OptionalLong.of(FRAMES));
            var chroma = new ChromaMeasurement(FRAMES, BigDecimal.valueOf(42), BigDecimal.valueOf(42));
            return new PublicationEvidence(Files.size(source), Files.size(candidate), Optional.of(measurement), checks,
                    Optional.empty(), OptionalLong.of(FRAMES), Optional.of(chroma));
        }
    }

    private record BlockingPublication(ConversionWorkspace.Staging delegate, Fixture fixture, Cut cut)
            implements ConversionWorkspace.Staging {
        @Override
        public Path directory() {
            return delegate.directory();
        }

        @Override
        public Optional<cernunos.slimdeo.domain.batch.FileIdentity> observedSourceIdentity() {
            return delegate.observedSourceIdentity();
        }

        @Override
        public Optional<String> sourceSha256() {
            return delegate.sourceSha256();
        }

        @Override
        public void checkSource() throws IOException, InterruptedException {
            delegate.checkSource();
        }

        @Override
        public void checkSourceIdentity() throws IOException, InterruptedException {
            delegate.checkSourceIdentity();
        }

        @Override
        public CandidateFingerprint fingerprintCandidate(Path candidate, Consumer<ReadProgress> progress)
                throws IOException, InterruptedException {
            return delegate.fingerprintCandidate(candidate, progress);
        }

        @Override
        public void publish(CandidateFingerprint candidate) throws IOException, InterruptedException {
            if (cut == Cut.BEFORE_LINK) {
                waitForTermination(fixture, directory());
            }
            delegate.publish(candidate);
            waitForTermination(fixture, directory());
        }

        @Override
        public void discard(Path candidate) throws IOException {
            delegate.discard(candidate);
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }

    private static void waitForTermination(Fixture fixture, Path staging) throws IOException {
        Files.writeString(fixture.stagingPath(), staging.toString(), CREATE_NEW);
        Files.createFile(fixture.ready());
        // The test kills the worker without releasing this pipe or unwinding the conversion stack.
        System.in.read();
        throw new AssertionError("Worker was allowed to continue past the requested boundary");
    }
}
