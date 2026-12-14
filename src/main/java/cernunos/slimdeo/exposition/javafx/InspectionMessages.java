// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.application.inspection.VideoInfo.Details;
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
        video.details().ifPresent(details -> details.displayRotation().ifPresent(rotation -> {
            lines.add(messages.format("report.rotation", rotation));
            if (Math.floorMod(rotation, 180) == 90) {
                lines.add(dimensions("report.dimensionsAfterRotation", video.height(), video.width()));
            }
        }));
        lines.add(messages.format("report.pixelFormat", pixels));
        lines.add(messages.format("report.duration", duration));
        lines.add(messages.format("report.fileSize", video.fileSizeBytes()));
        video.details().ifPresent(details -> describeTracks(details, lines));
        return String.join("\n", lines);
    }

    private String dimensions(String key, int width, int height) {
        return messages.format(key, Integer.toString(width), Integer.toString(height));
    }

    private void describeTracks(Details details, List<String> lines) {
        if (!details.profile().isBlank()) {
            lines.add(messages.format("report.profile", details.profile()));
        }
        var frameRate = NumberFormat.getNumberInstance(locale);
        frameRate.setMaximumFractionDigits(3);
        details.averageFrameRate().ifPresent(rate -> lines.add(messages.format("report.frameRate", frameRate.format(rate))));
        switch (details.fieldOrder()) {
            case "progressive" -> lines.add(messages.format("report.fieldOrder", messages.text("report.progressive")));
            case "tt", "bb", "tb", "bt" -> lines.add(messages.format("report.fieldOrder", messages.text("report.interlaced")));
            default -> { }
        }
        lines.add(messages.format("report.colorTags", messages.declared(details.primaries()), messages.declared(details.transfer()),
                messages.declared(details.matrix()), messages.declared(details.range())));
        if (!details.videoSideData().isEmpty()) {
            lines.add(messages.format("report.videoSideData", String.join(", ", details.videoSideData())));
        }
        lines.add("");
        lines.add(messages.text("report.tracks"));
        for (Track track : details.tracks()) {
            lines.add(describeTrack(track));
        }
        if (details.chapterCount() > 0) {
            lines.add(messages.format("report.chapters", details.chapterCount()));
        }
    }

    private String describeTrack(Track track) {
        String type = messages.textOr("report.track." + track.type(), "report.track.other");
        var properties = new ArrayList<String>();
        if (!track.codec().isBlank()) {
            properties.add(track.codec());
        }
        if (!track.tag().isBlank() && !"[0][0][0][0]".equals(track.tag()) && !track.tag().equals(track.codec())) {
            properties.add(track.tag());
        }
        track.channels().ifPresent(value -> properties.add(messages.format("report.track.channels", value)));
        track.sampleRate().ifPresent(value -> properties.add(messages.format("report.track.sampleRate", value)));
        track.bitsPerSample().ifPresent(value -> properties.add(messages.format("report.track.bits", value)));
        return properties.isEmpty() ? type : messages.format("report.track.properties", type, String.join(" · ", properties));
    }
}
