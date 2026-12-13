// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.collections;

import java.nio.file.Path;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import cernunos.slimdeo.application.batch.BatchRequest;

/** The ordered folder selection and discovery settings saved under a local name. */
public record FolderCollection(UUID id, String name, List<Path> folders, boolean recursive, boolean contentSearch) {
    public FolderCollection {
        Objects.requireNonNull(id);
        if (!validName(name)) {
            throw new IllegalArgumentException("Expected a collection name between 1 and 80 characters");
        }
        name = normalizedName(name);
        folders = List.copyOf(folders);
        if (folders.isEmpty() || folders.stream().anyMatch(path -> !path.isAbsolute())) {
            throw new IllegalArgumentException("A collection needs at least one absolute folder path");
        }
        // Keep the user's path spelling. The import checks redirects and canonical file identity independently.
        folders = folders.stream().map(Path::normalize).distinct().toList();
    }

    public static boolean validName(String value) {
        String name = normalizedName(value);
        return !name.isBlank() && name.codePointCount(0, name.length()) <= 80 && name.codePoints().noneMatch(
                character -> Character.isISOControl(character) || character == '\u2028' || character == '\u2029');
    }

    public static String nameKey(String value) {
        return normalizedName(value).toUpperCase(Locale.ROOT);
    }

    public FolderCollection withName(String replacement) {
        return new FolderCollection(id, replacement, folders, recursive, contentSearch);
    }

    public List<BatchRequest.Folder> imports() {
        return folders.stream().map(folder -> new BatchRequest.Folder(folder, recursive)).toList();
    }

    private static String normalizedName(String value) {
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
    }
}
