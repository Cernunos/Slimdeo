// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException.Reason;

/** Splits a verified ZIP into attachments below the demuxer's per-element size limit. */
final class CameraArchiveParts {
    static final String ZIP_NAME = "slimdeo-camera-data.zip";
    static final String ZIP_TYPE = "application/zip";
    private static final String PART_TYPE = "application/octet-stream";
    private static final Pattern PART_NAME = Pattern.compile(Pattern.quote(ZIP_NAME) + "\\.part-[0-9]{3}");
    private static final long PART_BYTES = 64L * 1024 * 1024;
    private static final long ARCHIVE_BYTES = 24 * PART_BYTES;

    private CameraArchiveParts() { }

    record Signature(String name, String mimeType, String hash) { }

    record Part(Path path, String name, String mimeType) { }

    private record Piece(String name, String mimeType, long length) { }

    static boolean known(String name, String mimeType) {
        return (ZIP_NAME.equals(name) && ZIP_TYPE.equals(mimeType))
                || (PART_TYPE.equals(mimeType) && PART_NAME.matcher(name).matches());
    }

    static List<Part> materialize(Path archive) throws IOException, InterruptedException {
        return materialize(archive, PART_BYTES);
    }

    static List<Part> materialize(Path archive, long partBytes) throws IOException, InterruptedException {
        var pieces = pieces(Files.size(archive), partBytes);
        if (pieces.size() == 1) {
            return List.of(new Part(archive, ZIP_NAME, ZIP_TYPE));
        }
        var parts = new ArrayList<Part>();
        try (var input = Files.newInputStream(archive)) {
            for (Piece piece : pieces) {
                Path path = Files.createTempFile(archive.getParent(), "camera-part-", ".bin");
                parts.add(new Part(path, piece.name(), piece.mimeType()));
                try (var output = Files.newOutputStream(path)) {
                    transfer(input, output, piece.length());
                }
            }
        }
        Files.delete(archive);
        return List.copyOf(parts);
    }

    static List<Signature> signatures(Path archive) throws IOException, InterruptedException {
        return signatures(archive, PART_BYTES);
    }

    static List<Signature> signatures(Path archive, long partBytes) throws IOException, InterruptedException {
        var result = new ArrayList<Signature>();
        try (var input = Files.newInputStream(archive)) {
            for (Piece piece : pieces(Files.size(archive), partBytes)) {
                var digest = sha256();
                try (var output = new DigestOutputStream(OutputStream.nullOutputStream(), digest)) {
                    transfer(input, output, piece.length());
                }
                result.add(new Signature(piece.name(), piece.mimeType(), "SHA256:" + HexFormat.of().formatHex(digest.digest())));
            }
        }
        return List.copyOf(result);
    }

    private static List<Piece> pieces(long bytes, long partBytes) throws UnsupportedSourceException {
        if (bytes <= 0 || bytes > ARCHIVE_BYTES) {
            throw new UnsupportedSourceException(Reason.CAMERA_METADATA_TRACK,
                    "The compressed camera metadata exceeds the supported total size for Matroska attachments.");
        }
        if (bytes <= partBytes) {
            return List.of(new Piece(ZIP_NAME, ZIP_TYPE, bytes));
        }
        var result = new ArrayList<Piece>();
        for (long remaining = bytes; remaining > 0; remaining -= partBytes) {
            String name = String.format(Locale.ROOT, "%s.part-%03d", ZIP_NAME, result.size() + 1);
            result.add(new Piece(name, PART_TYPE, Math.min(remaining, partBytes)));
        }
        return result;
    }

    private static void transfer(InputStream input, OutputStream output, long remaining)
            throws IOException, InterruptedException {
        byte[] buffer = new byte[64 * 1024];
        while (remaining > 0) {
            if (Thread.interrupted()) {
                throw new InterruptedException("Camera metadata preparation cancelled");
            }
            int length = input.read(buffer, 0, (int) Math.min(remaining, buffer.length));
            if (length < 0) {
                throw new EOFException("The camera archive was truncated");
            }
            output.write(buffer, 0, length);
            remaining -= length;
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is required by Java", unavailable);
        }
    }
}
