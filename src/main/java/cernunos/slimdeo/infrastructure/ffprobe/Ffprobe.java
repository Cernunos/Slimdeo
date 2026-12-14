// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffprobe;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.TimeUnit;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;
import cernunos.slimdeo.application.inspection.VideoInfo;
import cernunos.slimdeo.application.inspection.VideoInfo.Details;
import cernunos.slimdeo.application.inspection.VideoInfo.Track;
import cernunos.slimdeo.application.inspection.VideoInspectionException;
import cernunos.slimdeo.application.inspection.VideoInspectionException.Reason;
import cernunos.slimdeo.application.inspection.VideoInspector;
import cernunos.slimdeo.infrastructure.ffmpeg.MediaExecutables;
import cernunos.slimdeo.infrastructure.files.WindowsCloudFiles;

/** Lit les caractéristiques d'une vidéo locale en utilisant ffprobe. */
public final class Ffprobe implements VideoInspector {
    private static final int TIMEOUT_SECONDS = 20;
    private static final int MAX_REPORT_BYTES = 64 * 1024;
    private static final String REPORT_FIELDS = "stream=codec_type,codec_name,codec_tag_string,width,height,pix_fmt,"
            + "profile,avg_frame_rate,field_order,color_primaries,color_transfer,color_space,color_range,"
            + "channels,sample_rate,bits_per_sample:stream_disposition=attached_pic:stream_side_data=side_data_type,rotation"
            + ":chapter=id:format=duration";

