// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.io.Serial;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

public final class UnsupportedSourceException extends IOException {
    @Serial
    private static final long serialVersionUID = 1L;
    private static final String ISSUE = "UNSUPPORTED_SOURCE";
    private static final Pattern PIXEL_FORMAT_NAME = Pattern.compile("[a-z0-9_]{1,48}");

    public enum Reason {
        UNKNOWN,
        NO_VIDEO,
        NO_DECODABLE_FRAMES,
        MULTIPLE_VIDEO_TRACKS,
        MULTIPLE_AUDIO_TRACKS,
        TIMECODE_TRACK,
        CAMERA_METADATA_TRACK,
        ADDITIONAL_TRACK,
        CHAPTERS,
        UNSUPPORTED_PIXEL_FORMAT,
        AV1_422_ENCODER_UNAVAILABLE,
        LUT_UNAVAILABLE,
        LUT_CHANGED,
        LUT_UNSUPPORTED,
        UNSUPPORTED_COLOR_TRANSFER,
        UNSUPPORTED_VIDEO_METADATA,
        UNSUPPORTED_VIDEO_FRAME_METADATA,
        MP4_DISPLAY_PROFILE,
        MP4_DISPLAY_MATRIX,
        MP4_COLOR_DECLARATION,
        MP4_TRANSFER_CONFLICT,
        METT_SAMPLE_TIMELINE,
        QUICKTIME_DISPLAY_CROP,
        QUICKTIME_DISPLAY_MATRIX,
        QUICKTIME_DISPLAY_PROFILE,
        QUICKTIME_VIDEO_TIMELINE_EDIT,
        QUICKTIME_VIDEO_TIMELINE_DURATION,
        QUICKTIME_VIDEO_TIMELINE_TIMESTAMPS,
        INTERLACED_VIDEO,
        VIDEO_FORMAT_CHANGES,
        UNSUPPORTED_FRAME_TIMING,
        UNSUPPORTED_AUDIO_FORMAT,
        UNSUPPORTED_AUDIO_CHANNELS,
        INVALID_AUDIO_TIMELINE,
        AUDIO_CLIPPING
    }

    private final Reason reason;
    private final String detectedPixelFormat;
    private final DetectedTrack detectedTrack;

    public UnsupportedSourceException(String message) {
        this(Reason.UNKNOWN, message);
    }

    public UnsupportedSourceException(Reason reason, String message) {
        this(reason, message, null, null);
    }

    private UnsupportedSourceException(Reason reason, String message, String detectedPixelFormat,
                                       DetectedTrack detectedTrack) {
        super(message);
        this.reason = Objects.requireNonNull(reason);
        this.detectedPixelFormat = detectedPixelFormat;
        this.detectedTrack = detectedTrack;
    }

    public static UnsupportedSourceException forPixelFormat(String reportedFormat) {
        return new UnsupportedSourceException(Reason.UNSUPPORTED_PIXEL_FORMAT,
                "The input pixel format is outside the qualified profile.",
                Optional.ofNullable(reportedFormat).filter(UnsupportedSourceException::isPixelFormatName).orElse(null), null);
    }

    public static UnsupportedSourceException forAdditionalTrack(DetectedTrack track) {
        return forAdditionalTrack(track, "The input has a track with no qualified preservation rule.");
    }

    public static UnsupportedSourceException forAdditionalTrack(DetectedTrack track, String explanation) {
        return new UnsupportedSourceException(Reason.ADDITIONAL_TRACK,
                explanation, null, Objects.requireNonNull(track));
    }

    public static UnsupportedSourceException restored(Reason reason, Optional<String> pixelFormat,
                                                      Optional<DetectedTrack> track) {
        return pixelFormat.map(UnsupportedSourceException::forPixelFormat)
                .or(() -> track.map(UnsupportedSourceException::forAdditionalTrack))
                .orElseGet(() -> new UnsupportedSourceException(reason, null));
    }

    static void requirePreserve(VideoTreatment treatment) throws UnsupportedSourceException {
        if (treatment.lut().isPresent()) {
            throw new UnsupportedSourceException(Reason.LUT_UNSUPPORTED, "This media adapter does not support applying a LUT.");
        }
    }

    public static boolean isPixelFormatName(String value) {
        return PIXEL_FORMAT_NAME.matcher(value).matches();
    }

    public Reason reason() {
        return reason;
    }

    public Optional<String> detectedPixelFormat() {
        return Optional.ofNullable(detectedPixelFormat);
    }

    public Optional<DetectedTrack> detectedTrack() {
        return Optional.ofNullable(detectedTrack);
    }

    public String issueCode() {
        return reason == Reason.UNKNOWN ? ISSUE : ISSUE + "_" + reason.name();
    }

    public static Optional<Reason> reasonForIssue(String code) {
        if (ISSUE.equals(code)) {
            return Optional.of(Reason.UNKNOWN);
        }
        String prefix = ISSUE + "_";
        if (!code.startsWith(prefix)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Reason.valueOf(code.substring(prefix.length())));
        } catch (IllegalArgumentException unknownReason) {
            return Optional.empty();
        }
    }
}
