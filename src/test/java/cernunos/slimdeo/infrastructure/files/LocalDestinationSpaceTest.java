// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import cernunos.slimdeo.application.files.DestinationSpace.Target;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalDestinationSpaceTest {
    @TempDir
    Path directory;

    @Test
    void observesExistingOutputAncestorsWithoutCreatingOrModifyingAnyPaths() throws Exception {
        Path root = directory.toRealPath();
        Path first = Files.createDirectory(root.resolve("sortie A"));
        Path second = Files.createDirectory(root.resolve("sortie B"));
        Path missing = root.resolve("sortie absente");
        Path regularFile = Files.writeString(second.resolve("sortie déjà présente.mkv"), "export antérieur");
        var files = new LocalBatchFiles();
        String hash = files.sha256(regularFile);
        var near = new Target(first, first.resolve("nouveau.mkv"));
        var nested = new Target(second, second.resolve("futur/dossier/nouveau.mkv"));
        var absent = new Target(missing, missing.resolve("nouveau.mkv"));
        var blocked = new Target(second, regularFile.resolve("nouveau.mkv"));
        var outside = new Target(first, root.resolve("hors sélection.mkv"));

        var observations = new LocalDestinationSpace().observe(List.of(near, nested, absent, blocked, outside));

        assertEquals(Set.of(near, nested), observations.keySet());
        assertEquals(observations.get(near), observations.get(nested));
        assertTrue(Files.notExists(second.resolve("futur")));
        assertTrue(Files.notExists(missing));
        assertEquals(hash, files.sha256(regularFile));
    }

    @Test
    void anAlreadyCancelledSurveyDoesNotReturnObservations() {
        var target = new Target(directory, directory.resolve("nouveau.mkv"));
        try {
            Thread.currentThread().interrupt();
            assertThrows(InterruptedException.class, () -> new LocalDestinationSpace().observe(List.of(target)));
        } finally {
            Thread.interrupted();
        }
    }
}