    @Override
    public VideoInfo inspect(Path input) throws IOException, InterruptedException {
        Path source = input.toAbsolutePath().normalize();
        var status = WindowsCloudFiles.status(source);
        if (status == WindowsCloudFiles.Status.DOWNLOAD_REQUIRED) {
            throw new VideoInspectionException(Reason.SOURCE_DOWNLOAD_REQUIRED);
        }
        if (!Files.isRegularFile(source) && status != WindowsCloudFiles.Status.LOCAL_CLOUD_FILE) {
            throw new VideoInspectionException(Reason.INPUT_UNAVAILABLE);
        }
        long fileSize = Files.size(source);
        Path report = Files.createTempFile("slimdeo-", ".xml");
        try {
            Process process = startProbe(source, report);
            try {
                process.getOutputStream().close();
                if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    throw new VideoInspectionException(Reason.PROBE_TIMEOUT);
                }
                if (process.exitValue() != 0) {
                    throw new VideoInspectionException(Reason.PROBE_REJECTED_INPUT, readDiagnostic(report));
                }
                try (InputStream output = Files.newInputStream(report)) {
                    byte[] data = output.readNBytes(MAX_REPORT_BYTES + 1);
                    if (data.length > MAX_REPORT_BYTES) {
                        throw new VideoInspectionException(Reason.REPORT_TOO_LARGE);
                    }
                    return parseReport(new ByteArrayInputStream(data), fileSize);
                }
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly();
                    process.waitFor(2, TimeUnit.SECONDS);
                }
            }
        } finally {
            Files.deleteIfExists(report);
        }
    }

    private static Process startProbe(Path source, Path report) throws IOException {
        Path ffprobe = MediaExecutables.installed().ffprobe()
                .orElseThrow(() -> new VideoInspectionException(Reason.PROBE_UNAVAILABLE));
        List<String> command = List.of(
                ffprobe.toString(), "-v", "error", "-protocol_whitelist", "file",
                "-show_entries", REPORT_FIELDS,
                "-of", "xml", "-i", source.toString());
        try {
            return new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(report.toFile())
                    .start();
        } catch (IOException error) {
            throw new VideoInspectionException(Reason.PROBE_UNAVAILABLE, error);
        }
    }

    private static String readDiagnostic(Path report) throws IOException {
        try (InputStream error = Files.newInputStream(report)) {
            return new String(error.readNBytes(512), StandardCharsets.UTF_8).strip();
        }
    }

    static VideoInfo parseReport(InputStream report, long fileSize) throws IOException {
        try {
            var factory = DocumentBuilderFactory.newDefaultInstance();
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            var document = builder.parse(report);
            if (!"ffprobe".equals(document.getDocumentElement().getTagName())) {
                throw new VideoInspectionException(Reason.INVALID_REPORT);
            }

            var streams = document.getElementsByTagName("stream");
            var tracks = new ArrayList<Track>();
            Element video = null;
            for (int index = 0; index < streams.getLength(); index++) {
                Element stream = (Element) streams.item(index);
                Track track = track(stream);
                tracks.add(track);
                if (video == null && "video".equals(track.type()) && !attachedPicture(stream)) {
                    video = stream;
                }
            }
            if (video == null) {
                throw new VideoInspectionException(Reason.NO_VIDEO_STREAM);
            }

            String codec = video.getAttribute("codec_name");
            int width = Integer.parseInt(video.getAttribute("width"));
            int height = Integer.parseInt(video.getAttribute("height"));
            if (codec.isBlank() || width <= 0 || height <= 0) {
                throw new VideoInspectionException(Reason.INVALID_VIDEO_PROPERTIES);
            }
            Element format = (Element) document.getElementsByTagName("format").item(0);
            int chapters = document.getElementsByTagName("chapter").getLength();
            var sideData = sideData(video);
            var details = new Details(video.getAttribute("profile"), frameRate(video.getAttribute("avg_frame_rate")),
                    video.getAttribute("field_order"), video.getAttribute("color_primaries"),
                    video.getAttribute("color_transfer"), video.getAttribute("color_space"),
                    video.getAttribute("color_range"), sideData.types(), sideData.rotation(), tracks, chapters);
            return new VideoInfo(codec, width, height, video.getAttribute("pix_fmt"), duration(format), fileSize,
                    Optional.of(details));
        } catch (ParserConfigurationException | SAXException | ArithmeticException | NumberFormatException error) {
            throw new VideoInspectionException(Reason.INVALID_REPORT, error);
        }
    }

    private static Track track(Element stream) {
        return new Track(stream.getAttribute("codec_type"), stream.getAttribute("codec_name"),
                stream.getAttribute("codec_tag_string"), positiveInt(stream, "channels"),
                positiveInt(stream, "sample_rate"), positiveInt(stream, "bits_per_sample"));
    }

    private static OptionalInt positiveInt(Element stream, String attribute) {
        String value = stream.getAttribute(attribute);
        return value.matches("[1-9][0-9]*") ? OptionalInt.of(Integer.parseInt(value)) : OptionalInt.empty();
    }

    private static boolean attachedPicture(Element stream) {
        Element disposition = (Element) stream.getElementsByTagName("disposition").item(0);
        return disposition != null && "1".equals(disposition.getAttribute("attached_pic"));
    }

    private static VideoSideData sideData(Element stream) {
        var types = new ArrayList<String>();
        OptionalInt rotation = OptionalInt.empty();
        var values = stream.getElementsByTagName("side_data");
        for (int index = 0; index < values.getLength(); index++) {
            var item = (Element) values.item(index);
            String type = item.getAttribute("type");
            if (type.isBlank()) {
                type = sideDataValue(item, "side_data_type");
            }
            if (!type.isBlank()) {
                types.add(type);
            }
            if ("Display Matrix".equals(type) && rotation.isEmpty()) {
                rotation = rotation(sideDataValue(item, "rotation"));
            }
        }
        return new VideoSideData(types, rotation);
    }

    private static String sideDataValue(Element item, String key) {
        if (item.hasAttribute(key)) {
            return item.getAttribute(key);
        }
        var data = item.getElementsByTagName("side_datum");
        for (int index = 0; index < data.getLength(); index++) {
            var entry = (Element) data.item(index);
            if (key.equals(entry.getAttribute("key"))) {
                return entry.getAttribute("value");
            }
        }
        return "";
    }

    private static OptionalInt rotation(String value) {
        try {
            return OptionalInt.of(Integer.parseInt(value));
        } catch (NumberFormatException unavailable) {
            return OptionalInt.empty();
        }
    }

    private record VideoSideData(List<String> types, OptionalInt rotation) { }

    private static Optional<BigDecimal> frameRate(String value) {
        if (!value.matches("[1-9][0-9]*/[1-9][0-9]*")) {
            return Optional.empty();
        }
        String[] parts = value.split("/");
        return Optional.of(new BigDecimal(parts[0]).divide(new BigDecimal(parts[1]), MathContext.DECIMAL128));
    }

    private static Optional<Duration> duration(Element format) {
        if (format == null) {
            return Optional.empty();
        }
        String seconds = format.getAttribute("duration");
        if (seconds.isBlank() || seconds.equals("N/A")) {
            return Optional.empty();
        }
        long microseconds = new BigDecimal(seconds).movePointRight(6).longValueExact();
        return Optional.of(Duration.of(microseconds, ChronoUnit.MICROS));
    }
}
