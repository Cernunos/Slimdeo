// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.LongConsumer;
import cernunos.slimdeo.application.conversion.Av1Encoder;
import cernunos.slimdeo.application.conversion.Av1Verifier;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.MkvSizeEstimate;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;
import cernunos.slimdeo.domain.conversion.WorkspaceForecast;
import cernunos.slimdeo.domain.quality.PublicationEvidence;
import cernunos.slimdeo.domain.quality.PublicationEvidence.CheckResult;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.Tracks;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegFrameTiming.frameDuration;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegFrameTiming.framePeriod;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegFrameTiming.progressiveFrame;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.PICTURE_FIELDS;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.close;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.positiveDuration;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.time;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.timeBase;
import static cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTimestamps.tolerance;

/** Proves alignment, signal preservation and quality before a staged AV1 file can be published. */
public final class FfmpegAv1Verifier implements Av1Verifier {
    private static final Duration MEDIA_TIMEOUT = Duration.ofHours(6);
    private static final Set<String> SDR_TRANSFERS = Set.of("", "bt709", "gamma22", "gamma28", "smpte170m",
            "smpte240m", "iec61966-2-1", "iec61966-2-4", "bt1361e", "bt2020-10", "bt2020-12");
    private static final Set<String> LOG_TRANSFERS = Set.of("log", "log100", "log316", "log_sqrt");
    private static final String FRAME_FIELDS = "frame=pts,duration,pkt_duration,interlaced_frame,repeat_pict,"
            + PICTURE_FIELDS + ":frame_side_data=" + QuickTimeDisplay.SIDE_DATA_FIELDS;
    public static boolean supportsSourceTransfer(String transfer) {
        return SDR_TRANSFERS.contains(transfer) || LOG_TRANSFERS.contains(transfer);
    }

    @Override
    public Duration validateSource(Path source, Path workDirectory) throws IOException, InterruptedException {
        return validateSource(source, workDirectory, AudioMode.COPY);
    }

    @Override
    public Duration validateSource(Path source, Path workDirectory, AudioMode requestedAudio)
            throws IOException, InterruptedException {
        return validateSource(source, workDirectory, requestedAudio, VideoTreatment.PRESERVE);
    }

    @Override
    public Duration validateSource(Path source, Path workDirectory, AudioMode requestedAudio, VideoTreatment treatment)
            throws IOException, InterruptedException {
        return inspectSource(source, workDirectory, requestedAudio, treatment,
                workDirectory.resolve("source-frames.xml")).duration();
    }

    @Override
    public PreparedSource prepareSource(Path source, Path workDirectory, AudioMode requestedAudio)
            throws IOException, InterruptedException {
        return prepareSource(source, workDirectory, requestedAudio, true, VideoTreatment.PRESERVE);
    }

    @Override
    public PreparedSource prepareSource(Path source, Path workDirectory, AudioMode requestedAudio, boolean reuseInspections,
                                        VideoTreatment treatment) throws IOException, InterruptedException {
        if (!reuseInspections) {
            var duration = validateSource(source, workDirectory, requestedAudio, treatment);
            return new PreparedMedia(source, workDirectory, requestedAudio, treatment, duration, Optional.empty());
        }
        Path frames = Files.createTempFile(workDirectory, "inspected-source-frames-", ".xml");
        var inspection = inspectSource(source, workDirectory, requestedAudio, treatment, frames);
        return new PreparedMedia(source, workDirectory, requestedAudio, treatment, inspection.duration(),
                Optional.of(inspection));
    }

    @Override
    public PreparedSource prepareAnalysis(Path source, Path workDirectory, AudioMode audioMode, VideoTreatment treatment)
            throws IOException, InterruptedException {
        return prepareSource(source, workDirectory, audioMode, true, treatment);
    }

