// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.AnalysisBudgetExceededException;
import cernunos.slimdeo.application.conversion.Av1Encoder;
import cernunos.slimdeo.application.conversion.Av1Verifier.PreparedSource;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.MkvSizeEstimate;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.conversion.WorkspaceForecast;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.SampledLayout;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.Tracks;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.close;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.time;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.timeBase;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.tolerance;

/** Performs an indicative inspection of a long local MP4 before measuring its excerpts. */
final class FfmpegBoundedH264Analysis {
    private static final int MIN_VIDEO_FRAMES = 8;
    private static final BigDecimal CONTAINER_TOLERANCE = new BigDecimal("0.005");

    private FfmpegBoundedH264Analysis() { }

    static PreparedSource prepare(Path source, Path directory, AudioMode audioMode, VideoTreatment treatment,
                                  FfmpegAv1Verifier verifier) throws IOException, InterruptedException {
        if (treatment.lut().isEmpty()) {
            var movie = BoundedMp4Metadata.inspect(source);
            if (movie.isPresent()) {
                var inspected = FfmpegTrackLayout.readBoundedAnalysis(source, directory, FfmpegFrameTiming.FRAME_FIELDS);
                if (inspected.isPresent() && supports(inspected.orElseThrow().tracks())) {
                    return validate(source, directory, audioMode, movie.orElseThrow(), inspected.orElseThrow());
                }
            }
        }
        return verifier.prepareSource(source, directory, audioMode, true, treatment);
    }

    private static boolean supports(Tracks tracks) throws AnalysisBudgetExceededException {
        Row video = tracks.video();
        if (!tracks.mp4() || !"h264".equals(video.field("codec_name")) || !"avc1".equals(video.field("codec_tag_string"))
                || !video.sideData().isEmpty() || tracks.camera().timecode().isPresent()) {
            return false;
        }
        String pixels = video.field("pix_fmt");
        if (pixels.isEmpty() || tracks.audio().filter(FfmpegBoundedH264Analysis::incompleteAac).isPresent()) {
            throw new AnalysisBudgetExceededException("The MP4 probe could not determine the video or audio profile in its budget.");
        }
        return ("yuv420p".equals(pixels) || "yuvj420p".equals(pixels))
                && tracks.audio().filter(audio -> !FfmpegCopiedAudio.isStereoAacForAnalysis(audio)).isEmpty();
    }

    private static boolean incompleteAac(Row audio) {
        return "aac".equals(audio.field("codec_name"))
                && (audio.field("profile").isEmpty() || audio.field("channel_layout").isEmpty()
                    || audio.field("sample_rate").isEmpty());
    }

    private static PreparedSource validate(Path source, Path directory, AudioMode audioMode, Duration movieDuration,
                                           SampledLayout inspection) throws IOException, InterruptedException {
        Tracks tracks = inspection.tracks();
        FfmpegAv1Verifier.requireSourceStreams(tracks, directory, audioMode, VideoTreatment.PRESERVE);
        DeclaredTimeline timeline = declaredTimeline(tracks, movieDuration, inspection.containerDuration());
        checkVideoPrefix(inspection.videoFrames(), tracks, timeline);
        return new PreparedAnalysis(source, directory, audioMode, tracks, timeline.duration(), timeline.declaredFrames());
    }

    private static DeclaredTimeline declaredTimeline(Tracks tracks, Duration movieDuration, String containerDuration)
            throws AnalysisBudgetExceededException {
        try {
            Row video = tracks.video();
            BigDecimal clock = timeBase(video);
            BigDecimal period = FfmpegFrameTiming.framePeriod(video);
            long frames = video.number("nb_frames");
            BigDecimal length = time(video.number("duration_ts"), clock);
            if (frames < MIN_VIDEO_FRAMES || length.signum() <= 0
                    || !close(length, period.multiply(BigDecimal.valueOf(frames)), tolerance(clock))) {
                throw unclearTimeline();
            }
            BigDecimal origin = time(video.number("start_pts"), clock);
            BigDecimal mediaEnd = origin.add(length);
            if (tracks.audio().isPresent()) {
                Row audio = tracks.audio().orElseThrow();
                BigDecimal audioEnd = time(Math.addExact(audio.number("start_pts"), audio.number("duration_ts")),
                        timeBase(audio));
                mediaEnd = mediaEnd.max(audioEnd);
            }
            var declared = new BigDecimal(containerDuration);
            var movie = BigDecimal.valueOf(movieDuration.getSeconds()).add(BigDecimal.valueOf(movieDuration.getNano(), 9));
            if (origin.signum() != 0 || !close(mediaEnd, declared, CONTAINER_TOLERANCE)
                    || !close(movie, declared, CONTAINER_TOLERANCE)) {
                throw unclearTimeline();
            }
            return new DeclaredTimeline(clock, period, origin, FfmpegFrameTiming.duration(length), frames);
        } catch (IOException | IllegalArgumentException | ArithmeticException inconsistent) {
            if (inconsistent instanceof AnalysisBudgetExceededException budget) {
                throw budget;
            }
            throw new AnalysisBudgetExceededException("The MP4 timeline cannot support a reliable excerpt selection.", inconsistent);
        }
    }

