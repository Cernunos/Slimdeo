// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException.Reason;
import io.github.cernunos.slimdeo.application.VideoTreatment;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;

/** Holds the private table shared by reference rendering and candidate encoding in one workspace. */
final class FfmpegLut {
    static final String OUTPUT_RANGE = "tv";
    static final String OUTPUT_MATRIX = "bt709";
    static final String OUTPUT_TRANSFER = "bt709";
    static final String OUTPUT_PRIMARIES = "bt709";
    static final String DIGEST_TAG = "SLIMDEO_LUT_SHA256";

    private static final String PIXELS = "yuv422p10le";
    private static final String FILE_NAME = "slimdeo-render.cube";
    private static final Set<String> CHROMA_LOCATIONS = Set.of("left", "center", "topleft", "top");
    private static final String SCALE_FLAGS = "bicubic+accurate_rnd+full_chroma_int";

    private final Path directory;
    private final String approvedDigest;

    private FfmpegLut(Path directory, String approvedDigest) {
        this.directory = directory;
        this.approvedDigest = approvedDigest;
    }

    static Optional<FfmpegLut> prepare(VideoTreatment treatment, Path workDirectory) throws IOException {
        if (treatment.lut().isEmpty()) {
            return Optional.empty();
        }
        var selected = treatment.lut().orElseThrow();
        byte[] source = readSelected(selected.path());
        if (!sha256(source).equals(selected.sha256())) {
            throw new UnsupportedSourceException(Reason.LUT_CHANGED, "The selected LUT differs from the approved file.");
        }
        byte[] privateTable = CubeLut.canonicalize(source);
        Path directory = workDirectory.toAbsolutePath().normalize();
        Path snapshot = directory.resolve(FILE_NAME);
        try {
            Files.write(snapshot, privateTable, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (FileAlreadyExistsException existing) {
            try (var file = Files.newInputStream(snapshot, LinkOption.NOFOLLOW_LINKS)) {
                if (!Arrays.equals(privateTable, file.readNBytes(privateTable.length + 1))) {
                    throw new UnsupportedSourceException(Reason.LUT_CHANGED, "The private LUT snapshot changed.");
                }
            }
        }
        return Optional.of(new FfmpegLut(directory, selected.sha256()));
    }

    private static byte[] readSelected(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new UnsupportedSourceException(Reason.LUT_UNAVAILABLE, "The selected LUT cannot be read.");
        }
        byte[] bytes;
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(VideoTreatment.MAX_LUT_BYTES + 1);
        } catch (IOException failure) {
            var unavailable = new UnsupportedSourceException(Reason.LUT_UNAVAILABLE, "The selected LUT cannot be read.");
            unavailable.initCause(failure);
            throw unavailable;
        }
        if (bytes.length > VideoTreatment.MAX_LUT_BYTES) {
            throw new UnsupportedSourceException(Reason.LUT_UNSUPPORTED, "The selected LUT is too large.");
        }
        return bytes;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("The Java runtime does not provide SHA-256", unavailable);
        }
    }

    static void requireInputProfile(Row video) throws UnsupportedSourceException {
        requireLayout(video.field("pix_fmt"), video.field("color_range"), video.field("chroma_location"));
        if (!"bt709".equals(video.field("color_space"))) {
            throw new UnsupportedSourceException(Reason.LUT_UNSUPPORTED, "This LUT path requires a declared BT.709 YUV matrix.");
        }
    }

    private static void requireLayout(String pixels, String range, String chromaLocation) throws UnsupportedSourceException {
        if (!PIXELS.equals(pixels) || !("tv".equals(range) || "pc".equals(range))
                || !CHROMA_LOCATIONS.contains(chromaLocation)) {
            throw new UnsupportedSourceException(Reason.LUT_UNSUPPORTED,
                    "LUT rendering requires 4:2:2 10-bit YUV with a declared range and a supported chroma location.");
        }
    }

    /** The process directory is significant because the filter uses a fixed local filename. */
    Path directory() {
        return directory;
    }

    String filter(FfmpegPictureFormat sourceFormat) throws UnsupportedSourceException {
        String range = sourceFormat.range();
        String chroma = sourceFormat.chromaLocation();
        requireLayout(sourceFormat.pixels(), range, chroma);
        // The LUT owns the log-to-display transform. The scales only convert the sample representation.
        return "scale=in_color_matrix=bt709:in_range=" + range + ":out_range=pc:in_chroma_loc=" + chroma
                + ":flags=" + SCALE_FLAGS + ",format=gbrpf32le,lut3d=file=" + FILE_NAME + ":interp=tetrahedral"
                + ",scale=out_color_matrix=bt709:in_range=pc:out_range=tv:out_chroma_loc=" + chroma
                + ":flags=" + SCALE_FLAGS + ",format=" + PIXELS
                + ",setparams=range=limited:color_primaries=bt709:color_trc=bt709:colorspace=bt709";
    }

    void addOutputOptions(List<String> command) {
        command.addAll(List.of("-colorspace", OUTPUT_MATRIX, "-color_trc", OUTPUT_TRANSFER,
                "-color_primaries", OUTPUT_PRIMARIES, "-metadata:s:v:0", DIGEST_TAG + "=" + approvedDigest));
    }
}
