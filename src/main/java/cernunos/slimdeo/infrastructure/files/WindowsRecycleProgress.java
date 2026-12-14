// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.nio.ByteOrder;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import cernunos.slimdeo.application.files.OriginalTrashFiles.TrashUnavailable;
import cernunos.slimdeo.application.files.OriginalTrashFiles.Verification;

import static java.lang.foreign.MemorySegment.NULL;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

/** IFileOperationProgressSink for one file, with a veto when the shell cannot recycle it. */
final class WindowsRecycleProgress {
    static final int SUCCESS = 0;
    static final int ABORT = 0x80004004;
    static final int RECYCLE_IF_POSSIBLE = 0x80;
    private static final int NO_INTERFACE = 0x80004002;
    private static final int INVALID_POINTER = 0x80004003;
    private static final int GUID_BYTES = 16;
    private static final int VTABLE_SIZE = 19;
    private static final FunctionDescriptor QUERY = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS);
    private static final FunctionDescriptor SIMPLE = FunctionDescriptor.of(JAVA_INT, ADDRESS);
    private static final FunctionDescriptor PRE_DELETE = FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS);
    private static final FunctionDescriptor POST_DELETE =
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS);

    private final Verification verify;
    private final AtomicInteger references = new AtomicInteger(1);
    private volatile Throwable verificationFailure;
    private volatile boolean approved;
    private volatile boolean recycled;

    WindowsRecycleProgress(Verification verify) {
        this.verify = verify;
    }

    MemorySegment createSink(Arena arena) throws ReflectiveOperationException {
        var table = arena.allocate(ADDRESS, VTABLE_SIZE);
        var unknown = guid(arena, "00000000-0000-0000-c000-000000000046");
        var sinkInterface = guid(arena, "04b0f1a7-9490-44bc-96e1-4296a31252e2");
        var lookup = MethodHandles.lookup();
        var query = lookup.findVirtual(WindowsRecycleProgress.class, "queryInterface",
                QUERY.toMethodType().appendParameterTypes(MemorySegment.class, MemorySegment.class)).bindTo(this);
        var queryWithGuids = MethodHandles.insertArguments(query, 3, unknown, sinkInterface);
        install(arena, table, 0, QUERY, queryWithGuids);
        install(arena, table, 1, SIMPLE, lookup.findVirtual(WindowsRecycleProgress.class, "addRef",
                SIMPLE.toMethodType()).bindTo(this));
        install(arena, table, 2, SIMPLE, lookup.findVirtual(WindowsRecycleProgress.class, "release",
                SIMPLE.toMethodType()).bindTo(this));
        install(arena, table, 11, PRE_DELETE, lookup.findVirtual(WindowsRecycleProgress.class, "preDeleteItem",
                PRE_DELETE.toMethodType()).bindTo(this));
        install(arena, table, 12, POST_DELETE, lookup.findVirtual(WindowsRecycleProgress.class, "postDeleteItem",
                POST_DELETE.toMethodType()).bindTo(this));
        installOtherMethods(arena, table);
        var sink = arena.allocate(ADDRESS);
        sink.set(ADDRESS, 0, table);
        return sink;
    }

    private static void installOtherMethods(Arena arena, MemorySegment table) {
        // Vtable order from shobjidl_core.h. Veto any unrequested kind of operation.
        installConstant(arena, table, 3, SUCCESS);
        installConstant(arena, table, 4, SUCCESS, JAVA_INT);
        installConstant(arena, table, 5, ABORT, JAVA_INT, ADDRESS, ADDRESS);
        installConstant(arena, table, 6, SUCCESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS);
        installConstant(arena, table, 7, ABORT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS);
        installConstant(arena, table, 8, SUCCESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS);
        installConstant(arena, table, 9, ABORT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS);
        installConstant(arena, table, 10, SUCCESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS);
        installConstant(arena, table, 13, ABORT, JAVA_INT, ADDRESS, ADDRESS);
        installConstant(arena, table, 14, SUCCESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS);
        installConstant(arena, table, 15, SUCCESS, JAVA_INT, JAVA_INT);
        installConstant(arena, table, 16, SUCCESS);
        installConstant(arena, table, 17, SUCCESS);
        installConstant(arena, table, 18, SUCCESS);
    }

    private int queryInterface(MemorySegment self, MemorySegment id, MemorySegment out,
                               MemorySegment unknown, MemorySegment sinkInterface) {
        if (out.address() == 0) {
            return INVALID_POINTER;
        }
        try {
            var result = out.reinterpret(ADDRESS.byteSize());
            result.set(ADDRESS, 0, NULL);
            if (id.address() == 0) {
                return INVALID_POINTER;
            }
            var guid = id.reinterpret(GUID_BYTES);
            if (guid.mismatch(unknown) != -1 && guid.mismatch(sinkInterface) != -1) {
                return NO_INTERFACE;
            }
            result.set(ADDRESS, 0, self);
            return addRef(self) > 0 ? SUCCESS : ABORT;
        } catch (Throwable failure) {
            return ABORT;
        }
    }

    private int addRef(MemorySegment self) {
        return references.incrementAndGet();
    }

    private int release(MemorySegment self) {
        return references.decrementAndGet();
    }

    // https://learn.microsoft.com/windows/win32/api/shobjidl_core/ne-shobjidl_core-_transfer_source_flags
    int preDeleteItem(MemorySegment self, int flags, MemorySegment item) {
        if ((flags & RECYCLE_IF_POSSIBLE) == 0) {
            return ABORT;
        }
        try {
            verify.verify();
            approved = true;
            return SUCCESS;
        } catch (Throwable failure) {
            verificationFailure = failure;
            return ABORT;
        }
    }

    // https://learn.microsoft.com/windows/win32/api/shobjidl_core/nf-shobjidl_core-ifileoperationprogresssink-postdeleteitem
    int postDeleteItem(MemorySegment self, int flags, MemorySegment item, int result, MemorySegment recycleItem) {
        recycled = approved && result >= 0 && recycleItem.address() != 0;
        return SUCCESS;
    }

    void requireRecycled() throws IOException, InterruptedException {
        if (verificationFailure instanceof InterruptedException interrupted) {
            throw interrupted;
        }
        if (verificationFailure instanceof IOException failure) {
            throw failure;
        }
        if (!recycled) {
            throw new TrashUnavailable(verificationFailure);
        }
    }

    static MemorySegment guid(Arena arena, String id) {
        var uuid = UUID.fromString(id);
        var bytes = arena.allocate(GUID_BYTES, Integer.BYTES);
        long high = uuid.getMostSignificantBits();
        long low = uuid.getLeastSignificantBits();
        bytes.set(JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN), 0, (int) (high >>> 32));
        bytes.set(JAVA_SHORT.withOrder(ByteOrder.LITTLE_ENDIAN), 4, (short) (high >>> 16));
        bytes.set(JAVA_SHORT.withOrder(ByteOrder.LITTLE_ENDIAN), 6, (short) high);
        for (int index = 0; index < Long.BYTES; index++) {
            bytes.set(JAVA_BYTE, 8 + index, (byte) (low >>> ((7 - index) * Byte.SIZE)));
        }
        return bytes;
    }

    private static void installConstant(Arena arena, MemorySegment table, int index, int result,
                                        MemoryLayout... arguments) {
        var descriptor = FunctionDescriptor.of(JAVA_INT, arguments).insertArgumentLayouts(0, ADDRESS);
        var implementation = MethodHandles.dropArguments(MethodHandles.constant(int.class, result), 0,
                descriptor.toMethodType().parameterList());
        install(arena, table, index, descriptor, implementation);
    }

    private static void install(Arena arena, MemorySegment table, int index, FunctionDescriptor descriptor,
                                MethodHandle implementation) {
        var function = Linker.nativeLinker().upcallStub(implementation, descriptor, arena);
        table.setAtIndex(ADDRESS, index, function);
    }
}
