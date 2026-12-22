// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.LongConsumer;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.quality.VmafMeasurement;

public interface Av1Encoder {
    BigDecimal sampleScore(Path source, Duration sourceDuration, Path workDirectory, int crf)
            throws IOException, InterruptedException;

    /** A frame-weighted score across all excerpts encoded with the specified recipe. */
    default Sample sample(Path source, Duration sourceDuration, Path workDirectory, int crf)
            throws IOException, InterruptedException {
        return new Sample(sampleScore(source, sourceDuration, workDirectory, crf), Optional.empty());
    }

    /** Opens the references for one job. Recipes are measured sequentially before closing the session. */
    default PreparedSamples prepareSamples(Path source, Duration sourceDuration, Path workDirectory)
            throws IOException, InterruptedException {
        return crf -> sample(source, sourceDuration, workDirectory, crf);
    }

    default PreparedSamples prepareSamples(Path source, Duration sourceDuration, Path workDirectory,
                                           VideoTreatment treatment) throws IOException, InterruptedException {
        UnsupportedSourceException.requirePreserve(treatment);
        return prepareSamples(source, sourceDuration, workDirectory);
    }

    /** Opens the normal excerpt references under the supported limits for indicative analysis. */
    default PreparedSamples prepareBoundedSamples(Path source, Duration sourceDuration, Path workDirectory,
                                                  VideoTreatment treatment) throws IOException, InterruptedException {
        throw new AnalysisBudgetExceededException("The selected encoder cannot bound excerpt preparation.");
    }

    default OptionalInt preset() {
        return OptionalInt.empty();
    }

    default OptionalInt preset(Path source, Path workDirectory) throws IOException, InterruptedException {
        return preset();
    }

    /** Identifies the selected native encoder configuration independently of the CRF. */
    default Recipe recipe(Path source, Path workDirectory) throws IOException, InterruptedException {
        return new Recipe(preset(source, workDirectory), Optional.empty());
    }

    default Recipe recipeForBoundedAnalysis(Path source, Path workDirectory) throws IOException, InterruptedException {
        return recipe(source, workDirectory);
    }

    /** The encoder can evaluate the full AV1 CRF interval, independently of its excerpt grid. */
    default boolean supportsAdaptiveCrf() {
        return false;
    }

    /** A second qualified encoder recipe for a source already inspected by the verifier. */
    default Optional<Recovery> prepareRecovery(Path source, Path workDirectory, AudioMode audioMode,
                                               VideoTreatment treatment) throws IOException, InterruptedException {
        return Optional.empty();
    }

    void encode(Path source, Path candidate, int crf) throws IOException, InterruptedException;

    default void encode(Path source, Path candidate, int crf, AudioMode audioMode)
            throws IOException, InterruptedException {
        if (audioMode != AudioMode.COPY) {
            throw new UnsupportedSourceException("This encoder only supports copying audio.");
        }
        encode(source, candidate, crf);
    }

    /** Reports encoded video frames when the encoder makes this measurement available. */
    default void encode(Path source, Path candidate, int crf, AudioMode audioMode, LongConsumer encodedFrames)
            throws IOException, InterruptedException {
        encode(source, candidate, crf, audioMode);
    }

    default void encode(Path source, Path candidate, int crf, AudioMode audioMode, VideoTreatment treatment,
                        LongConsumer encodedFrames) throws IOException, InterruptedException {
        UnsupportedSourceException.requirePreserve(treatment);
        if (encodedFrames == null) {
            encode(source, candidate, crf, audioMode);
        } else {
            encode(source, candidate, crf, audioMode, encodedFrames);
        }
    }

    @FunctionalInterface
    interface PreparedSamples extends AutoCloseable {
        Sample measure(int crf) throws IOException, InterruptedException;

        @Override
        default void close() throws IOException {
        }
    }

    @FunctionalInterface
    interface CandidateEncoder {
        void encode(Path candidate, int crf, LongConsumer encodedFrames) throws IOException, InterruptedException;
    }

    record PreparedEncoding(Recipe recipe, CandidateEncoder encoder) { }

    record Recovery(Kind kind, PreparedEncoding encoding) {
        public enum Kind {
            SVT_VISUAL("svt-av1-420-lp2-vq-recovery-v1"),
            AOM_PORTRAIT("libaom-av1-420-portrait-chroma-recovery-v1");

            private final String recipeId;

            Kind(String recipeId) {
                this.recipeId = recipeId;
            }

            public String recipeId() {
                return recipeId;
            }

            public static Optional<Kind> fromRecipe(String recipeId) {
                return java.util.Arrays.stream(values()).filter(kind -> kind.recipeId.equals(recipeId)).findFirst();
            }
        }
    }

    record Recipe(OptionalInt preset, Optional<String> id, List<Integer> crfSettings) {
        private static final List<Integer> STANDARD_SEARCH = List.of(38, 32, 26, 20, 14);

        public Recipe {
            crfSettings = List.copyOf(crfSettings);
            int previous = 64;
            for (int crf : crfSettings) {
                if (crf < 1 || crf >= previous) {
                    throw new IllegalArgumentException("Expected decreasing AV1 CRF settings between 1 and 63");
                }
                previous = crf;
            }
            if (crfSettings.isEmpty()) {
                throw new IllegalArgumentException("The CRF search must contain at least one setting");
            }
        }

        public Recipe(OptionalInt preset, Optional<String> id) {
            this(preset, id, STANDARD_SEARCH);
        }

        public Recipe withAdditionalCrf(int crf) {
            var extended = new ArrayList<>(crfSettings);
            extended.add(crf);
            return new Recipe(preset, id, extended);
        }
    }

    /** The optional size extrapolates video-only excerpts. It is not a measurement of the final file. */
    record Sample(BigDecimal score, Optional<VmafMeasurement> measurement, OptionalLong estimatedVideoBytes,
                  Optional<VideoMkvSample> videoMkvSample) {
        public Sample {
            if (estimatedVideoBytes.isPresent() && estimatedVideoBytes.getAsLong() <= 0) {
                throw new IllegalArgumentException("An estimated video size must be positive");
            }
        }

        public Sample(BigDecimal score, Optional<VmafMeasurement> measurement, OptionalLong estimatedVideoBytes) {
            this(score, measurement, estimatedVideoBytes, Optional.empty());
        }

        public Sample(BigDecimal score, Optional<VmafMeasurement> measurement) {
            this(score, measurement, OptionalLong.empty());
        }
    }

    record VideoMkvSample(long encodedBytes, long frames, int excerpts) {
        public VideoMkvSample {
            if (encodedBytes <= 0 || frames <= 0 || excerpts <= 0 || excerpts > frames) {
                throw new IllegalArgumentException("Expected nonempty encoded excerpts");
            }
        }
    }
}
