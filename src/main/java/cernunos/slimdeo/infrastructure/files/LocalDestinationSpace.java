// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import cernunos.slimdeo.application.files.DestinationSpace;

/** Resolves the existing direct output ancestor and reads each provider volume once. */
public final class LocalDestinationSpace implements DestinationSpace {
    @Override
    public Map<Target, Observation> observe(List<Target> targets) throws InterruptedException {
        var volumes = new HashMap<FileStore, Observation>();
        var directories = new HashMap<DirectoryTarget, Optional<Observation>>();
        var observed = new HashMap<Target, Observation>();
        for (var target : targets) {
            if (Thread.interrupted()) {
                throw new InterruptedException("Destination volume observation cancelled");
            }
            var destination = target.destination().toAbsolutePath().normalize();
            var root = target.root().toAbsolutePath().normalize();
            var directory = new DirectoryTarget(root, destination.getParent());
            directories.computeIfAbsent(directory, ignored -> read(root, destination, volumes))
                    .ifPresent(observation -> observed.put(target, observation));
        }
        return Map.copyOf(observed);
    }

    private static Optional<Observation> read(Path root, Path destination, Map<FileStore, Observation> volumes) {
        try {
            if (destination.getParent() == null) {
                return Optional.empty();
            }
            Path ancestor = LocalBatchFiles.existingOutputParent(root, destination);
            if (!Files.isWritable(ancestor)) {
                return Optional.empty();
            }
            var store = Files.getFileStore(ancestor);
            return Optional.of(volumes.computeIfAbsent(store, volume -> observation(volume, volumes.size())));
        } catch (IOException | SecurityException | UnsupportedOperationException unavailable) {
            return Optional.empty();
        }
    }

    private static Observation observation(FileStore store, int id) {
        String label = store.name().isBlank() ? store.type() : store.name();
        OptionalLong usable;
        try {
            long bytes = store.getUsableSpace();
            usable = bytes >= 0 ? OptionalLong.of(bytes) : OptionalLong.empty();
        } catch (IOException | SecurityException | UnsupportedOperationException unavailable) {
            usable = OptionalLong.empty();
        }
        return new Observation(new Volume(id, label), usable);
    }

    private record DirectoryTarget(Path root, Path directory) { }
}
