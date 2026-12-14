// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.LongConsumer;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.conversion.WorkspaceForecast;
import cernunos.slimdeo.domain.quality.PublicationEvidence;

public interface Av1Verifier {
    Duration validateSource(Path source, Path workDirectory) throws IOException, InterruptedException;

    PublicationEvidence verify(Path source, Path candidate, Path workDirectory)
            throws IOException, InterruptedException;

    default Duration validateSource(Path source, Path workDirectory, AudioMode audioMode)
            throws IOException, InterruptedException {
        return validateSource(source, workDirectory);
    }

    default Duration validateSource(Path source, Path workDirectory, AudioMode audioMode, VideoTreatment treatment)
            throws IOException, InterruptedException {
        UnsupportedSourceException.requirePreserve(treatment);
        return validateSource(source, workDirectory, audioMode);
    }

    default PublicationEvidence verify(Path source, Path candidate, Path workDirectory, AudioMode audioMode)
            throws IOException, InterruptedException {
        return verify(source, candidate, workDirectory);
    }

    /** Prepares one source for this conversion only. The caller owns source identity and workspace lifetime. */
    default PreparedSource prepareSource(Path source, Path workDirectory, AudioMode audioMode)
            throws IOException, InterruptedException {
        return inspectSource(source, workDirectory, audioMode);
    }

    /** Reuses an inspection only when the calling job has identified the source and tool versions. */
    default PreparedSource prepareSource(Path source, Path workDirectory, AudioMode audioMode, boolean reuseInspections)
            throws IOException, InterruptedException {
        return reuseInspections ? prepareSource(source, workDirectory, audioMode)
                : inspectSource(source, workDirectory, audioMode);
    }

    default PreparedSource prepareSource(Path source, Path workDirectory, AudioMode audioMode, boolean reuseInspections,
                                          VideoTreatment treatment) throws IOException, InterruptedException {
        UnsupportedSourceException.requirePreserve(treatment);
        return prepareSource(source, workDirectory, audioMode, reuseInspections);
    }

    default PreparedSource prepareAnalysis(Path source, Path workDirectory, AudioMode audioMode, VideoTreatment treatment)
            throws IOException, InterruptedException {
        return prepareSource(source, workDirectory, audioMode, false, treatment);
    }

    private PreparedSource inspectSource(Path source, Path workDirectory, AudioMode audioMode)
            throws IOException, InterruptedException {
        Duration duration = validateSource(source, workDirectory, audioMode);
        return new PreparedSource() {
            @Override
            public Duration duration() {
                return duration;
            }

            @Override
            public PublicationEvidence verify(Path candidate) throws IOException, InterruptedException {
                return Av1Verifier.this.verify(source, candidate, workDirectory, audioMode);
            }
        };
    }

    interface PreparedSource {
        Duration duration();

        /** The analysis used a limited inspection and still requires full source validation at conversion. */
        default boolean boundedPreflight() {
            return false;
        }

        /** The number of video frames actually decoded during source validation. */
        default OptionalLong frameCount() {
            return OptionalLong.empty();
        }

        default MkvSizeEstimate estimateMkvSize(Av1Encoder.Sample sample) throws InterruptedException {
            return MkvSizeEstimate.Unavailable.MEASUREMENT_UNAVAILABLE;
        }

        /** Reuses metadata already inspected for a successful MKV projection. */
        default Optional<WorkspaceForecast.Sample> workspaceSample() {
            return Optional.empty();
        }

        PublicationEvidence verify(Path candidate) throws IOException, InterruptedException;

        /** Reports frames processed by the quality measurement when available. */
        default PublicationEvidence verify(Path candidate, LongConsumer measuredFrames)
                throws IOException, InterruptedException {
            return verify(candidate);
        }
    }
}