    private static void checkVideoPrefix(List<Row> prefix, Tracks tracks, DeclaredTimeline timeline)
            throws IOException, InterruptedException {
        if (prefix.size() < MIN_VIDEO_FRAMES || prefix.size() > BoundedMp4Metadata.PREFIX_PACKETS) {
            throw new AnalysisBudgetExceededException("The packet budget did not obtain a reliable MP4 video prefix.");
        }
        boolean implicitLimitedRange = FfmpegPictureChecks.usesImplicitLimitedRange(tracks);
        var allowance = tolerance(timeline.clock());
        for (int index = 0; index < prefix.size(); index++) {
            if (Thread.interrupted()) {
                throw new InterruptedException("Bounded video preflight cancelled");
            }
            Row frame = prefix.get(index);
            if (!"0".equals(frame.field("interlaced_frame"))) {
                throw new UnsupportedSourceException(Reason.INTERLACED_VIDEO, "The MP4 prefix contains interlaced images.");
            }
            FfmpegPictureChecks.requireSourceFrame(frame, tracks.video(), implicitLimitedRange, Optional.empty());
            var span = FfmpegFrameTiming.frameSpan(frame, timeline.origin(), timeline.clock(), Optional.empty());
            var expectedStart = timeline.period().multiply(BigDecimal.valueOf(index));
            if (!FfmpegFrameTiming.progressiveFrame(frame) || !close(span.start(), expectedStart, allowance)
                    || !close(span.duration(), timeline.period(), allowance)) {
                throw new UnsupportedSourceException(Reason.UNSUPPORTED_FRAME_TIMING,
                        "The inspected MP4 prefix does not follow its declared progressive cadence.");
            }
        }
    }

    private static AnalysisBudgetExceededException unclearTimeline() {
        return new AnalysisBudgetExceededException("The MP4 timeline cannot support a reliable excerpt selection.");
    }

    private record DeclaredTimeline(BigDecimal clock, BigDecimal period, BigDecimal origin,
                                    Duration duration, long declaredFrames) { }

    private record PreparedAnalysis(Path source, Path directory, AudioMode audioMode, Tracks tracks, Duration duration,
                                    long declaredFrames) implements PreparedSource {
        @Override
        public boolean boundedPreflight() {
            return true;
        }

        @Override
        public MkvSizeEstimate estimateMkvSize(Av1Encoder.Sample sample) throws InterruptedException {
            if (!FfmpegMkvSize.supports(tracks.video(), tracks.audio(), true, audioMode)) {
                return MkvSizeEstimate.Unavailable.OUTSIDE_PROFILE;
            }
            if (tracks.audio().isPresent() || sample.videoMkvSample().isEmpty()) {
                return MkvSizeEstimate.Unavailable.MEASUREMENT_UNAVAILABLE;
            }
            return FfmpegMkvSize.estimate(source, directory, Optional.empty(), true, declaredFrames,
                    sample.videoMkvSample().orElseThrow());
        }

        @Override
        public Optional<WorkspaceForecast.Sample> workspaceSample() {
            return FfmpegWorkspaceSample.from(tracks.video(), tracks.audio(), true, false, declaredFrames, duration);
        }

        @Override
        public PublicationEvidence verify(Path candidate) {
            throw new IllegalStateException("Bounded preflight cannot verify a conversion candidate.");
        }
    }
}
