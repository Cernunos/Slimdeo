// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static java.lang.foreign.MemorySegment.NULL;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/** Queries the Windows file ID through a handle that only grants access to metadata. */
record WindowsFileIdentity(long volumeSerial, long idFirstHalf, long idSecondHalf) {
    private static final int FILE_READ_ATTRIBUTES = 0x80;
    private static final int SHARE_READ_WRITE_DELETE = 7;
    private static final int OPEN_EXISTING = 3;
    private static final int OPEN_REPARSE_POINT = 0x00200000;
    private static final int FILE_ID_INFO_CLASS = 18;
    private static final int FILE_ID_INFO_BYTES = 24;
    private static final System.Logger LOG = System.getLogger(WindowsFileIdentity.class.getName());
    private static final Api API = load();

    static WindowsFileIdentity read(Path file) {
        return API == null ? null : API.read(WindowsCloudFiles.extendedPath(file.toString()));
    }

    private static Api load() {
        if (!System.getProperty("os.name", "").startsWith("Windows") || ADDRESS.byteSize() != Long.BYTES) {
            return null;
        }
        try {
            var linker = Linker.nativeLinker();
            var kernel = SymbolLookup.libraryLookup("Kernel32.dll", Arena.global());
            return new Api(linker.downcallHandle(kernel.findOrThrow("CreateFileW"),
                    FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS)),
                    linker.downcallHandle(kernel.findOrThrow("GetFileInformationByHandleEx"),
                            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT)),
                    linker.downcallHandle(kernel.findOrThrow("CloseHandle"), FunctionDescriptor.of(JAVA_INT, ADDRESS)));
        } catch (RuntimeException | LinkageError unavailable) {
            LOG.log(System.Logger.Level.DEBUG, "Windows file identity API unavailable", unavailable);
            return null;
        }
    }

    private record Api(MethodHandle createFile, MethodHandle getFileInformation, MethodHandle closeHandle) {
        private WindowsFileIdentity read(String path) {
            try (var arena = Arena.ofConfined()) {
                var name = arena.allocateFrom(path, StandardCharsets.UTF_16LE);
                var handle = (MemorySegment) createFile.invokeExact(name, FILE_READ_ATTRIBUTES, SHARE_READ_WRITE_DELETE,
                        NULL, OPEN_EXISTING, OPEN_REPARSE_POINT, NULL);
                if (handle.address() == -1 || handle.address() == 0) {
                    return null;
                }
                try {
                    var data = arena.allocate(FILE_ID_INFO_BYTES, Long.BYTES);
                    if ((int) getFileInformation.invokeExact(handle, FILE_ID_INFO_CLASS, data, FILE_ID_INFO_BYTES) == 0) {
                        return null;
                    }
                    long first = data.get(JAVA_LONG, 8);
                    long second = data.get(JAVA_LONG, 16);
                    return first == 0 && second == 0 ? null : new WindowsFileIdentity(data.get(JAVA_LONG, 0), first, second);
                } finally {
                    if ((int) closeHandle.invokeExact(handle) == 0) {
                        LOG.log(System.Logger.Level.DEBUG, "Windows file identity handle could not be closed");
                    }
                }
            } catch (Throwable unavailable) {
                LOG.log(System.Logger.Level.DEBUG, "Windows file identity could not be read", unavailable);
                return null;
            }
        }
    }
}
