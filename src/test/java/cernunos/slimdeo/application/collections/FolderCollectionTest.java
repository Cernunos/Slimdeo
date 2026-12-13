// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.collections;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import cernunos.slimdeo.application.batch.BatchRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FolderCollectionTest {
    @TempDir
    Path directory;

    @Test
    void preservesImportOrderAndFlagsForFoldersThatNeedNotExistYet() {
        Path first = directory.resolve("Vacances");
        Path nested = first.resolve("Étape 2");
        Path second = directory.resolve("Année 2026");
        var selection = new ArrayList<>(List.of(first, nested, first.resolve("enfant/.."), second));
        var collection = new FolderCollection(UUID.randomUUID(), "  E\u0301té à Nantes  ", selection, true, true);
        selection.clear();

        assertEquals("Été à Nantes", collection.name());
        assertEquals(List.of(first, nested, second), collection.folders());
        assertEquals(List.of(new BatchRequest.Folder(first, true), new BatchRequest.Folder(nested, true),
                new BatchRequest.Folder(second, true)), collection.imports());
        assertTrue(collection.contentSearch());
        var renamed = collection.withName("Noël à Nantes");
        assertEquals(collection.id(), renamed.id());
        assertEquals(collection.imports(), renamed.imports());
        assertEquals(collection.contentSearch(), renamed.contentSearch());
    }

    @Test
    void validatesNamesAndAbsolutePathsWithoutResolvingThemOnDisk() {
        assertEquals(FolderCollection.nameKey("ÉTÉ"), FolderCollection.nameKey("e\u0301té"));
        assertFalse(FolderCollection.validName("  "));
        assertFalse(FolderCollection.validName("été\nautomne"));
        assertFalse(FolderCollection.validName("é".repeat(81)));
        assertThrows(IllegalArgumentException.class,
                () -> new FolderCollection(UUID.randomUUID(), "Été", List.of(), false, false));
        assertThrows(IllegalArgumentException.class,
                () -> new FolderCollection(UUID.randomUUID(), "Été", List.of(Path.of("relative")), false, false));
    }
}
