// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** Reads ffprobe XML one frame or packet at a time, independently of video length. */
final class ProbeRows implements AutoCloseable {
    private static final int CAMERA_PACKET_XML_LIMIT = 1024 * 1024;
    record Row(String name, Map<String, String> fields, Map<String, String> disposition, Map<String, String> tags,
               List<Map<String, String>> sideData) {
        String field(String key) {
            return switch (fields.getOrDefault(key, "")) {
                case "N/A", "unknown", "unspecified" -> "";
                case String value -> value;
            };
        }

        long number(String key) throws IOException {
            try {
                return Long.parseLong(field(key));
            } catch (NumberFormatException failure) {
                throw new IOException("ffprobe did not report a valid " + key, failure);
            }
        }

        long duration() throws IOException {
            return number(field("duration").isEmpty() ? "pkt_duration" : "duration");
        }
    }

    private final Reader input;
    private final XMLStreamReader xml;
    private final Set<String> names;

    ProbeRows(Path file, String... names) throws IOException {
        this(Files.newBufferedReader(file), Set.of(names), 0);
    }

    ProbeRows(String report, String... names) throws IOException {
        this(new StringReader(report), Set.of(names), 0);
    }

    static ProbeRows cameraPacketReport(Path file) throws IOException {
        int reportBytes = Math.toIntExact(Math.min(Files.size(file), Integer.MAX_VALUE));
        return new ProbeRows(Files.newBufferedReader(file), Set.of("stream", "packet"), reportBytes);
    }

    private ProbeRows(Reader input, Set<String> names, int trustedCameraReportBytes) throws IOException {
        this.input = input;
        this.names = names;
        try {
            var factory = XMLInputFactory.newDefaultFactory();
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            if (trustedCameraReportBytes > 0) {
                // FFprobe puts the hex and escaped ASCII dump of each camera packet into one attribute.
                factory.setProperty("jdk.xml.maxGeneralEntitySizeLimit", Integer.toString(CAMERA_PACKET_XML_LIMIT));
                factory.setProperty("jdk.xml.totalEntitySizeLimit", Integer.toString(trustedCameraReportBytes));
            }
            xml = factory.createXMLStreamReader(input);
        } catch (XMLStreamException invalidReport) {
            var failure = new IOException("Invalid ffprobe report", invalidReport);
            try {
                input.close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    Row next() throws IOException, InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Media verification cancelled");
        }
        try {
            while (xml.hasNext()) {
                if (xml.next() == XMLStreamReader.START_ELEMENT && names.contains(xml.getLocalName())) {
                    return readRow();
                }
            }
            return null;
        } catch (XMLStreamException invalidReport) {
            throw new IOException("Invalid ffprobe report", invalidReport);
        }
    }

    private Row readRow() throws XMLStreamException {
        String name = xml.getLocalName();
        var fields = attributes();
        Map<String, String> disposition = Map.of();
        Map<String, String> tags = Map.of();
        var sideData = new ArrayList<Map<String, String>>();
        while (xml.hasNext()) {
            switch (xml.next()) {
                case XMLStreamReader.START_ELEMENT -> {
                    switch (xml.getLocalName()) {
                        case "disposition" -> disposition = attributes();
                        case "side_data" -> sideData.add(readSideData());
                        case "tag" -> {
                            if (tags.isEmpty()) {
                                tags = new HashMap<>();
                            }
                            tags.put(xml.getAttributeValue(null, "key"), xml.getAttributeValue(null, "value"));
                        }
                        default -> { }
                    }
                }
                case XMLStreamReader.END_ELEMENT -> {
                    if (name.equals(xml.getLocalName())) {
                        return new Row(name, fields, disposition, Map.copyOf(tags), sideData);
                    }
                }
                default -> { }
            }
        }
        throw new XMLStreamException("Missing end of " + name);
    }

    private Map<String, String> readSideData() throws XMLStreamException {
        // New FFmpeg builds write nested side_datum elements; older ones use attributes.
        var fields = attributes();
        String type = fields.remove("type");
        if (type != null) {
            fields.putIfAbsent("side_data_type", type);
        }
        while (xml.hasNext()) {
            int event = xml.next();
            if (event == XMLStreamReader.START_ELEMENT && "side_datum".equals(xml.getLocalName())) {
                fields.put(xml.getAttributeValue(null, "key"), xml.getAttributeValue(null, "value"));
            } else if (event == XMLStreamReader.END_ELEMENT && "side_data".equals(xml.getLocalName())) {
                return fields;
            }
        }
        throw new XMLStreamException("Missing end of side_data");
    }

    private Map<String, String> attributes() {
        var fields = new HashMap<String, String>();
        for (int index = 0; index < xml.getAttributeCount(); index++) {
            fields.put(xml.getAttributeLocalName(index), xml.getAttributeValue(index));
        }
        return fields;
    }

    @Override
    public void close() throws IOException {
        try (input) {
            xml.close();
        } catch (XMLStreamException closeFailure) {
            throw new IOException("Could not close the ffprobe report", closeFailure);
        }
    }
}
