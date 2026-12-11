// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.ffmpeg;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException.Reason;
import io.github.cernunos.slimdeo.application.VideoTreatment;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.ProbeRows.Row;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FfmpegLutTest {
    static final String INVERT_RGB = """
            LUT_3D_SIZE 2
            1 1 1
            0 1 1
            1 0 1
            0 0 1
            1 1 0
            0 1 0
            1 0 0
            0 0 0
            """;

    @TempDir
    Path directory;

    @Test
    void preserveLeavesTheWorkspaceEmpty() throws Exception {
        assertTrue(FfmpegLut.prepare(VideoTreatment.PRESERVE, directory).isEmpty());
        try (var files = Files.list(directory)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void preparesTheSameTableUnderAFixedPrivateNameWithItsOriginalProvenance() throws Exception {
        Path selection = directory.resolve("L'été [Sony] #2026.cube");
        byte[] selected = ("\ufeffTITLE \"L'été Sony\"\n# External technical LUT\n"
                + "DOMAIN_MIN 0.000 0 0\nDOMAIN_MAX 1.0 1 1\nLUT_3D_INPUT_RANGE 0 1\n"
                + INVERT_RGB).replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);
        Files.write(selection, selected);
        Path workspace = Files.createDirectory(directory.resolve("travail privé"));
        VideoTreatment treatment = approved(selection, selected);

        var first = FfmpegLut.prepare(treatment, workspace).orElseThrow();
        var second = FfmpegLut.prepare(treatment, workspace).orElseThrow();

        assertEquals(workspace, first.directory());
        assertEquals(first.directory(), second.directory());
        assertEquals(INVERT_RGB, Files.readString(workspace.resolve("slimdeo-render.cube")));
        assertArrayEquals(selected, Files.readAllBytes(selection));
        var format = new FfmpegPictureFormat("yuv422p10le", "tv", "left", 320, 180);
        assertTrue(first.filter(format).contains("lut3d=file=slimdeo-render.cube"));
        var options = new ArrayList<String>();
        first.addOutputOptions(options);
        assertTrue(options.contains("SLIMDEO_LUT_SHA256=" + treatment.lut().orElseThrow().sha256()));
    }

    @Test
    void rejectsAnyChangeToTheApprovedSelectionOrItsPrivateCopy() throws Exception {
        Path selection = directory.resolve("approved.cube");
        byte[] selected = INVERT_RGB.getBytes(StandardCharsets.UTF_8);
        Files.write(selection, selected);
        Path workspace = Files.createDirectory(directory.resolve("work"));
        VideoTreatment treatment = approved(selection, selected);
        FfmpegLut.prepare(treatment, workspace);
        Path snapshot = workspace.resolve("slimdeo-render.cube");

        Files.writeString(selection, "# Different approved data\n" + INVERT_RGB);
        assertRejected(Reason.LUT_CHANGED, treatment, workspace);
        assertEquals(INVERT_RGB, Files.readString(snapshot));

        Files.write(selection, selected);
        Files.writeString(snapshot, "# Different private data\n" + INVERT_RGB);
        assertRejected(Reason.LUT_CHANGED, treatment, workspace);
        assertArrayEquals(selected, Files.readAllBytes(selection));

        Files.delete(selection);
        assertRejected(Reason.LUT_UNAVAILABLE, treatment, workspace);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LUT_1D_SIZE 2\n0 0 0\n1 1 1\n", "LUT_3D_SIZE 66\n",
            "DOMAIN_MIN -0.5 0 0\n" + INVERT_RGB, "LUT_3D_INPUT_RANGE -1 1\n" + INVERT_RGB,
            "LUT_3D_SIZE 2\n0 0 0\n", INVERT_RGB + "0 0 0\n", "LUT_3D_SIZE 2\nNaN 0 0\n"})
    void rejectsPartialAmbiguousOrUnqualifiedTables(String invalid) throws Exception {
        byte[] bytes = invalid.getBytes(StandardCharsets.UTF_8);
        Path selection = directory.resolve("invalid.cube");
        Files.write(selection, bytes);
        var failure = assertThrows(UnsupportedSourceException.class,
                () -> FfmpegLut.prepare(approved(selection, bytes), directory));
        assertEquals(Reason.LUT_UNSUPPORTED, failure.reason());
        assertArrayEquals(bytes, Files.readAllBytes(selection));
    }

    @Test
    void keepsLutUseExplicitForTheQualifiedPixelRangeMatrixAndChroma() throws Exception {
        FfmpegLut.requireInputProfile(video("yuv422p10le", "tv", "bt709", "left"));
        FfmpegLut.requireInputProfile(video("yuv422p10le", "pc", "bt709", "center"));
        for (Row video : List.of(video("yuv420p10le", "pc", "bt709", "left"),
                video("yuv422p10le", "unknown", "bt709", "left"),
                video("yuv422p10le", "tv", "bt2020nc", "left"),
                video("yuv422p10le", "tv", "bt709", "unspecified"))) {
            var failure = assertThrows(UnsupportedSourceException.class, () -> FfmpegLut.requireInputProfile(video));
            assertEquals(Reason.LUT_UNSUPPORTED, failure.reason());
        }
    }

    private static Row video(String pixels, String range, String matrix, String chroma) {
        return new Row("stream", Map.of("pix_fmt", pixels, "color_range", range, "color_space", matrix,
                "chroma_location", chroma), Map.of(), Map.of(), List.of());
    }

    private static void assertRejected(Reason expected, VideoTreatment treatment, Path workspace) {
        var failure = assertThrows(UnsupportedSourceException.class, () -> FfmpegLut.prepare(treatment, workspace));
        assertEquals(expected, failure.reason());
    }

    static VideoTreatment approved(Path path, byte[] bytes) throws Exception {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        return new VideoTreatment(Optional.of(new VideoTreatment.Lut(path, digest)));
    }
}
