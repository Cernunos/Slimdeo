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
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.execution.WorkerWait;
import cernunos.slimdeo.application.execution.WorkerWait.Kind;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/** Queries Windows file metadata without opening the file for reading. */
public final class WindowsCloudFiles {
    public enum Status { OTHER, LOCAL_CLOUD_FILE, DOWNLOAD_REQUIRED }

    private static final int DIRECTORY = 0x00000010;
    private static final int REPARSE_POINT = 0x00000400;
    private static final int OFFLINE = 0x00001000;
    private static final int RECALL_ON_OPEN = 0x00040000;
    private static final int RECALL_ON_DATA_ACCESS = 0x00400000;
    private static final int CLOUD_TAG = 0x9000001a;
    private static final int CLOUD_TAG_VARIANT = 0x0000f000;
    private static final int FIND_DATA_W_BYTES = 592;
    private static final int REPARSE_TAG_OFFSET = 36;
    private static final System.Logger LOG = System.getLogger(WindowsCloudFiles.class.getName());
    private static final Api API = load();

    private WindowsCloudFiles() {
    }

    public static boolean needsDownload(Path path) {
        return status(path) == Status.DOWNLOAD_REQUIRED;
    }

    public static Status status(Path path) {
        return API == null ? Status.OTHER : WorkerWait.during(Kind.FILE_METADATA,
                () -> API.status(extendedPath(path.toAbsolutePath().normalize().toString())));
    }

    static Status requireLocal(Path source) throws ConversionPreflightException {
        Status status = status(source);
        if (status == Status.DOWNLOAD_REQUIRED) {
            throw new ConversionPreflightException(ConversionPreflightException.Reason.SOURCE_DOWNLOAD_REQUIRED);
        }
        return status;
    }

    static Status status(int attributes, int tag) {
        if ((attributes & DIRECTORY) != 0) {
            return Status.OTHER;
        }
        boolean cloud = (attributes & REPARSE_POINT) != 0 && (tag & ~CLOUD_TAG_VARIANT) == CLOUD_TAG;
        // RECALL_ON_OPEN shares a bit with FILE_ATTRIBUTE_EA. Interpret it only on a Cloud Files reparse point.
        if ((attributes & (OFFLINE | RECALL_ON_DATA_ACCESS)) != 0 || (cloud && (attributes & RECALL_ON_OPEN) != 0)) {
            return Status.DOWNLOAD_REQUIRED;
        }
        return cloud ? Status.LOCAL_CLOUD_FILE : Status.OTHER;
    }

    static String extendedPath(String absolute) {
        if (absolute.startsWith("\\\\?\\")) {
            return absolute;
        }
        return absolute.startsWith("\\\\") ? "\\\\?\\UNC\\" + absolute.substring(2) : "\\\\?\\" + absolute;
    }

    private static Api load() {
        String architecture = System.getProperty("os.arch", "");
        if (!System.getProperty("os.name", "").startsWith("Windows")
                || !("amd64".equals(architecture) || "x86_64".equals(architecture))) {
            return null;
        }
        try {
            var linker = Linker.nativeLinker();
            var kernel = SymbolLookup.libraryLookup("Kernel32.dll", Arena.global());
            return new Api(linker.downcallHandle(kernel.findOrThrow("FindFirstFileW"),
                    FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS)),
                    linker.downcallHandle(kernel.findOrThrow("FindClose"), FunctionDescriptor.of(JAVA_INT, ADDRESS)));
        } catch (RuntimeException | LinkageError unavailable) {
            LOG.log(System.Logger.Level.DEBUG, "Windows file attributes API unavailable", unavailable);
            return null;
        }
    }

    private record Api(MethodHandle findFirstFile, MethodHandle findClose) {
        private Status status(String path) {
            try (var arena = Arena.ofConfined()) {
                var name = arena.allocateFrom(path, StandardCharsets.UTF_16LE);
                var data = arena.allocate(FIND_DATA_W_BYTES, Integer.BYTES);
                var handle = (MemorySegment) findFirstFile.invokeExact(name, data);
                if (handle.address() == -1 || handle.address() == 0) {
                    return Status.OTHER;
                }
                try {
                    return WindowsCloudFiles.status(data.get(JAVA_INT, 0), data.get(JAVA_INT, REPARSE_TAG_OFFSET));
                } finally {
                    if ((int) findClose.invokeExact(handle) == 0) {
                        LOG.log(System.Logger.Level.DEBUG, "Windows file lookup handle could not be closed");
                    }
                }
            } catch (Throwable unavailable) {
                LOG.log(System.Logger.Level.DEBUG, "Windows file attributes could not be read", unavailable);
                return Status.OTHER;
            }
        }
    }
}
