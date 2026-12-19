// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffprobe;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import cernunos.slimdeo.application.batch.VideoContentProbe;
import cernunos.slimdeo.domain.media.LegacyVideoProfile;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegAv1Verifier;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegCameraTracks;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegPictureFormat;
import cernunos.slimdeo.infrastructure.ffmpeg.FfmpegTextSubtitles;
import cernunos.slimdeo.infrastructure.ffmpeg.MediaExecutables;
import cernunos.slimdeo.infrastructure.files.LocalPaths;
import cernunos.slimdeo.infrastructure.files.WindowsCloudFiles;
import cernunos.slimdeo.application.execution.WorkerWait;
import cernunos.slimdeo.application.execution.WorkerWait.Kind;

/** Probes a bounded sample without exposing the source path or other files to ffprobe. */
public final class FfprobeDiscovery implements VideoContentProbe {
    private static final int HEADER_BYTES = 24;
    private static final int MAX_SAMPLE_BYTES = 4 * 1024 * 1024;
    private static final int MAX_REPORT_BYTES = 16 * 1024;
    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final System.Logger LOG = System.getLogger(FfprobeDiscovery.class.getName());
    private static final byte[] ASF_HEADER = HexFormat.of().parseHex("3026b2758e66cf11a6d900aa0062ce6c");
    private static final byte[] EBML_HEADER = HexFormat.of().parseHex("1a45dfa3");
    private static final Set<String> MOV_BOXES = Set.of("ftyp", "moov", "mdat");
    private static final Set<String> MOV_PADDING = Set.of("free", "skip", "wide");
    private static final String DEMUXERS = "avi,asf,matroska,webm,mov,mp4,m4a,3gp,3g2,mj2";
    private static final String REPORT_FIELDS = "stream=codec_type,codec_name,codec_tag_string,width,height,field_order,pix_fmt,"
            + "color_range,color_space,color_transfer,color_primaries,nb_read_packets,profile,channels,sample_rate,channel_layout"
            + ":stream_disposition=attached_pic,timed_thumbnails,still_image"
            + ":chapter=id:format=format_name";

    // Keep at most one process alive even when one scan is cancelled while another starts.
    private final Semaphore permit = new Semaphore(1);

