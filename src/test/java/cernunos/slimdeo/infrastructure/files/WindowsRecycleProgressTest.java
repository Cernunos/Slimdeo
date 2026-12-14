// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import cernunos.slimdeo.application.files.OriginalTrashFiles.TrashUnavailable;

import static java.lang.foreign.MemorySegment.NULL;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WindowsRecycleProgressTest {
    @Test
    void callbackVetoesShellOperationWithoutRecycleFlag() throws Throwable {
        try (var arena = Arena.ofShared()) {
            var progress = new WindowsRecycleProgress(() -> {
                throw new AssertionError("A permanent deletion must be vetoed immediately");
            });
            var sink = progress.createSink(arena);
            var callback = callback(sink, 11, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));

            assertEquals(WindowsRecycleProgress.ABORT, (int) callback.invokeExact(sink, 0, NULL));
            assertThrows(TrashUnavailable.class, progress::requireRecycled);
        }
    }

    @Test
    void requiresTheShellToReturnTheItemInTheRecycleBin() throws Throwable {
        try (var arena = Arena.ofShared()) {
            var checked = new AtomicBoolean();
            var progress = new WindowsRecycleProgress(() -> checked.set(true));
            var sink = progress.createSink(arena);
            var preDelete = callback(sink, 11, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
            var postDelete = callback(sink, 12,
                    FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
            int flags = WindowsRecycleProgress.RECYCLE_IF_POSSIBLE;

            assertFalse(checked.get());
            assertEquals(WindowsRecycleProgress.SUCCESS, (int) preDelete.invokeExact(sink, flags, NULL));
            assertTrue(checked.get());
            assertThrows(TrashUnavailable.class, progress::requireRecycled);
            assertEquals(WindowsRecycleProgress.SUCCESS, (int) postDelete.invokeExact(sink, flags, NULL, 0, NULL));
            assertThrows(TrashUnavailable.class, progress::requireRecycled);

            var recycledItem = arena.allocate(ADDRESS);
            assertEquals(WindowsRecycleProgress.SUCCESS,
                    (int) postDelete.invokeExact(sink, flags, NULL, 0, recycledItem));
            progress.requireRecycled();
        }
    }

    @Test
    void abortPreservesTheCauseOfTheFailedVerification() throws Exception {
        var failure = new IOException("Output changed");
        var progress = new WindowsRecycleProgress(() -> {
            throw failure;
        });

        assertEquals(WindowsRecycleProgress.ABORT,
                progress.preDeleteItem(NULL, WindowsRecycleProgress.RECYCLE_IF_POSSIBLE, NULL));
        assertSame(failure, assertThrows(IOException.class, progress::requireRecycled));
    }

    private static MethodHandle callback(MemorySegment sink, long slot, FunctionDescriptor descriptor) {
        long offset = slot * ADDRESS.byteSize();
        var table = sink.get(ADDRESS, 0).reinterpret(offset + ADDRESS.byteSize());
        return Linker.nativeLinker().downcallHandle(table.get(ADDRESS, offset), descriptor);
    }
}
