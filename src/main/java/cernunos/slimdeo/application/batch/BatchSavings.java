// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.State;
import cernunos.slimdeo.application.batch.ConvertAv1Batch.Update;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.application.inspection.MediaDiagnostic;
import cernunos.slimdeo.application.inspection.MediaDiagnostic.Field;

import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.CODEC;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.DISPLAY_MATRIX;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.DISPLAY_ROTATION;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.HEIGHT;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.PIXEL_ASPECT_RATIO;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.SIDE_DATA;
import static cernunos.slimdeo.application.inspection.MediaDiagnostic.Field.WIDTH;

/** Storage comparison for the whole lot and each observed source profile. */
public record BatchSavings(Summary overall, List<Profile> profiles) {
    public enum Orientation { LANDSCAPE, PORTRAIT, SQUARE, UNSPECIFIED }

    public record Profile(Optional<String> codec, Orientation orientation, Summary summary) {
    }

    public record ScoreRange(BigDecimal min, BigDecimal max) {
    }

    public record Summary(int total, int available, int measured, BigInteger sourceBytes, BigInteger mkvBytes,
                          Optional<ScoreRange> vmaf) {
        public BigInteger savedBytes() {
            return sourceBytes.subtract(mkvBytes);
        }

        public Optional<BigDecimal> savingsFraction() {
            return sourceBytes.signum() == 0 ? Optional.empty()
                    : Optional.of(new BigDecimal(savedBytes()).divide(new BigDecimal(sourceBytes), MathContext.DECIMAL128));
        }
    }

    public BatchSavings {
        profiles = List.copyOf(profiles);
    }

    record ProfileKey(Optional<String> codec, Orientation orientation) {
        static ProfileKey from(Optional<MediaDiagnostic> diagnostic) {
            var video = diagnostic.map(MediaDiagnostic::video).orElseGet(Map::of);
            var codec = Optional.ofNullable(video.get(CODEC));
            return new ProfileKey(codec, codec.isPresent() ? displayOrientation(video) : Orientation.UNSPECIFIED);
        }

    }

    private static Orientation displayOrientation(Map<Field, String> video) {
        int angle = Integer.parseInt(video.getOrDefault(DISPLAY_ROTATION, "0"));
        if (angle % 90 != 0 || "other".equals(video.get(DISPLAY_MATRIX))
                || !video.containsKey(WIDTH) || !video.containsKey(HEIGHT)
                || List.of(video.getOrDefault(SIDE_DATA, "").split(",")).contains("frame_cropping")) {
            return Orientation.UNSPECIFIED;
        }
        String ratio = video.getOrDefault(PIXEL_ASPECT_RATIO, "1:1");
        String[] parts = ("0:1".equals(ratio) ? "1:1" : ratio).split(":");
        long width = Long.parseLong(video.get(WIDTH)) * Long.parseLong(parts[0]);
        long height = Long.parseLong(video.get(HEIGHT)) * Long.parseLong(parts[1]);
        int comparison = Math.abs(angle) == 90 ? Long.compare(height, width) : Long.compare(width, height);
        return switch (comparison) {
            case -1 -> Orientation.PORTRAIT;
            case 1 -> Orientation.LANDSCAPE;
            default -> Orientation.SQUARE;
        };
    }

    static final class Accumulator {
        private int total;
        private int available;
        private int measured;
        private BigInteger sourceBytes = BigInteger.ZERO;
        private BigInteger mkvBytes = BigInteger.ZERO;
        private Optional<ScoreRange> vmaf = Optional.empty();

        boolean add(Update update) {
            int previouslyMeasured = measured;
            total++;
            if (update != null && update.state() == State.PUBLISHED
                    && update.outputStatus().orElse(null) == PublishedOutputStatus.MATCHES) {
                available++;
                update.result().filter(Av1ConversionResult::published).ifPresent(this::measure);
            }
            return measured != previouslyMeasured;
        }

        private void measure(Av1ConversionResult result) {
            if (result.candidateBytes() > 0 && result.candidateBytes() < result.sourceBytes()) {
                sourceBytes = sourceBytes.add(BigInteger.valueOf(result.sourceBytes()));
                mkvBytes = mkvBytes.add(BigInteger.valueOf(result.candidateBytes()));
                measured++;
            }
            result.vmafScore().filter(BatchQuality::validVmaf).ifPresent(score -> vmaf = Optional.of(vmaf
                    .map(range -> new ScoreRange(range.min().min(score), range.max().max(score)))
                    .orElseGet(() -> new ScoreRange(score, score))));
        }

        Summary summary() {
            return new Summary(total, available, measured, sourceBytes, mkvBytes, vmaf);
        }
    }
}