    @Override
    public Observation probe(Path source) throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        try {
            Path path = source.toAbsolutePath().normalize();
            var status = WindowsCloudFiles.status(path);
            if (status == WindowsCloudFiles.Status.DOWNLOAD_REQUIRED) {
                return new Observation(Result.SOURCE_DOWNLOAD_REQUIRED, false);
            }
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && status != WindowsCloudFiles.Status.LOCAL_CLOUD_FILE) {
                return new Observation(Result.UNREADABLE, false);
            }
            Path realPath = path.toRealPath();
            if (!LocalPaths.resolvesDirectly(path, realPath)) {
                return new Observation(Result.UNREADABLE, false);
            }
            try (var channel = WorkerWait.during(Kind.FILE_OPEN,
                    () -> Files.newByteChannel(realPath, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
                InputStream input = Channels.newInputStream(channel);
                byte[] header = WorkerWait.during(Kind.FILE_READ, () -> input.readNBytes(HEADER_BYTES));
                if (!recognizesHeader(header)) {
                    return new Observation(Result.UNRECOGNIZED, false);
                }
                return inspect(header, input, channel.size() > MAX_SAMPLE_BYTES);
            }
        } catch (IOException | SecurityException inaccessible) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            return new Observation(Result.UNREADABLE, false);
        }
    }

    private Observation inspect(byte[] header, InputStream input, boolean partial) throws InterruptedException {
        var executable = MediaExecutables.installed().ffprobe();
        if (executable.isEmpty()) {
            return new Observation(Result.UNAVAILABLE, false);
        }
        permit.acquire();
        Path sample = null;
        Process process = null;
        try {
            long deadline = System.nanoTime() + TIMEOUT.toNanos();
            sample = Files.createTempFile("slimdeo-discovery-", ".sample");
            // ffprobe can seek back to the video packets after finding a trailing MP4 index.
            try (var output = Files.newOutputStream(sample)) {
                writeSample(header, input, output, deadline);
            }
            try {
                checkBudget(deadline);
                process = new ProcessBuilder(command(executable.orElseThrow()))
                        .redirectInput(sample.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            } catch (IOException | SecurityException unavailable) {
                return new Observation(Result.UNAVAILABLE, false);
            }
            return new Observation(collect(process, partial, deadline), true);
        } catch (TimeoutException incomplete) {
            return new Observation(Result.INCONCLUSIVE, false);
        } catch (IOException | SecurityException unavailableSample) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            return new Observation(sample == null ? Result.UNAVAILABLE : Result.UNREADABLE, false);
        } finally {
            releaseWhenStopped(process, sample);
        }
    }

    private static List<String> command(Path ffprobe) {
        return List.of(ffprobe.toString(), "-v", "quiet", "-max_alloc", "67108864",
                "-protocol_whitelist", "fd", "-format_whitelist", DEMUXERS,
                "-probesize", "1048576", "-analyzeduration", "1000000", "-max_probe_packets", "128", "-threads", "1",
                "-count_packets", "-read_intervals", "%+#64", "-show_entries", REPORT_FIELDS,
                "-of", "compact=p=1:nk=0", "-i", "fd:");
    }

    private static Result collect(Process process, boolean partial, long deadline)
            throws InterruptedException {
        var reportReader = new FutureTask<>(() -> {
            try (var output = process.getInputStream()) {
                return output.readNBytes(MAX_REPORT_BYTES + 1);
            }
        });
        Thread.ofVirtual().name("slimdeo-discovery-report").start(reportReader);
        try {
            byte[] report = reportReader.get(remaining(deadline), TimeUnit.NANOSECONDS);
            if (report.length > MAX_REPORT_BYTES || !WorkerWait.during(Kind.NATIVE_PROCESS,
                    () -> process.waitFor(remaining(deadline), TimeUnit.NANOSECONDS))) {
                return Result.INCONCLUSIVE;
            }
            if (process.exitValue() != 0) {
                return partial ? Result.INCONCLUSIVE : Result.UNREADABLE;
            }
            return classify(new String(report, StandardCharsets.UTF_8));
        } catch (TimeoutException incomplete) {
            return Result.INCONCLUSIVE;
        } catch (ExecutionException unavailableReport) {
            return Result.UNREADABLE;
        } finally {
            reportReader.cancel(true);
        }
    }

    private static void writeSample(byte[] header, InputStream input, OutputStream output, long deadline)
            throws IOException, InterruptedException, TimeoutException {
        output.write(header);
        byte[] buffer = new byte[32 * 1024];
        int remaining = MAX_SAMPLE_BYTES - header.length;
        while (remaining > 0) {
            checkBudget(deadline);
            int requested = Math.min(buffer.length, remaining);
            int count = WorkerWait.during(Kind.FILE_READ, () -> input.read(buffer, 0, requested));
            if (count < 0) {
                return;
            }
            output.write(buffer, 0, count);
            remaining -= count;
        }
    }

    private static void checkBudget(long deadline) throws InterruptedException, TimeoutException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        if (remaining(deadline) == 0) {
            throw new TimeoutException();
        }
    }

    private void releaseWhenStopped(Process process, Path sample) {
        if (process == null || !process.isAlive()) {
            releaseSample(sample);
            return;
        }
        try {
            process.destroyForcibly();
        } finally {
            process.onExit().thenRun(() -> releaseSample(sample));
        }
    }

    private void releaseSample(Path sample) {
        try {
            if (sample != null) {
                Files.deleteIfExists(sample);
            }
        } catch (IOException | SecurityException unavailable) {
            LOG.log(System.Logger.Level.DEBUG, "Could not remove the discovery sample", unavailable);
        } finally {
            permit.release();
        }
    }

    private static long remaining(long deadline) {
        return Math.max(0, deadline - System.nanoTime());
    }

    static boolean recognizesHeader(byte[] header) {
        return beginsWith(header, ASF_HEADER) || beginsWith(header, EBML_HEADER)
                || ("RIFF".equals(fourCharacters(header, 0)) && "AVI ".equals(fourCharacters(header, 8)))
                || recognizesMovBox(header);
    }

    private static boolean beginsWith(byte[] bytes, byte[] prefix) {
        return bytes.length >= prefix.length && Arrays.equals(bytes, 0, prefix.length, prefix, 0, prefix.length);
    }

    private static boolean recognizesMovBox(byte[] header) {
        if (header.length < 8) {
            return false;
        }
        long length = Integer.toUnsignedLong(ByteBuffer.wrap(header).getInt());
        String box = fourCharacters(header, 4);
        if (MOV_BOXES.contains(box)) {
            return length == 0 || length == 1 || length >= 8;
        }
        return MOV_PADDING.contains(box) && length >= 8 && length <= header.length - 8
                && MOV_BOXES.contains(fourCharacters(header, (int) length + 4));
    }

    private static String fourCharacters(byte[] bytes, int offset) {
        return bytes.length - offset < 4 ? "" : new String(bytes, offset, 4, StandardCharsets.US_ASCII);
    }

    static Result classify(String report) {
        var streams = new ArrayList<Map<String, String>>();
        String format = "";
        boolean chapters = false;
        for (String line : report.split("\\R")) {
            if (line.startsWith("stream|")) {
                streams.add(fields(line));
            } else if (line.startsWith("format|")) {
                format = fields(line).getOrDefault("format_name", "");
            } else if (line.startsWith("chapter|")) {
                chapters = true;
            }
        }
        if (format.isBlank() || streams.isEmpty()) {
            return Result.UNREADABLE;
        }
        var videos = streams.stream().filter(FfprobeDiscovery::timedVideo).toList();
        if (videos.isEmpty()) {
            return Result.NOT_VIDEO;
        }
        var audioTracks = streams.stream().filter(stream -> "audio".equals(stream.get("codec_type"))).toList();
        if (!supportedLayout(streams, videos, audioTracks, format, chapters)) {
            return Result.UNQUALIFIED;
        }
        var video = videos.getFirst();
        if (!positive(video.get("nb_read_packets"))) {
            return Result.INCONCLUSIVE;
        }
        String codec = video.getOrDefault("codec_name", "");
        String pixels = video.getOrDefault("pix_fmt", "");
        String fieldOrder = video.getOrDefault("field_order", "unknown");
        if (codec.isBlank() || !positive(video.get("width")) || !positive(video.get("height"))
                || !("progressive".equals(fieldOrder) || "unknown".equals(fieldOrder))) {
            return Result.UNQUALIFIED;
        }
        if (pixels.isEmpty()) {
            return Result.INCONCLUSIVE;
        }
        if (!FfmpegPictureFormat.supportsPixelFormat(pixels)
                || !FfmpegAv1Verifier.supportsSourceTransfer(declaredTransfer(video))) {
            return Result.UNQUALIFIED;
        }
        var legacyProfile = LegacyVideoProfile.forContainer(format);
        if (legacyProfile.isEmpty()) {
            return Result.VIDEO;
        }
        var audioCodec = audioTracks.stream().map(audio -> audio.getOrDefault("codec_name", "")).findFirst();
        boolean qualified = streams.size() == audioTracks.size() + 1
                && legacyProfile.orElseThrow().matches(codec, pixels, audioCodec);
        return qualified ? Result.VIDEO : Result.UNQUALIFIED;
    }

    private static Map<String, String> fields(String line) {
        var values = new HashMap<String, String>();
        for (String field : line.split("\\|")) {
            int equals = field.indexOf('=');
            if (equals > 0) {
                values.put(field.substring(0, equals), field.substring(equals + 1));
            }
        }
        return values;
    }

    private static boolean timedVideo(Map<String, String> stream) {
        return "video".equals(stream.get("codec_type")) && !"1".equals(stream.get("disposition:attached_pic"))
                && !"1".equals(stream.get("disposition:timed_thumbnails"))
                && !"1".equals(stream.get("disposition:still_image"));
    }

    private static boolean supportedTrack(Map<String, String> stream) {
        String type = stream.getOrDefault("codec_type", "");
        return timedVideo(stream) || "audio".equals(type)
                || FfmpegTextSubtitles.isTx3g(stream)
                || FfmpegCameraTracks.supportsSourceDataTrack(type, stream.getOrDefault("codec_tag_string", ""));
    }

    private static boolean supportedLayout(List<Map<String, String>> streams, List<Map<String, String>> videos,
                                           List<Map<String, String>> audio, String format, boolean chapters) {
        if (videos.size() != 1 || audio.size() > 1 || chapters || !streams.stream().allMatch(FfprobeDiscovery::supportedTrack)) {
            return false;
        }
        var tags = streams.stream().filter(stream -> "data".equals(stream.get("codec_type")))
                .map(stream -> stream.getOrDefault("codec_tag_string", "")).toList();
        var subtitles = streams.stream().filter(FfmpegTextSubtitles::isTx3g).toList();
        var firstAudio = audio.isEmpty() ? Map.<String, String>of() : audio.getFirst();
        var video = videos.getFirst();
        if (!subtitles.isEmpty()) {
            return subtitles.size() == 1 && tags.isEmpty() && format.contains("mp4")
                    && FfmpegTextSubtitles.supportsSourceProfile(video, firstAudio);
        }
        return FfmpegCameraTracks.supportsSourceCameraProfile(video, firstAudio, tags);
    }

    private static String declaredTransfer(Map<String, String> video) {
        return switch (video.getOrDefault("color_transfer", "")) {
            case "N/A", "unknown", "unspecified" -> "";
            case String transfer -> transfer;
        };
    }

    private static boolean positive(String value) {
        return value != null && value.matches("[1-9][0-9]*");
    }
}
