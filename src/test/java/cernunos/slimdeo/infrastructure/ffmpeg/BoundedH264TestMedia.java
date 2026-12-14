// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import cernunos.slimdeo.infrastructure.ffmpeg.IsoMediaBoxes.Box;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reproducible small-raster fixtures long enough to reach the bounded analysis path. */
record BoundedH264TestMedia(Path directory) {
    static final int SECONDS = 124;
    static final int FRAME_RATE = 15;
    private static final Duration TOOL_TIMEOUT = Duration.ofSeconds(30);

    Path video(String name, int gop) throws IOException, InterruptedException {
        Path output = directory.resolve(name);
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-f", "lavfi", "-i", "testsrc2=size=128x72:rate=" + FRAME_RATE,
                "-t", Integer.toString(SECONDS), "-vf", "setsar=1",
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "10",
                "-threads", "1", "-g", Integer.toString(gop), "-sc_threshold", "0", "-bf", "0",
                "-pix_fmt", "yuv420p", "-color_range", "tv", "-colorspace", "bt709", "-color_trc", "bt709",
                "-color_primaries", "bt709", "-chroma_sample_location", "left", "-an", "-movflags", "+faststart",
                "-use_editlist", "0", output.toString()), TOOL_TIMEOUT);
        return output;
    }

    Path withAudio(Path video, String name, boolean additionalTrack) throws IOException, InterruptedException {
        Path adts = directory.resolve("audio.aac");
        MediaCommands.run(directory, List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000", "-t", "123.8", "-ac", "2",
                "-c:a", "aac", "-profile:a", "aac_low", "-f", "adts", adts.toString()), TOOL_TIMEOUT);
        Path output = directory.resolve(name);
        var streams = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-nostdin", "-n",
                "-i", video.toString(), "-i", adts.toString(), "-map", "0:v:0", "-map", "1:a:0"));
        if (additionalTrack) {
            streams.addAll(List.of("-map", "1:a:0"));
        }
        streams.addAll(List.of("-c", "copy", "-movflags", "+faststart", "-use_editlist", "0", output.toString()));
        MediaCommands.run(directory, streams, TOOL_TIMEOUT);
        return output;
    }

    void damageKeyframeOutsideExcerpts(Path source) throws IOException, InterruptedException {
        var report = MediaCommands.run(directory, FfmpegTrackLayout.probe(source,
                "-select_streams", "v:0", "-read_intervals", "22%+#1",
                "-show_entries", "packet=pts_time,pos,size,flags"), TOOL_TIMEOUT);
        try (var rows = new ProbeRows(report, "packet"); var file = new RandomAccessFile(source.toFile(), "rw")) {
            var packet = rows.next();
            assertNotNull(packet);
            // The one-second GOP fixture has three sample windows at 0, 60.5 and 121 seconds.
            assertEquals(0, new BigDecimal(packet.field("pts_time")).compareTo(BigDecimal.valueOf(22)));
            assertTrue(packet.field("flags").startsWith("K"));
            long position = packet.number("pos");
            long size = packet.number("size");
            assertTrue(position >= 0 && size > Integer.BYTES && position + size <= file.length());
            file.seek(position);
            // x264 writes four-byte AVCC NAL lengths. Preserve the sample size and the index.
            file.writeInt(Integer.MAX_VALUE);
        }
    }

    void shortenDeclaredDurationOnly(Path source) throws IOException {
        try (var file = new RandomAccessFile(source.toFile(), "rw")) {
            var movie = box(file, 0, file.length(), "moov");
            var track = box(file, movie.payload(), movie.end(), "trak");
            var media = box(file, track.payload(), track.end(), "mdia");
            shortenVersionZeroDuration(file, box(file, movie.payload(), movie.end(), "mvhd"), 16);
            shortenVersionZeroDuration(file, box(file, track.payload(), track.end(), "tkhd"), 20);
            shortenVersionZeroDuration(file, box(file, media.payload(), media.end(), "mdhd"), 16);
        }
    }

    void changeMinorBrandVersion(Path source) throws IOException {
        try (var file = new RandomAccessFile(source.toFile(), "rw")) {
            var type = box(file, 0, file.length(), "ftyp");
            long minorVersion = type.payload() + Integer.BYTES;
            file.seek(minorVersion);
            int previous = file.readInt();
            file.seek(minorVersion);
            file.writeInt(previous ^ 1);
        }
    }

    private static void shortenVersionZeroDuration(RandomAccessFile file, Box header, int durationOffset) throws IOException {
        file.seek(header.payload());
        assertEquals(0, file.readUnsignedByte(), "The fixture uses version-zero metadata");
        long offset = header.payload() + durationOffset;
        file.seek(offset);
        long duration = Integer.toUnsignedLong(file.readInt());
        file.seek(offset);
        // Keep the advertised duration above the long-video minimum. Leave the sample timing intact.
        file.writeInt(Math.toIntExact(duration * 99 / 100));
    }

    private static Box box(RandomAccessFile file, long start, long end, String kind) throws IOException {
        for (long offset = start; offset < end; ) {
            Box current = IsoMediaBoxes.header(file, offset, end);
            if (current.type() == IsoMediaBoxes.type(kind)) {
                return current;
            }
            offset = current.end();
        }
        throw new IOException("Missing " + kind + " in synthetic MP4");
    }
}
