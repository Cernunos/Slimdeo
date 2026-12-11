// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException.Reason;

/** Preserves Sony's self-contained non-real-time MP4 metadata, including binary LUTs, byte for byte. */
final class SonyNonRealtimeMetadata {
    static final String ARCHIVE_ENTRY = "source-nrtm.mp4box";
    // Four-byte ISO BMFF box types and Sony's non-real-time metadata handler.
    private static final int META = 0x6d657461;
    private static final int HANDLER = 0x68646c72;
    private static final int SONY_NRTM = 0x6e72746d;
    private static final int XML = 0x786d6c20;
    private static final long MAX_METADATA_BYTES = 16L * 1024 * 1024;
    private static final String NAMESPACE = "urn:schemas-professionalDisc:nonRealTimeMeta:";
    private static final Map<String, String> GAMMA_NAMES = Map.of("s-log3", "S-Log3", "s-log3-cine", "S-Log3");
    private static final Map<String, String> GAMUT_NAMES = Map.of("s-gamut3", "S-Gamut3", "s-gamut3-cine", "S-Gamut3.Cine");

    private final byte[] box;
    private final Map<String, String> captureTags;

    private SonyNonRealtimeMetadata(byte[] box, Map<String, String> captureTags) {
        this.box = box;
        this.captureTags = captureTags;
    }

    static Optional<SonyNonRealtimeMetadata> read(Path source) throws IOException {
        try (var file = new RandomAccessFile(source.toFile(), "r")) {
            long length = file.length();
            SonyNonRealtimeMetadata metadata = null;
            for (long offset = 0; offset < length; ) {
                Box top = header(file, offset, length);
                if (top.type() == META) {
                    var children = children(file, top);
                    if (children.sonyHandler()) {
                        if (metadata != null) {
                            throw incomplete("The source contains multiple Sony non-real-time metadata boxes.");
                        }
                        if (top.length() > MAX_METADATA_BYTES) {
                            throw incomplete("The Sony non-real-time metadata exceeds the attachment size limit.");
                        }
                        file.seek(offset);
                        byte[] bytes = new byte[Math.toIntExact(top.length())];
                        file.readFully(bytes);
                        metadata = new SonyNonRealtimeMetadata(bytes, captureTags(bytes, top, children.xml()));
                    }
                }
                offset = top.end();
            }
            return Optional.ofNullable(metadata);
        }
    }

    Map<String, String> captureTags() {
        return captureTags;
    }

    void addTo(ZipOutputStream zip) throws IOException {
        var entry = new ZipEntry(ARCHIVE_ENTRY);
        entry.setTime(0L);
        zip.putNextEntry(entry);
        zip.write(box);
        zip.closeEntry();
    }

    private static Children children(RandomAccessFile file, Box meta) throws IOException {
        if (meta.end() - meta.payload() < Integer.BYTES) {
            throw incomplete("The MP4 metadata header is incomplete.");
        }
        boolean sonyHandler = false;
        Box xml = null;
        boolean multipleXmlBoxes = false;
        for (long offset = meta.payload() + Integer.BYTES; offset < meta.end(); ) {
            Box child = header(file, offset, meta.end());
            if (child.type() == HANDLER && child.end() - child.payload() >= 3 * Integer.BYTES) {
                file.seek(child.payload() + 2 * Integer.BYTES);
                sonyHandler |= file.readInt() == SONY_NRTM;
            } else if (child.type() == XML) {
                multipleXmlBoxes |= xml != null;
                xml = child;
            }
            offset = child.end();
        }
        if (sonyHandler && multipleXmlBoxes) {
            throw incomplete("The source contains multiple Sony non-real-time XML metadata boxes.");
        }
        return new Children(sonyHandler, xml);
    }

    private static Box header(RandomAccessFile file, long offset, long end) throws IOException {
        if (end - offset < 8) {
            throw incomplete("An MP4 metadata box header is truncated.");
        }
        file.seek(offset);
        long length = Integer.toUnsignedLong(file.readInt());
        int type = file.readInt();
        int header = 8;
        if (length == 1) {
            if (end - offset < 16) {
                throw incomplete("An extended MP4 metadata box header is truncated.");
            }
            length = file.readLong();
            header = 16;
        } else if (length == 0) {
            length = end - offset;
        }
        if (length < header || length > end - offset) {
            throw incomplete("An MP4 metadata box exceeds its enclosing file or box.");
        }
        return new Box(type, offset, length, header);
    }

