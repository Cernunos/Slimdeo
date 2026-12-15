// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import cernunos.slimdeo.application.inspection.ColorTransferConflict;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.application.inspection.VideoInfo.AdditionalVideo;
import cernunos.slimdeo.application.inspection.VideoInfo.Details;
import cernunos.slimdeo.application.inspection.VideoInfo.DisplayData;
import cernunos.slimdeo.application.inspection.VideoInfo.Track;

/** Presents the video inspector's declared characteristics. */
final class InspectionMessages {
    private final Messages messages;
    private final Locale locale;

    InspectionMessages(Messages messages, Locale locale) {
        this.messages = messages;
        this.locale = locale;
    }

    String describe(VideoInfo video) {
        String duration = video.duration().map(messages::formatDuration)
                .orElseGet(() -> messages.text("report.unknownDuration"));
        String pixels = video.pixelFormat().isBlank() ? messages.text("report.unknownPixelFormat") : video.pixelFormat();
        var lines = new ArrayList<String>();
        lines.add(messages.format("report.codec", video.codec()));
        lines.add(dimensions("report.dimensions", video.width(), video.height()));
        video.details().flatMap(Details::colorTransferConflict).ifPresent(conflict -> describeTransferConflict(conflict, lines));
        video.details().ifPresent(details -> describeRotation(details.display().rotation(),
                OptionalInt.of(video.width()), OptionalInt.of(video.height()), lines));
        lines.add(messages.format("report.pixelFormat", pixels));
        lines.add(messages.format("report.duration", duration));
        lines.add(messages.format("report.fileSize", video.fileSizeBytes()));
        video.details().ifPresent(details -> describeTracks(details, lines));
        return String.join("\n", lines);
    }

    private String dimensions(String key, int width, int height) {
        return messages.format(key, Integer.toString(width), Integer.toString(height));
    }

    private void describeRotation(OptionalInt angle, OptionalInt width, OptionalInt height, List<String> lines) {
        angle.ifPresent(rotation -> {
            lines.add(messages.format("report.rotation", rotation));
            if (Math.floorMod(rotation, 180) == 90 && width.isPresent() && height.isPresent()) {
                lines.add(dimensions("report.dimensionsAfterRotation", height.getAsInt(), width.getAsInt()));
            }
        });
    }

    private void describeTracks(Details details, List<String> lines) {
        if (!details.profile().isBlank()) {
            lines.add(messages.format("report.profile", details.profile()));
        }
        describePixelAspectRatio(details.pixelAspectRatio(), lines);
        var frameRate = NumberFormat.getNumberInstance(locale);
        frameRate.setMaximumFractionDigits(3);
        details.averageFrameRate().ifPresent(rate -> lines.add(messages.format("report.frameRate", frameRate.format(rate))));
        switch (details.fieldOrder()) {
            case "progressive" -> lines.add(messages.format("report.fieldOrder", messages.text("report.progressive")));
            case "tt", "bb", "tb", "bt" -> lines.add(messages.format("report.fieldOrder", messages.text("report.interlaced")));
            default -> { }
        }
        lines.add(colorTags(details.primaries(), details.transfer(), details.matrix(), details.range()));
        describeDisplay(details.display(), lines);
        lines.add("");
        lines.add(messages.text("report.tracks"));
        for (Track track : details.tracks()) {
            lines.add(trackSummary(track));
            track.additionalVideo().ifPresent(video -> describeAdditionalVideo(video, track, lines));
            track.additionalDisplay().ifPresent(display -> describeDisplay(display, lines));
        }
        if (details.chapterCount() > 0) {
            lines.add(messages.format("report.chapters", details.chapterCount()));
        }
    }

    private String colorTags(String primaries, String transfer, String matrix, String range) {
        return messages.format("report.colorTags", messages.declared(primaries), messages.declared(transfer),
                messages.declared(matrix), messages.declared(range));
    }

    private void describeTransferConflict(ColorTransferConflict conflict, List<String> lines) {
        lines.add(messages.format("report.containerColorTransfer", conflict.container().label()));
        lines.add(messages.format("report.bitstreamColorTransfer", conflict.bitstream().label()));
        lines.add(messages.text("unsupported.MP4_TRANSFER_CONFLICT"));
    }

    private void describePixelAspectRatio(String ratio, List<String> lines) {
        if (!ratio.isBlank()) {
            lines.add(messages.format("report.pixelAspectRatio", ratio));
        }
    }

    private void describeDisplay(DisplayData display, List<String> lines) {
        if (!display.types().isEmpty()) {
            lines.add(messages.format("report.videoSideData", String.join(", ", display.types())));
        }
        List<Integer> matrix = display.matrix();
        if (!matrix.isEmpty()) {
            lines.add(messages.text("report.displayMatrix"));
            for (int offset = 0; offset < matrix.size(); offset += 3) {
                lines.add(String.format(Locale.ROOT, "  [%d, %d, %d]", matrix.get(offset), matrix.get(offset + 1), matrix.get(offset + 2)));
            }
        }
    }

    private void describeAdditionalVideo(AdditionalVideo video, Track track, List<String> lines) {
        if (video.width().isPresent() && video.height().isPresent()) {
            lines.add(dimensions("report.dimensions", video.width().getAsInt(), video.height().getAsInt()));
        }
        track.additionalDisplay().ifPresent(display -> describeRotation(display.rotation(), video.width(), video.height(), lines));
        if (!video.pixelFormat().isBlank()) {
            lines.add(messages.format("report.pixelFormat", video.pixelFormat()));
        }
        describePixelAspectRatio(video.pixelAspectRatio(), lines);
        lines.add(colorTags(video.primaries(), video.transfer(), video.matrix(), video.range()));
    }

    private String trackSummary(Track track) {
        String type = messages.textOr("report.track." + track.type(), "report.track.other");
        String title = track.index().isPresent() ? messages.format("report.track.index", track.index().getAsInt(), type) : type;
        var properties = new ArrayList<String>();
        if (!track.codec().isBlank()) {
            properties.add(track.codec());
        }
        if (!track.tag().isBlank()) {
            properties.add(messages.format("report.track.tag", track.tag()));
        }
        if (!track.profile().isBlank()) {
            properties.add(messages.format("report.profile", track.profile()));
        }
        track.channels().ifPresent(value -> properties.add(messages.format("report.track.channels", value)));
        if (!track.channelLayout().isBlank()) {
            properties.add(messages.format("report.track.channelLayout", track.channelLayout()));
        }
        track.sampleRate().ifPresent(value -> properties.add(messages.format("report.track.sampleRate", value)));
        track.bitsPerSample().ifPresent(value -> properties.add(messages.format("report.track.bits", value)));
        return properties.isEmpty() ? title : messages.format("report.track.properties", title, String.join(" · ", properties));
    }
}