    private static SourceInspection inspectSource(Path source, Path workDirectory, AudioMode requestedAudio,
                                                  VideoTreatment treatment, Path frameReport)
            throws IOException, InterruptedException {
        Tracks tracks = FfmpegTrackLayout.read(source, workDirectory, false);
        var display = QuickTimeDisplay.inspectSource(source, tracks, treatment);
        requireSourceStreams(tracks, workDirectory, requestedAudio, treatment);
        var subtitles = FfmpegTextSubtitles.inspect(source, workDirectory, tracks, treatment);
        decodeFrameReport(source, workDirectory, frameReport);
        var timing = FfmpegFrameTiming.inspect(source, frameReport, tracks, display);
        FfmpegTextSubtitles.requireWithin(subtitles, timing.origin(), timing.duration());
        return new SourceInspection(tracks, frameReport, timing.duration(), timing.frames(), subtitles, display, timing.quickTimeTimeline());
    }

    private static void requireSourceStreams(Tracks tracks, Path workDirectory, AudioMode requestedAudio,
                                             VideoTreatment treatment) throws IOException, InterruptedException {
        Row video = tracks.video();
        FfmpegAv1Encoder.requireAvailable(FfmpegPictureFormat.from(video).requireSupported(), workDirectory);
        boolean lutApplied = treatment.lut().isPresent();
        String transfer = video.field("color_transfer");
        boolean logWithoutContext = LOG_TRANSFERS.contains(transfer) && !lutApplied && !tracks.camera().declaresSLog3();
        if (!supportsSourceTransfer(transfer) || logWithoutContext) {
            throw new UnsupportedSourceException(Reason.UNSUPPORTED_COLOR_TRANSFER,
                    "The input declares a transfer characteristic outside the qualified SDR or S-Log3 profile.");
        }
        if (lutApplied) {
            FfmpegLut.requireInputProfile(video);
        }
        if (!progressive(video.field("field_order"))) {
            throw new UnsupportedSourceException(Reason.INTERLACED_VIDEO, "The input must be progressive.");
        }
        if (tracks.audio().isPresent()) {
            Row audio = tracks.audio().orElseThrow();
            FfmpegAudio.requireTranscodable(audio, FfmpegAudio.resolvedMode(requestedAudio, audio));
        }
    }

    @Override
    public PublicationEvidence verify(Path source, Path candidate, Path workDirectory)
            throws IOException, InterruptedException {
        return verify(source, candidate, workDirectory, AudioMode.COPY);
    }

    @Override
    public PublicationEvidence verify(Path source, Path candidate, Path workDirectory, AudioMode requestedAudio)
            throws IOException, InterruptedException {
        return verify(source, candidate, workDirectory, requestedAudio, VideoTreatment.PRESERVE,
                Optional.empty(), frames -> { });
    }

