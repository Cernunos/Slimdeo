// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import cernunos.slimdeo.application.files.OriginalTrashFiles.TrashUnavailable;
import cernunos.slimdeo.application.files.OriginalTrashFiles.Verification;

import static java.lang.foreign.MemorySegment.NULL;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/** Executes a Recycle Bin operation through the Windows Shell. */
final class WindowsRecycleBin {
    private static final int APARTMENT_THREADED = 0x2;
    private static final int DISABLE_OLE1DDE = 0x4;
    private static final int IN_PROCESS_SERVER = 0x1;
    private static final int SILENT = 0x4;
    private static final int NO_CONFIRMATION = 0x10;
    private static final int NO_ERROR_UI = 0x400;
    private static final int NO_CONNECTED_ELEMENTS = 0x2000;
    private static final int RECYCLE_ON_DELETE = 0x80000;
    private static final int EARLY_FAILURE = 0x100000;
    private static final int RELEASE = 2;
    private static final int SET_OPERATION_FLAGS = 5;
    private static final int DELETE_ITEM = 18;
    private static final int PERFORM_OPERATIONS = 21;
    private static final int GET_ANY_OPERATIONS_ABORTED = 22;
    private static final int FLAGS = RECYCLE_ON_DELETE | EARLY_FAILURE | NO_CONNECTED_ELEMENTS
            | SILENT | NO_CONFIRMATION | NO_ERROR_UI;

    private WindowsRecycleBin() { }

    static void move(Path source, Verification verify) throws IOException, InterruptedException {
        if (Thread.currentThread().isVirtual() || ADDRESS.byteSize() != Long.BYTES) {
            throw new TrashUnavailable();
        }
        try (var arena = Arena.ofShared()) {
            var api = Api.INSTANCE;
            check((int) api.initialize().invokeExact(NULL, APARTMENT_THREADED | DISABLE_OLE1DDE));
            try {
                recycle(api, arena, source, verify);
            } finally {
                api.uninitialize().invokeExact();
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

    private static void recycle(Api api, Arena arena, Path source, Verification verify) throws Throwable {
        var operation = createOperation(api, arena);
        try {
            var item = createItem(api, arena, source);
            try {
                perform(arena, operation, item, verify);
            } finally {
                release(item);
            }
        } finally {
            release(operation);
        }
    }

    private static MemorySegment createOperation(Api api, Arena arena) throws Throwable {
        var id = WindowsRecycleProgress.guid(arena, "3ad05575-8857-4850-9277-11b85bdb8e09");
        var iid = WindowsRecycleProgress.guid(arena, "947aab5f-0a5c-4c13-b4d6-4bf7836fc9f8");
        var output = arena.allocate(ADDRESS);
        check((int) api.createInstance().invokeExact(id, NULL, IN_PROCESS_SERVER, iid, output));
        return requirePointer(output.get(ADDRESS, 0));
    }

    private static MemorySegment createItem(Api api, Arena arena, Path source) throws Throwable {
        var name = arena.allocateFrom(source.toString(), StandardCharsets.UTF_16LE);
        var iid = WindowsRecycleProgress.guid(arena, "43826d1e-e718-42ee-bc55-a1e261c37bfe");
        var output = arena.allocate(ADDRESS);
        check((int) api.createItem().invokeExact(name, NULL, iid, output));
        return requirePointer(output.get(ADDRESS, 0));
    }

    private static void perform(Arena arena, MemorySegment operation, MemorySegment item, Verification verify)
            throws Throwable {
        // https://learn.microsoft.com/windows/win32/api/shobjidl_core/nf-shobjidl_core-ifileoperation-setoperationflags
        var progress = new WindowsRecycleProgress(verify);
        var sink = progress.createSink(arena);
        check((int) method(operation, SET_OPERATION_FLAGS, JAVA_INT).invokeExact(operation, FLAGS));
        check((int) method(operation, DELETE_ITEM, ADDRESS, ADDRESS).invokeExact(operation, item, sink));
        int status = (int) method(operation, PERFORM_OPERATIONS).invokeExact(operation);
        progress.requireRecycled();
        check(status);
        var aborted = arena.allocate(JAVA_INT);
        check((int) method(operation, GET_ANY_OPERATIONS_ABORTED, ADDRESS).invokeExact(operation, aborted));
        if (aborted.get(JAVA_INT, 0) != 0) {
            throw new TrashUnavailable();
        }
    }

    private static void release(MemorySegment object) throws Throwable {
        method(object, RELEASE).invoke(object);
    }

    private static MethodHandle method(MemorySegment object, long slot, MemoryLayout... arguments) {
        long offset = slot * ADDRESS.byteSize();
        var table = object.reinterpret(ADDRESS.byteSize()).get(ADDRESS, 0);
        var pointer = table.reinterpret(offset + ADDRESS.byteSize()).get(ADDRESS, offset);
        var descriptor = FunctionDescriptor.of(JAVA_INT, arguments).insertArgumentLayouts(0, ADDRESS);
        return Linker.nativeLinker().downcallHandle(pointer, descriptor);
    }

    private static MemorySegment requirePointer(MemorySegment pointer) throws TrashUnavailable {
        if (pointer.address() == 0) {
            throw new TrashUnavailable();
        }
        return pointer;
    }

    private static void check(int status) throws TrashUnavailable {
        if (status < 0) {
            throw new TrashUnavailable(new IOException("Windows Shell HRESULT 0x" + Integer.toHexString(status)));
        }
    }

    private record Api(MethodHandle initialize, MethodHandle uninitialize, MethodHandle createInstance,
                       MethodHandle createItem) {
        private static final Api INSTANCE = load();

        private static Api load() {
            var linker = Linker.nativeLinker();
            var ole = SymbolLookup.libraryLookup("Ole32.dll", Arena.global());
            var shell = SymbolLookup.libraryLookup("Shell32.dll", Arena.global());
            return new Api(linker.downcallHandle(ole.findOrThrow("CoInitializeEx"),
                    FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT)),
                    linker.downcallHandle(ole.findOrThrow("CoUninitialize"), FunctionDescriptor.ofVoid()),
                    linker.downcallHandle(ole.findOrThrow("CoCreateInstance"),
                            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS)),
                    linker.downcallHandle(shell.findOrThrow("SHCreateItemFromParsingName"),
                            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS)));
        }
    }
}
