// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException.Reason;
import cernunos.slimdeo.domain.quality.PublicationEvidence.MediaCheck;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTrackLayout.Tracks;
import cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Checks the native raster, color signaling and any qualified display geometry. */
final class FfmpegPictureChecks {
    private FfmpegPictureChecks() { }

    static void requireSourceFrame(Row frame, Row video, boolean implicitLimitedRange, Optional<QuickTimeDisplay> display)
            throws UnsupportedSourceException {
        if (!geometry(frame).equals(geometry(video))
                || !color(frame, implicitLimitedRange).equals(color(video, implicitLimitedRange))) {
            throw new UnsupportedSourceException(Reason.VIDEO_FORMAT_CHANGES,
                    "The picture format or color parameters change during the input.");
        }
        boolean recognized = display.map(value -> value.allowsFrame(frame, true)).orElseGet(() -> onlyIdentification(frame));
        if (!recognized) {
            throw new UnsupportedSourceException(display.isPresent() ? Reason.QUICKTIME_DISPLAY_MATRIX : Reason.UNSUPPORTED_VIDEO_METADATA,
                    "The input frames have additional video signal metadata outside the qualified profile.");
        }
    }

    static boolean sameStreamGeometry(Row original, Row converted, Optional<QuickTimeDisplay> display) {
        if (!geometry(original).equals(geometry(converted))) {
            return false;
        }
        if (display.isEmpty()) {
            return true;
        }
        try {
            return display.orElseThrow().matchesCandidate(QuickTimeDisplay.readCandidate(converted));
        } catch (IOException invalidGeometry) {
            return false;
        }
    }

    static boolean sameStreamColor(Row original, Row converted, boolean implicitLimitedRange, boolean lutApplied,
                                   Optional<QuickTimeDisplay> display) {
        return (display.isPresent() || converted.sideData().isEmpty())
                && sameColor(original, converted, implicitLimitedRange, lutApplied);
    }

    static Optional<MediaCheck> failedFrameCheck(Row original, Row converted, boolean implicitLimitedRange,
                                                 boolean lutApplied, Optional<QuickTimeDisplay> display) {
        if (!geometry(original).equals(geometry(converted))
                || display.filter(value -> !value.allowsFrame(original, true) || !value.allowsFrame(converted, false)).isPresent()) {
            return Optional.of(MediaCheck.DIMENSIONS);
        }
        if ((display.isEmpty() && !onlyIdentification(converted))
                || !sameColor(original, converted, implicitLimitedRange, lutApplied)) {
            return Optional.of(MediaCheck.COLOR);
        }
        return Optional.empty();
    }

    static boolean usesImplicitLimitedRange(Tracks tracks) {
        // H.264 Annex E and FFmpeg's qualified legacy YUV decoders use limited range when unspecified.
        return "h264".equals(tracks.video().field("codec_name")) || tracks.legacyProfile().isPresent();
    }

    private static boolean sameColor(Row original, Row converted, boolean implicitLimitedRange, boolean lutApplied) {
        return outputColor(original, implicitLimitedRange, lutApplied).equals(color(converted, implicitLimitedRange));
    }

    private static List<String> geometry(Row row) {
        String aspect = row.field("sample_aspect_ratio");
        if (aspect.isEmpty() || "0:1".equals(aspect)) {
            // An omitted SAR and an explicit square-pixel SAR have the same default display geometry.
            aspect = "1:1";
        }
        return List.of(row.field("width"), row.field("height"), aspect);
    }

    private static PictureColor color(Row row, boolean implicitLimitedRange) {
        String range = FfmpegPictureFormat.effectiveRange(row.field("pix_fmt"), row.field("color_range"), implicitLimitedRange);
        return new PictureColor(FfmpegPictureFormat.normalizedPixels(row.field("pix_fmt")), range,
                row.field("color_space"), row.field("color_transfer"),
                row.field("color_primaries"), row.field("chroma_location"));
    }

    private static PictureColor outputColor(Row original, boolean implicitLimitedRange, boolean lutApplied) {
        if (lutApplied) {
            return new PictureColor(FfmpegPictureFormat.normalizedPixels(original.field("pix_fmt")),
                    FfmpegLut.OUTPUT_RANGE, FfmpegLut.OUTPUT_MATRIX, FfmpegLut.OUTPUT_TRANSFER,
                    FfmpegLut.OUTPUT_PRIMARIES, original.field("chroma_location"));
        }
        return color(original, implicitLimitedRange);
    }

    private static boolean onlyIdentification(Row row) {
        // The usual x264/x265 encoder identification SEI is not video format or color signaling.
        return row.sideData().stream().allMatch(data -> "H.26[45] User Data Unregistered SEI message"
                .equals(data.get("side_data_type")));
    }

    private record PictureColor(String pixels, String range, String matrix, String transfer, String primaries, String chroma) { }
}
