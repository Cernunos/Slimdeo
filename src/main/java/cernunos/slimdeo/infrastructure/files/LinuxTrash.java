// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import cernunos.slimdeo.application.files.OriginalTrashFiles.TrashUnavailable;
import cernunos.slimdeo.application.files.OriginalTrashFiles.Verification;

import static java.lang.foreign.MemorySegment.NULL;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/** Uses GIO's Trash operation, which reports an error for locations without Trash support. */
final class LinuxTrash {
    private LinuxTrash() { }

    static void move(Path source, Verification verify) throws IOException, InterruptedException {
        try (var arena = Arena.ofConfined()) {
            var api = Api.INSTANCE;
            // A file URI preserves the path bytes even when a Unix name cannot round-trip through String.
            var uri = arena.allocateFrom(source.toUri().toASCIIString());
            var file = (MemorySegment) api.newFile().invokeExact(uri);
            if (file.address() == 0) {
                throw new TrashUnavailable();
            }
            try {
                verify.verify();
                // https://docs.gtk.org/gio/method.File.trash.html
                if ((int) api.trash().invokeExact(file, NULL, NULL) == 0) {
                    throw new TrashUnavailable();
                }
            } finally {
                api.unref().invokeExact(file);
            }
        } catch (IOException | InterruptedException failure) {
            throw failure;
        } catch (Throwable failure) {
            if (failure instanceof Error error && !(error instanceof LinkageError)) {
                throw error;
            }
            throw new TrashUnavailable(failure);
        }
    }

    private record Api(MethodHandle newFile, MethodHandle trash, MethodHandle unref) {
        private static final Api INSTANCE = load();

        private static Api load() {
            var linker = Linker.nativeLinker();
            var gio = SymbolLookup.libraryLookup("libgio-2.0.so.0", Arena.global());
            var objects = SymbolLookup.libraryLookup("libgobject-2.0.so.0", Arena.global());
            return new Api(linker.downcallHandle(gio.findOrThrow("g_file_new_for_uri"),
                    FunctionDescriptor.of(ADDRESS, ADDRESS)),
                    linker.downcallHandle(gio.findOrThrow("g_file_trash"),
                            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS)),
                    linker.downcallHandle(objects.findOrThrow("g_object_unref"),
                            FunctionDescriptor.ofVoid(ADDRESS)));
        }
    }
}