    private static Map<String, String> captureTags(byte[] bytes, Box meta, Box xml) throws IOException {
        if (xml == null) {
            return Map.of();
        }
        int start = Math.toIntExact(xml.payload() + Integer.BYTES - meta.offset());
        int end = Math.toIntExact(xml.end() - meta.offset());
        // Sony terminates this UTF-8 XML payload with a NUL. Keep it in the archived box.
        while (end > start && bytes[end - 1] == 0) {
            end--;
        }
        if (start >= end) {
            throw incomplete("The Sony non-real-time XML metadata is empty.");
        }
        var input = new ByteArrayInputStream(bytes, start, end - start);
        try {
            var factory = XMLInputFactory.newDefaultFactory();
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            XMLStreamReader elements = factory.createXMLStreamReader(input);
            try {
                return captureTags(elements);
            } finally {
                elements.close();
            }
        } catch (XMLStreamException invalidXml) {
            throw incomplete("The Sony non-real-time XML metadata is invalid.");
        }
    }

    private static Map<String, String> captureTags(XMLStreamReader elements) throws XMLStreamException, IOException {
        var tags = new HashMap<String, String>();
        int depth = 0;
        int cameraGroup = -1;
        while (elements.hasNext()) {
            switch (elements.next()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    depth++;
                    String name = elements.getLocalName();
                    String namespace = elements.getNamespaceURI();
                    if (depth == 1 && (!name.equals("NonRealTimeMeta") || namespace == null
                            || !namespace.startsWith(NAMESPACE))) {
                        return Map.of();
                    }
                    if (isCameraGroup(elements, name, namespace)) {
                        cameraGroup = depth;
                    } else if (cameraGroup > 0 && depth == cameraGroup + 1 && name.equals("Item")
                            && namespace != null && namespace.startsWith(NAMESPACE)) {
                        addCaptureTag(tags, elements);
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    if (depth == cameraGroup) {
                        cameraGroup = -1;
                    }
                    depth--;
                }
                case XMLStreamConstants.DTD -> throw incomplete("The Sony metadata contains an XML document type.");
                default -> { }
            }
        }
        return Map.copyOf(tags);
    }

    private static boolean isCameraGroup(XMLStreamReader elements, String name, String namespace) {
        return name.equals("Group") && namespace != null && namespace.startsWith(NAMESPACE)
                && "CameraUnitMetadataSet".equals(elements.getAttributeValue(null, "name"));
    }

    private static void addCaptureTag(Map<String, String> tags, XMLStreamReader elements)
            throws UnsupportedSourceException {
        String item = elements.getAttributeValue(null, "name");
        String rawValue = elements.getAttributeValue(null, "value");
        if (item == null || rawValue == null) {
            return;
        }
        String normalized = rawValue.strip().toLowerCase(Locale.ROOT);
        if ("CaptureGammaEquation".equals(item)) {
            putCaptureTag(tags, "capture_gamma_equation", GAMMA_NAMES.get(normalized));
        } else if ("CaptureColorPrimaries".equals(item)) {
            putCaptureTag(tags, "capture_color_primaries", GAMUT_NAMES.get(normalized));
        }
    }

    private static void putCaptureTag(Map<String, String> tags, String key, String value)
            throws UnsupportedSourceException {
        if (value != null) {
            String previous = tags.putIfAbsent(key, value);
            if (previous != null && !previous.equals(value)) {
                throw incomplete("The Sony metadata declares inconsistent capture colors.");
            }
        }
    }

    private static UnsupportedSourceException incomplete(String message) {
        return new UnsupportedSourceException(Reason.CAMERA_METADATA_TRACK, message);
    }

    private record Children(boolean sonyHandler, Box xml) {
    }

    private record Box(int type, long offset, long length, int header) {
        long payload() {
            return offset + header;
        }

        long end() {
            return offset + length;
        }
    }
}