    private static PublicationEvidence verify(Path source, Path candidate, Path workDirectory, AudioMode requestedAudio,
                                              VideoTreatment treatment, Optional<SourceInspection> inspection,
                                              LongConsumer progress)
            throws IOException, InterruptedException {
        long sourceBytes = Files.size(source);
        long candidateBytes = Files.size(candidate);
        if (sourceBytes <= 0 || candidateBytes <= 0) {
            throw new IOException("The source and candidate must be nonempty");
        }
        Tracks original = inspection.isPresent() ? inspection.orElseThrow().tracks() : FfmpegTrackLayout.read(source, workDirectory, false);
        Tracks converted;
        try {
            converted = FfmpegTrackLayout.read(candidate, workDirectory, true);
        } catch (UnsupportedSourceException invalidLayout) {
            return rejected(sourceBytes, candidateBytes, MediaCheck.TRACKS);
        }

        Row originalVideo = original.video();
        Row convertedVideo = converted.video();
        boolean lutApplied = treatment.lut().isPresent();
        if (!original.matchesCandidateLayout(converted, treatment)) {
            return rejected(sourceBytes, candidateBytes, MediaCheck.TRACKS);
        }
        var display = inspection.isPresent() ? inspection.orElseThrow().display()
                : QuickTimeDisplay.inspectSource(source, original, treatment);
        if (!FfmpegPictureChecks.sameStreamGeometry(originalVideo, convertedVideo, display)) {
            return rejected(sourceBytes, candidateBytes, MediaCheck.DIMENSIONS);
        }
        boolean implicitLimitedRange = FfmpegPictureChecks.usesImplicitLimitedRange(original);
        if (!FfmpegPictureChecks.sameStreamColor(originalVideo, convertedVideo, implicitLimitedRange, lutApplied, display)) {
            return rejected(sourceBytes, candidateBytes, MediaCheck.COLOR);
        }
        Path originalFrames = inspection.isPresent() ? inspection.orElseThrow().frames()
                : decodeFrameReport(source, workDirectory, workDirectory.resolve("source-frames.xml"));
        var quickTimeTimeline = sourceTimeline(source, originalFrames, original, display, inspection);
        var frames = comparePresentation(originalFrames, candidate, workDirectory, original, convertedVideo, lutApplied,
                display, quickTimeTimeline);
        if (frames instanceof FrameMismatch mismatch) {
            return rejected(sourceBytes, candidateBytes, mismatch.check());
        }
        var alignment = (Alignment) frames;
        var soundFailure = failedAudioCheck(source, candidate, workDirectory, alignment, original, converted, requestedAudio);
        if (soundFailure.isPresent()) {
            return rejected(sourceBytes, candidateBytes, soundFailure.orElseThrow());
        }
        var subtitles = inspection.isPresent() ? inspection.orElseThrow().subtitles()
                : FfmpegTextSubtitles.inspect(source, workDirectory, original, treatment);
        if (!FfmpegTextSubtitles.matches(subtitles, candidate, workDirectory, converted.subtitle(),
                alignment.sourceOrigin(), alignment.candidateOrigin())) {
            return rejected(sourceBytes, candidateBytes, MediaCheck.TRACKS);
        }
        if (!cameraArchiveMatches(source, workDirectory, original.camera(), converted.attachments(), lutApplied)) {
            return new PublicationEvidence(sourceBytes, candidateBytes, Optional.empty(),
                    Map.of(MediaCheck.TRACKS, CheckResult.FAILED, MediaCheck.CAMERA_ARCHIVE, CheckResult.FAILED));
        }

        var report = measureVideo(source, candidate, workDirectory, originalVideo, alignment, treatment, progress,
                display, quickTimeTimeline);
        var checks = new EnumMap<MediaCheck, CheckResult>(MediaCheck.class);
        for (MediaCheck check : MediaCheck.values()) {
            if (check != MediaCheck.AUDIO_COPY) {
                checks.put(check, CheckResult.PASSED);
            }
        }
        return new PublicationEvidence(sourceBytes, candidateBytes, Optional.of(report.measurement()), checks,
                converted.audio().map(track -> track.field("codec_name")), OptionalLong.of(alignment.frames()),
                report.chroma());
    }

    private static Optional<QuickTimeVideoTimeline> sourceTimeline(Path source, Path report, Tracks tracks,
                                                                   Optional<QuickTimeDisplay> display,
                                                                   Optional<SourceInspection> inspection)
            throws IOException, InterruptedException {
        if (inspection.isPresent()) {
            return inspection.orElseThrow().quickTimeTimeline();
        }
        return display.isPresent() ? FfmpegFrameTiming.inspect(source, report, tracks, display).quickTimeTimeline() : Optional.empty();
    }

    private static VmafScorer.Report measureVideo(Path source, Path candidate, Path directory, Row original,
                                                   Alignment alignment, VideoTreatment treatment, LongConsumer progress,
                                                   Optional<QuickTimeDisplay> display, Optional<QuickTimeVideoTimeline> quickTimeTimeline)
            throws IOException, InterruptedException {
        var period = quickTimeTimeline.isEmpty() ? Optional.of(FfmpegFrameTiming.duration(framePeriod(original)))
                : Optional.<Duration>empty();
        var lut = FfmpegLut.prepare(treatment, directory);
        return VmafScorer.measureFullVideo(source, candidate, directory, MEDIA_TIMEOUT, period,
                FfmpegPictureFormat.from(original), alignment.frames(), progress, lut, display);
    }

    private static PublicationEvidence rejected(long sourceBytes, long candidateBytes, MediaCheck reason) {
        return new PublicationEvidence(sourceBytes, candidateBytes, Optional.empty(),
                Map.of(reason, CheckResult.FAILED));
    }

