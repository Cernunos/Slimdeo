// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Path;
import java.time.Instant;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.batch.BatchSavings.Orientation;
import cernunos.slimdeo.application.batch.BatchSavings.ScoreRange;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.application.inspection.MediaDiagnostic;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.FileIdentity;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.CODEC;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.DISPLAY_ROTATION;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.HEIGHT;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.PIXEL_ASPECT_RATIO;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.WIDTH;
import static org.junit.jupiter.api.Assertions.assertEquals;

class BatchSavingsTest {
    @Test
    void weightsSavingsByCumulativeSourceSizeAndUsesDisplayedOrientation() {
        var updates = List.of(published(0, 1000, 500, "95.7"), published(1, 9000, 1000, "97.1"),
                published(2, 1000, 700, "96.0"));
        var descriptions = List.of(video("hevc", "0"), video("hevc", "0"), video("hevc", "-90"));
        var report = savings(3, updates, index -> Optional.of(descriptions.get(index)));

        assertEquals(2, report.profiles().size());
        var landscape = report.profiles().getFirst();
        assertEquals(Optional.of("hevc"), landscape.codec());
        assertEquals(Orientation.LANDSCAPE, landscape.orientation());
        assertEquals(2, landscape.summary().available());
        assertEquals(BigInteger.valueOf(8_500), landscape.summary().savedBytes());
        assertEquals(Optional.of(new BigDecimal("0.85")), landscape.summary().savingsFraction());
        var portrait = report.profiles().getLast();
        assertEquals(Orientation.PORTRAIT, portrait.orientation());
        assertEquals(BigInteger.valueOf(300), portrait.summary().savedBytes());
        assertEquals(Optional.of(new BigDecimal("0.3")), portrait.summary().savingsFraction());
        assertEquals(BigInteger.valueOf(11_000), report.overall().sourceBytes());
        assertEquals(BigInteger.valueOf(2_200), report.overall().mkvBytes());
        assertEquals(Optional.of(new BigDecimal("0.8")), report.overall().savingsFraction());
        assertEquals(Optional.of(new ScoreRange(new BigDecimal("95.7"), new BigDecimal("97.1"))), report.overall().vmaf());
    }

    @Test
    void excludesRefusalsAndOutputsWithoutCurrentProofAndKeepsUnmeasuredCoverage() {
        var updates = List.of(published(0, 2000, 1000, "98"), published(1, 0, 0, "95"),
                observed(2, PublishedOutputStatus.MISSING), observed(3, PublishedOutputStatus.REPLACED),
                observed(4, PublishedOutputStatus.UNAVAILABLE),
                update(5, State.PUBLISHED, result(10_000, 100, "99"), Optional.empty()),
                update(6, State.REJECTED, result(10_000, 100, "99"), Optional.empty()));
        var report = savings(8, updates, ignored -> Optional.empty());
        var overall = report.overall();

        assertEquals(8, overall.total());
        assertEquals(2, overall.available());
        assertEquals(1, overall.measured());
        assertEquals(BigInteger.valueOf(1000), overall.savedBytes());
        assertEquals(Optional.of(new BigDecimal("0.5")), overall.savingsFraction());
        assertEquals(Optional.of(new ScoreRange(new BigDecimal("95"), new BigDecimal("98"))), overall.vmaf());
        assertEquals(Optional.empty(), report.profiles().getFirst().codec());
        assertEquals(overall, report.profiles().getFirst().summary());
    }

    @Test
    void usesPixelAspectRatioAndLeavesUnqualifiedGeometryUndetermined() {
        var pixelAspect = new MediaDiagnostic(Map.of(CODEC, "h264", WIDTH, "720", HEIGHT, "720", PIXEL_ASPECT_RATIO, "2:1"),
                List.of());
        var report = savings(3, List.of(),
                index -> Optional.of(List.of(pixelAspect, video("h264", "45"), video("hevc", "90")).get(index)));

        assertEquals(List.of(Orientation.LANDSCAPE, Orientation.UNSPECIFIED, Orientation.PORTRAIT),
                report.profiles().stream().map(BatchSavings.Profile::orientation).toList());
        assertEquals(Optional.empty(), report.overall().savingsFraction());
        assertEquals(Optional.empty(), report.overall().vmaf());
    }

    @Test
    void keepsByteCountsExactBeyondALong() {
        var report = savings(2, List.of(published(0, Long.MAX_VALUE, 1000, "95"),
                published(1, Long.MAX_VALUE, 1000, "95")), ignored -> Optional.empty());
        assertEquals(BigInteger.valueOf(Long.MAX_VALUE).multiply(BigInteger.TWO).subtract(BigInteger.valueOf(2000)),
                report.overall().savedBytes());
    }

    private static BatchSavings savings(int count, List<Update> updates, IntFunction<Optional<MediaDiagnostic>> descriptions) {
        var entries = IntStream.range(0, count).mapToObj(index -> {
            Path source = Path.of(index + ".mp4").toAbsolutePath();
            return new BatchPlan.Entry(source, Optional.of(new FileIdentity(source, Optional.empty(), 0, Instant.EPOCH,
                    Instant.EPOCH)), Optional.of(source.getParent()), Optional.of(Path.of(index + ".mkv")), Optional.empty());
        }).toList();
        return BatchOutcome.from(new BatchPlan(entries), new BatchRecipe(95, AudioMode.COPY, VideoTreatment.PRESERVE),
                updates, descriptions).savings();
    }

    private static MediaDiagnostic video(String codec, String rotation) {
        return new MediaDiagnostic(Map.of(CODEC, codec, WIDTH, "1920", HEIGHT, "1080", DISPLAY_ROTATION, rotation),
                List.of());
    }

    private static Update observed(int index, PublishedOutputStatus status) {
        return update(index, State.PUBLISHED, result(10_000, 100, "99"), Optional.of(status));
    }

    private static Update published(int index, long source, long output, String score) {
        return update(index, State.PUBLISHED, result(source, output, score), Optional.of(PublishedOutputStatus.MATCHES));
    }

    private static Update update(int index, State state, Av1ConversionResult result, Optional<PublishedOutputStatus> status) {
        return new Update(index, state, Optional.empty(), Optional.of(result), Optional.empty(),
                OptionalDouble.empty(), OptionalInt.empty(), status);
    }

    private static Av1ConversionResult result(long source, long output, String score) {
        return new Av1ConversionResult(Path.of("candidate.mkv"), 95, 30, Optional.of(new BigDecimal(score)),
                source, output, Optional.empty(), false);
    }
}
