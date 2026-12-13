// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import io.github.cernunos.slimdeo.application.BatchStoreException;
import io.github.cernunos.slimdeo.application.FolderCollection;
import io.github.cernunos.slimdeo.application.FolderCollectionException;
import io.github.cernunos.slimdeo.application.FolderCollections;

/** Persists collection definitions as one document under the local state lock. */
public final class LocalFolderCollections implements FolderCollections {
    private static final String FILE = "collections.properties";
    private static final String SCHEMA = "1";
    private static final int MAX_BYTES = 4 * 1024 * 1024;

    private final Path directory;

    public LocalFolderCollections(Optional<Path> stateDirectory) {
        directory = stateDirectory.orElseGet(LocalBatchStore::defaultDirectory);
    }

    @Override
    public List<FolderCollection> list() throws IOException {
        try (var files = open()) {
            return read(files);
        }
    }

    @Override
    public FolderCollection create(String name, List<Path> folders, boolean recursive, boolean contentSearch)
            throws IOException {
        var collection = new FolderCollection(UUID.randomUUID(), name, folders, recursive, contentSearch);
        try (var files = open()) {
            var collections = new ArrayList<>(read(files));
            requireUniqueName(collections, collection);
            collections.add(collection);
            write(files, collections);
            return collection;
        }
    }

    @Override
    public FolderCollection rename(UUID id, String name) throws IOException {
        try (var files = open()) {
            var collections = new ArrayList<>(read(files));
            int index = indexOf(collections, id);
            var previous = collections.get(index);
            var renamed = previous.withName(name);
            requireUniqueName(collections, renamed);
            if (!renamed.equals(previous)) {
                collections.set(index, renamed);
                write(files, collections);
            }
            return renamed;
        }
    }

    @Override
    public void remove(UUID id) throws IOException {
        try (var files = open()) {
            var collections = new ArrayList<>(read(files));
            collections.remove(indexOf(collections, id));
            write(files, collections);
        }
    }

    static void clear(LocalStateFiles files) throws IOException {
        files.delete(FILE);
    }

    private LocalStateFiles open() throws IOException {
        try {
            return LocalStateFiles.open(directory);
        } catch (BatchStoreException failure) {
            throw failure;
        } catch (IOException | SecurityException inaccessible) {
            throw new BatchStoreException(BatchStoreException.Reason.WRITE_FAILED, inaccessible);
        }
    }

    private static List<FolderCollection> read(LocalStateFiles files) throws IOException {
        try {
            return files.read(FILE, MAX_BYTES).map(LocalFolderCollections::decode).orElseGet(List::of);
        } catch (IOException | IllegalArgumentException | SecurityException unreadable) {
            throw new BatchStoreException(BatchStoreException.Reason.CORRUPT, unreadable);
        }
    }

    private static void write(LocalStateFiles files, List<FolderCollection> collections) throws IOException {
        try {
            files.replace(FILE, encode(collections), MAX_BYTES);
        } catch (IOException | SecurityException failure) {
            throw new BatchStoreException(BatchStoreException.Reason.WRITE_FAILED, failure);
        }
    }

    private static void requireUniqueName(List<FolderCollection> collections, FolderCollection candidate)
            throws FolderCollectionException {
        String key = FolderCollection.nameKey(candidate.name());
        if (collections.stream().anyMatch(collection -> !collection.id().equals(candidate.id())
                && FolderCollection.nameKey(collection.name()).equals(key))) {
            throw new FolderCollectionException(FolderCollectionException.Reason.DUPLICATE_NAME);
        }
    }

    private static int indexOf(List<FolderCollection> collections, UUID id) throws FolderCollectionException {
        for (int index = 0; index < collections.size(); index++) {
            if (collections.get(index).id().equals(id)) {
                return index;
            }
        }
        throw new FolderCollectionException(FolderCollectionException.Reason.MISSING);
    }

    private static Properties encode(List<FolderCollection> collections) {
        var properties = new Properties();
        properties.setProperty("schema", SCHEMA);
        properties.setProperty("count", Integer.toString(collections.size()));
        for (int index = 0; index < collections.size(); index++) {
            var collection = collections.get(index);
            String prefix = "collection." + index + ".";
            properties.setProperty(prefix + "id", collection.id().toString());
            properties.setProperty(prefix + "name", collection.name());
            properties.setProperty(prefix + "recursive", Boolean.toString(collection.recursive()));
            properties.setProperty(prefix + "contentSearch", Boolean.toString(collection.contentSearch()));
            properties.setProperty(prefix + "folders", Integer.toString(collection.folders().size()));
            for (int folder = 0; folder < collection.folders().size(); folder++) {
                properties.setProperty(prefix + "folder." + folder, collection.folders().get(folder).toString());
            }
        }
        return properties;
    }

    private static List<FolderCollection> decode(Properties properties) {
        if (!SCHEMA.equals(take(properties, "schema"))) {
            throw new IllegalArgumentException("Unsupported collections schema");
        }
        int count = takeCount(properties, "count");
        var ids = new HashSet<UUID>();
        var names = new HashSet<String>();
        var collections = new ArrayList<FolderCollection>();
        for (int index = 0; index < count; index++) {
            String prefix = "collection." + index + ".";
            UUID id = UUID.fromString(take(properties, prefix + "id"));
            String name = take(properties, prefix + "name");
            boolean recursive = takeBoolean(properties, prefix + "recursive");
            boolean contentSearch = takeBoolean(properties, prefix + "contentSearch");
            int folderCount = takeCount(properties, prefix + "folders");
            var folders = new ArrayList<Path>();
            for (int folder = 0; folder < folderCount; folder++) {
                Path path = Path.of(take(properties, prefix + "folder." + folder));
                if (!path.isAbsolute()) {
                    throw new IllegalArgumentException("A stored collection folder must be absolute");
                }
                folders.add(path);
            }
            var collection = new FolderCollection(id, name, folders, recursive, contentSearch);
            if (!ids.add(id) || !names.add(FolderCollection.nameKey(collection.name()))) {
                throw new IllegalArgumentException("Duplicate stored collection");
            }
            collections.add(collection);
        }
        if (!properties.isEmpty()) {
            throw new IllegalArgumentException("Unexpected collections properties");
        }
        return List.copyOf(collections);
    }

    private static String take(Properties properties, String key) {
        if (properties.remove(key) instanceof String value) {
            return value;
        }
        throw new IllegalArgumentException("Missing collections property: " + key);
    }

    private static int takeCount(Properties properties, String key) {
        int value = Integer.parseInt(take(properties, key));
        if (value < 0 || value > properties.size()) {
            throw new IllegalArgumentException("Invalid collections count: " + key);
        }
        return value;
    }

    private static boolean takeBoolean(Properties properties, String key) {
        return switch (take(properties, key)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("Invalid collections option: " + key);
        };
    }
}