    private static Optional<MediaCheck> failedAudioCheck(Path source, Path candidate, Path directory, Alignment alignment,
                                                        Tracks original, Tracks converted, AudioMode requestedAudio)
            throws IOException, InterruptedException {
        if (original.audio().isEmpty()) {
            return Optional.empty();
        }
        Row audio = original.audio().orElseThrow();
        Row outputAudio = converted.audio().orElseThrow();
        boolean verifyAacCopy = requestedAudio == AudioMode.COPY && (original.matroska() || original.mp4())
                && FfmpegCopiedAudio.isStereoAac(audio);
        return compareAudio(source, candidate, directory, alignment, audio, outputAudio, requestedAudio, verifyAacCopy)
                ? Optional.empty() : Optional.of(verifyAacCopy ? MediaCheck.AUDIO_COPY : MediaCheck.TRACKS);
    }

    private static boolean cameraArchiveMatches(Path source, Path directory, FfmpegCameraTracks.Metadata camera,
                                                List<Row> attachments, boolean lutApplied)
            throws IOException, InterruptedException {
        if (!camera.needsArchive(lutApplied)) {
            return attachments.isEmpty();
        }
        if (attachments.isEmpty()) {
            return false;
        }
        var actual = attachments.stream().map(row -> new CameraArchiveParts.Signature(
                FfmpegCameraTracks.tag(row, "filename").orElse(""),
                FfmpegCameraTracks.tag(row, "mimetype").orElse(""), row.field("extradata_hash"))).toList();
        try {
            return FfmpegCameraTracks.expectedArchiveParts(source, directory).equals(actual);
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.CAMERA_ARCHIVE, failure);
        }
    }

    private static FrameComparison comparePresentation(Path originalReport, Path candidate, Path directory, Tracks source,
                                                        Row converted, boolean lutApplied, Optional<QuickTimeDisplay> display,
                                                        Optional<QuickTimeVideoTimeline> quickTimeTimeline)
            throws IOException, InterruptedException {
        if (quickTimeTimeline.isPresent()) {
            return compareQuickTimeFrames(originalReport, candidate, directory, source, converted, lutApplied, display,
                    quickTimeTimeline.orElseThrow());
        }
        return compareFrames(originalReport, candidate, directory, source, converted, lutApplied, display);
    }

    private static FrameComparison compareFrames(Path originalReport, Path candidate, Path directory, Tracks source,
                                                 Row converted, boolean lutApplied, Optional<QuickTimeDisplay> display)
            throws IOException, InterruptedException {
        Row original = source.video();
        Path convertedReport = decodeFrameReport(candidate, directory, directory.resolve("candidate-frames.xml"));
        BigDecimal sourceTimeBase = timeBase(original);
        BigDecimal candidateTimeBase = timeBase(converted);
        BigDecimal tolerance = tolerance(sourceTimeBase, candidateTimeBase);
        boolean implicitLimitedRange = FfmpegPictureChecks.usesImplicitLimitedRange(source);
        BigDecimal period = framePeriod(original);
        var legacyTiming = FfmpegFrameTiming.Legacy.read(source, sourceTimeBase, period);
        var fallbackFrameDuration = legacyTiming.flatMap(FfmpegFrameTiming.Legacy::fallbackFrameDuration);
        try (var originals = new ProbeRows(originalReport, "frame");
             var conversions = new ProbeRows(convertedReport, "frame")) {
            long frames = 0;
            BigDecimal sourceOrigin = BigDecimal.ZERO;
            BigDecimal sourceEnd = BigDecimal.ZERO;
            BigDecimal candidateOrigin = BigDecimal.ZERO;
            for (;;) {
                Row before = originals.next();
                Row after = conversions.next();
                if (before == null || after == null) {
                    boolean complete = legacyTiming.isEmpty()
                            || legacyTiming.orElseThrow().covers(sourceOrigin, sourceEnd, tolerance);
                    return before == null && after == null && frames > 0 && complete
                            ? new Alignment(frames, sourceOrigin, candidateOrigin)
                            : new FrameMismatch(MediaCheck.TIMELINE);
                }
                BigDecimal sourcePts = time(before.number("pts"), sourceTimeBase);
                BigDecimal candidatePts = time(after.number("pts"), candidateTimeBase);
                if (frames == 0) {
                    sourceOrigin = sourcePts;
                    candidateOrigin = candidatePts;
                }
                var failedPicture = FfmpegPictureChecks.failedFrameCheck(before, after, implicitLimitedRange, lutApplied, display);
                if (failedPicture.isPresent()) {
                    return new FrameMismatch(failedPicture.orElseThrow());
                }
                BigDecimal sourceDuration = frameDuration(before, sourceTimeBase, fallbackFrameDuration);
                BigDecimal sourceOffset = sourcePts.subtract(sourceOrigin);
                boolean constantLegacyCadence = legacyTiming.isEmpty()
                        || (close(sourceOffset, period.multiply(BigDecimal.valueOf(frames)), tolerance)
                        && close(sourceDuration, period, tolerance));
                if (!progressiveFrame(before) || !progressiveFrame(after)
                        || !constantLegacyCadence || !close(sourceOffset, candidatePts.subtract(candidateOrigin), tolerance)
                        || !close(sourceDuration,
                                time(positiveDuration(after), candidateTimeBase), tolerance)) {
                    return new FrameMismatch(MediaCheck.TIMELINE);
                }
                sourceEnd = sourcePts.add(sourceDuration);
                frames++;
            }
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.VIDEO_DECODE, failure);
        }
    }

    private static FrameComparison compareQuickTimeFrames(Path originalReport, Path candidate, Path directory, Tracks source,
                                                          Row converted, boolean lutApplied, Optional<QuickTimeDisplay> display,
                                                          QuickTimeVideoTimeline timeline)
            throws IOException, InterruptedException {
        Path convertedReport = decodeFrameReport(candidate, directory, directory.resolve("candidate-frames.xml"));
        BigDecimal sourceClock = timeBase(source.video());
        BigDecimal candidateClock = timeBase(converted);
        BigDecimal tolerance = tolerance(sourceClock, candidateClock);
        boolean implicitLimitedRange = FfmpegPictureChecks.usesImplicitLimitedRange(source);
        try (var originals = new ProbeRows(originalReport, "frame"); var conversions = new ProbeRows(convertedReport, "frame")) {
            Row after = conversions.next();
            if (after == null) {
                return new FrameMismatch(MediaCheck.TIMELINE);
            }
            BigDecimal sourceOrigin = time(timeline.origin(), sourceClock);
            BigDecimal candidateOrigin = time(after.number("pts"), candidateClock);
            // The camera attachment keeps its original edited times, so its video origin must stay aligned.
            if (!close(sourceOrigin, candidateOrigin, tolerance)) {
                return new FrameMismatch(MediaCheck.TIMELINE);
            }
            Optional<FfmpegFrameTiming.PreviousFrame> previous = Optional.empty();
            for (var planned : timeline.frames()) {
                Row before = originals.next();
                if (before == null || after == null) {
                    return new FrameMismatch(MediaCheck.TIMELINE);
                }
                var invalidPicture = FfmpegPictureChecks.failedFrameCheck(before, after, implicitLimitedRange, lutApplied, display);
                if (invalidPicture.isPresent()) {
                    return new FrameMismatch(invalidPicture.orElseThrow());
                }
                var expected = FfmpegFrameTiming.expectedSpan(planned, sourceClock);
                var actual = FfmpegFrameTiming.candidateSpan(after, candidateOrigin, candidateClock);
                if (!FfmpegFrameTiming.matchesCandidateSpan(actual, expected, previous, tolerance)) {
                    return new FrameMismatch(MediaCheck.TIMELINE);
                }
                previous = Optional.of(new FfmpegFrameTiming.PreviousFrame(actual.orElseThrow(), expected));
                after = conversions.next();
            }
            return after == null && originals.next() == null
                    ? new Alignment(timeline.frames().size(), sourceOrigin, candidateOrigin)
                    : new FrameMismatch(MediaCheck.TIMELINE);
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.VIDEO_DECODE, failure);
        }
    }

    private static boolean compareAudio(Path source, Path candidate, Path directory, Alignment video,
                                        Row original, Row converted, AudioMode requested, boolean verifyAacCopy)
            throws IOException, InterruptedException {
        var mode = FfmpegAudio.resolvedMode(requested, original);
        try {
            if (mode != AudioMode.COPY) {
                return FfmpegAudio.compareTranscoded(source, candidate, directory, original, converted, mode,
                        video.sourceOrigin(), video.candidateOrigin(), MEDIA_TIMEOUT);
            }
            return FfmpegCopiedAudio.matches(source, candidate, directory, original, converted,
                    video.sourceOrigin(), video.candidateOrigin(), verifyAacCopy, MEDIA_TIMEOUT);
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.MEDIA_TRACKS, failure);
        }
    }

    private static Path decodeFrameReport(Path input, Path directory, Path report)
            throws IOException, InterruptedException {
        try {
            MediaCommands.runToFile(directory, FfmpegTrackLayout.probe(input, "-err_detect", "explode", "-select_streams", "v:0",
                    "-show_entries", FRAME_FIELDS), MEDIA_TIMEOUT, report);
        } catch (IOException failure) {
            throw ConversionFailure.operation(ConversionFailure.Reason.VIDEO_DECODE, failure);
        }
        return report;
    }

    private static boolean progressive(String fieldOrder) {
        return fieldOrder.isEmpty() || "progressive".equals(fieldOrder);
    }

    private record SourceInspection(Tracks tracks, Path frames, Duration duration, long frameCount,
                                    Optional<Tx3gTextMetadata.Track> subtitles, Optional<QuickTimeDisplay> display,
                                    Optional<QuickTimeVideoTimeline> quickTimeTimeline) { }

    private record PreparedMedia(Path source, Path workDirectory, AudioMode audioMode, VideoTreatment treatment,
                                 Duration duration, Optional<SourceInspection> inspection)
            implements PreparedSource {
        @Override
        public MkvSizeEstimate estimateMkvSize(Av1Encoder.Sample sample) throws InterruptedException {
            if (inspection.isEmpty()) {
                return MkvSizeEstimate.Unavailable.MEASUREMENT_UNAVAILABLE;
            }
            var inspected = inspection.orElseThrow();
            var tracks = inspected.tracks();
            if (treatment.lut().isPresent() || tracks.camera().needsArchive(false) || tracks.subtitle().isPresent()
                    || !FfmpegMkvSize.supports(tracks.video(), tracks.audio(), tracks.matroska() || tracks.mp4(), audioMode)) {
                return MkvSizeEstimate.Unavailable.OUTSIDE_PROFILE;
            }
            if (sample.videoMkvSample().isEmpty()) {
                return MkvSizeEstimate.Unavailable.MEASUREMENT_UNAVAILABLE;
            }
            return FfmpegMkvSize.estimate(source, workDirectory, tracks.audio(), tracks.mp4(), inspected.frameCount(),
                    sample.videoMkvSample().orElseThrow());
        }

        @Override
        public OptionalLong frameCount() {
            return inspection.isPresent() ? OptionalLong.of(inspection.orElseThrow().frameCount()) : OptionalLong.empty();
        }

        @Override
        public Optional<WorkspaceForecast.Sample> workspaceSample() {
            return inspection.filter(inspected -> inspected.tracks().subtitle().isEmpty())
                    .flatMap(inspected -> FfmpegWorkspaceSample.from(inspected.tracks().video(), inspected.tracks().audio(),
                    inspected.tracks().mp4(), inspected.tracks().matroska(), inspected.frameCount(), duration));
        }

        @Override
        public PublicationEvidence verify(Path candidate) throws IOException, InterruptedException {
            return verify(candidate, frames -> { });
        }

        @Override
        public PublicationEvidence verify(Path candidate, LongConsumer progress) throws IOException, InterruptedException {
            return FfmpegAv1Verifier.verify(source, candidate, workDirectory, audioMode, treatment, inspection, progress);
        }
    }

    private sealed interface FrameComparison permits Alignment, FrameMismatch { }

    private record Alignment(long frames, BigDecimal sourceOrigin, BigDecimal candidateOrigin)
            implements FrameComparison { }

    private record FrameMismatch(MediaCheck check) implements FrameComparison { }
}
