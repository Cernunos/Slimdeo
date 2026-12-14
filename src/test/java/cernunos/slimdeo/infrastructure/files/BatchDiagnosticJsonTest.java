// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BatchDiagnosticJsonTest {
    @Test
    void preservesTypesAndEscapesJsonStrings() throws IOException {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("Résumé", "É\"\\\r\n\t\b\f" + Character.toString(0) + "📹");
        fields.put("quality", List.of(Map.of("score", new BigDecimal("95.625")), true));
        fields.put("missing", null);
        fields.put("empty", List.of());

        var text = new StringWriter();
        try (var writer = new BufferedWriter(text)) {
            BatchDiagnosticJson.write(writer, fields);
        }

        assertEquals("""
                {
                  "Résumé": "É\\\"\\\\\\r\\n\\t\\u0008\\u000c\\u0000\\ud83d\\udcf9",
                  "quality": [
                    {
                      "score": 95.625
                    },
                    true
                  ],
                  "missing": null,
                  "empty": []
                }
                """, text.toString());
    }

    @Test
    void publishesOnlyOnceAndLeavesNoTemporaryFile(@TempDir Path directory) throws IOException {
        Path state = directory.resolve("state");
        Path target = directory.resolve("rapport.json");
        try (var files = LocalStateFiles.open(state)) {
            files.export(target, writer -> BatchDiagnosticJson.write(writer, Map.of("rows", List.of("Vidéo 1"))));
            assertThrows(FileAlreadyExistsException.class,
                    () -> files.export(target, writer -> BatchDiagnosticJson.write(writer, Map.of("rows", List.of()))));
        }

        assertEquals("""
                {
                  "rows": [
                    "Vidéo 1"
                  ]
                }
                """, Files.readString(target));
        assertEquals(Set.of("state", "rapport.json"), fileNames(directory));
    }

    @Test
    void forbidsPathsAndLeavesNoPartialExport(@TempDir Path directory) throws IOException {
        Path state = directory.resolve("state");
        Path target = directory.resolve("rapport.json");
        try (var files = LocalStateFiles.open(state)) {
            assertThrows(IOException.class, () -> files.export(target,
                    writer -> BatchDiagnosticJson.write(writer, Map.of("private", directory.resolve("source.mp4")))));
            assertThrows(IOException.class, () -> files.export(state.resolve("rapport.json"),
                    writer -> BatchDiagnosticJson.write(writer, Map.of("rows", List.of()))));
        }

        assertEquals(Set.of("state"), fileNames(directory));
        assertEquals(Set.of("state.lock"), fileNames(state));
    }

    private static Set<String> fileNames(Path directory) throws IOException {
        try (var children = Files.list(directory)) {
            return children.map(Path::getFileName).map(Path::toString).collect(Collectors.toSet());
        }
    }
}
