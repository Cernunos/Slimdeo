// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Tx3gPlainTextTest {
    @Test
    void acceptsUtf8AndPreservesTheExactLineBreaks() throws IOException {
        assertEquals("", Tx3gTextMetadata.decodePlainSample(new byte[]{0, 0}));
        String text = "École, 漢字 et 🎬.\nDeuxième ligne";
        assertEquals(text, Tx3gTextMetadata.decodePlainSample(sample(text)));
    }

    @Test
    void refusesInvalidUtf8AndTrailingModifiers() {
        assertThrows(IOException.class, () -> Tx3gTextMetadata.decodePlainSample(new byte[]{0, 1, (byte) 0xf0}));
        assertThrows(UnsupportedSourceException.class,
                () -> Tx3gTextMetadata.decodePlainSample(new byte[]{0, 2, 'x'}));
        assertThrows(UnsupportedSourceException.class,
                () -> Tx3gTextMetadata.decodePlainSample(new byte[]{0, 1, 'x', 0}));
    }

    @ParameterizedTest
    @ValueSource(strings = {"<i>Texte</i>", "A &amp; B", "{\\an8}Texte", "Texte\\Nautre ligne",
            "Texte\n\nAutre ligne", "Texte\n", " Texte", "Texte\r\nAutre ligne", "\ufeffTexte"})
    void refusesTextThatTheSubRipDemuxerOrPlayerCouldInterpretDifferently(String text) {
        assertThrows(UnsupportedSourceException.class, () -> Tx3gTextMetadata.decodePlainSample(sample(text)));
    }

    @Test
    void writesCuesRelativeToTheContainerStart(@TempDir Path directory) throws Exception {
        var cue = new Tx3gTextMetadata.Cue(new BigDecimal("0.218"), new BigDecimal("0.405"), "École.\n漢字.");
        var track = new Tx3gTextMetadata.Track("fra", "default+forced", List.of(cue));
        BigDecimal start = new BigDecimal("0.125");
        track.requireWithin(start, Duration.ofSeconds(2));
        track.requireSubRipTimebase(start);
        Path subtitles = directory.resolve("texte.srt");
        track.writeSubRip(subtitles, start);
        assertEquals("1\n00:00:00,093 --> 00:00:00,498\nÉcole.\n漢字.\n\n", Files.readString(subtitles));
    }

    @Test
    void refusesEventsOutsideTheVideoOrMillisecondClock() {
        var cue = new Tx3gTextMetadata.Cue(new BigDecimal("0.2505"), new BigDecimal("0.750"), "Texte");
        var track = new Tx3gTextMetadata.Track("fra", "default", List.of(cue));
        assertThrows(UnsupportedSourceException.class, () -> track.requireSubRipTimebase(BigDecimal.ZERO));
        assertThrows(UnsupportedSourceException.class,
                () -> track.requireWithin(new BigDecimal("0.251"), Duration.ofSeconds(2)));
        assertThrows(UnsupportedSourceException.class, () -> track.requireWithin(BigDecimal.ZERO, Duration.ofSeconds(1)));
    }

    private static byte[] sample(String text) {
        byte[] content = text.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(Short.BYTES + content.length).putShort((short) content.length).put(content).array();
    }
}
