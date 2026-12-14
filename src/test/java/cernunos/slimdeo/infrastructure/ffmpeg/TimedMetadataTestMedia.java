// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipFile;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.infrastructure.files.LocalConversionWorkspace;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

final class TimedMetadataTestMedia {
    private static final Duration TIMEOUT = Duration.ofMinutes(2);

    private final Path directory;

    TimedMetadataTestMedia(Path directory) {
        this.directory = directory;
    }

    Path source(String resource, String name) throws IOException {
        Path output = directory.resolve(name);
        try (var fixture = getClass().getResourceAsStream("/media/" + resource)) {
            assertNotNull(fixture);
            var decoded = Base64.getMimeDecoder().wrap(fixture);
            try (var input = resource.endsWith(".gz.b64") ? new GZIPInputStream(decoded) : decoded) {
                Files.copy(input, output, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        return output;
    }

    ConvertAv1 converter() {
        return new ConvertAv1(new FfmpegAv1Encoder(), new FfmpegAv1Verifier(),
                new LocalConversionWorkspace(Optional.of(directory.resolve("state"))), new FfmpegToolsProbe());
    }

    void assertArchive(Path source, ZipFile archive, String movieEntry) throws IOException, InterruptedException {
        byte[] original = Files.readAllBytes(source);
        int header = indexOf(original, "moov", 0) - 4;
        int size = ByteBuffer.wrap(original).getInt(header);
        assertArrayEquals(Arrays.copyOfRange(original, header, header + size), read(archive, movieEntry));
        assertArrayEquals(packetReport(source, false), read(archive, "data-tracks.xml"));
        assertArrayEquals(packetReport(source, true), read(archive, "data-tracks-unedited.xml"));
    }

    ZipFile readArchive(Path candidate) throws IOException, InterruptedException {
        Path zip = directory.resolve(candidate.getFileName() + ".zip");
        ffmpeg("-dump_attachment:t:0", zip.toString(), "-i", candidate.toString(), "-map", "0:v:0", "-c:v", "copy", "-frames:v", "0",
                "-f", "null", "-");
        return new ZipFile(zip.toFile());
    }

    static byte[] read(ZipFile zip, String name) throws IOException {
        var entry = zip.getEntry(name);
        assertNotNull(entry, name);
        try (var input = zip.getInputStream(entry)) {
            return input.readAllBytes();
        }
    }

    byte[] packetReport(Path source, boolean unedited) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("ffprobe", "-v", "error", "-show_optional_fields", "always",
                "-select_streams", "d", "-show_streams", "-show_packets", "-show_data_hash", "SHA256", "-of", "xml"));
        command.addAll(unedited ? List.of("-ignore_editlist", "1") : List.of("-show_data"));
        command.addAll(List.of("-i", source.toString()));
        return MediaCommands.run(directory, command, TIMEOUT).getBytes(StandardCharsets.UTF_8);
    }

    String audioHash(Path media, String... options) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("-i", media.toString(), "-map", "0:a:0"));
        command.addAll(List.of(options));
        command.addAll(List.of("-c:a", "pcm_s24le", "-f", "hash", "-hash", "sha256", "-"));
        return ffmpeg(command.toArray(String[]::new));
    }

    String ffmpeg(String... arguments) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("ffmpeg", "-hide_banner", "-nostdin", "-v", "error", "-n"));
        command.addAll(List.of(arguments));
        return MediaCommands.run(directory, command, TIMEOUT);
    }

    static byte[] sha256(Path path) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
    }

    static int indexOf(byte[] contents, String token, int start) {
        byte[] pattern = token.getBytes(StandardCharsets.US_ASCII);
        for (int offset = start; offset <= contents.length - pattern.length; offset++) {
            if (Arrays.equals(contents, offset, offset + pattern.length, pattern, 0, pattern.length)) {
                return offset;
            }
        }
        throw new AssertionError("Fixture atom missing: " + token);
    }
}
