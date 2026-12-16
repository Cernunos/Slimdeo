// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Consumer;
import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.application.execution.WorkerWait;
import cernunos.slimdeo.application.execution.WorkerWait.Kind;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;

/** Observes a source path for analysis or fingerprints it for conversion and publication. */
record WorkspaceSource(Path requestedPath, Path realPath, FileIdentity identity, Optional<String> sha256) {
    static WorkspaceSource inspect(Path path, boolean verifyBytes) throws IOException, InterruptedException {
        return inspect(path, verifyBytes, ignored -> { });
    }

    static WorkspaceSource inspect(Path path, boolean verifyBytes, Consumer<ReadProgress> progress)
            throws IOException, InterruptedException {
        Path requested = path.toAbsolutePath().normalize();
        requireLocal(requested);
        Path real = requested.toRealPath();
        if (!LocalPaths.resolvesDirectly(requested, real)) {
            throw new ConversionPreflightException(Reason.SOURCE_CHANGED);
        }
        if (!verifyBytes) {
            return new WorkspaceSource(requested, real, FileIdentity.readForAnalysis(real), Optional.empty());
        }
        var fingerprint = fingerprint(real, progress);
        return new WorkspaceSource(requested, real, fingerprint.identity(), Optional.of(fingerprint.sha256()));
    }

    void checkIdentity() throws IOException, InterruptedException {
        checkInterrupted();
        requireLocal(requestedPath);
        try {
            if (requestedPath.toRealPath().equals(realPath)) {
                var current = sha256.isPresent() ? FileIdentity.read(realPath) : FileIdentity.readForAnalysis(realPath);
                if (current.equals(identity)) {
                    return;
                }
            }
        } catch (IOException unavailable) {
            throw new ConversionPreflightException(Reason.SOURCE_CHANGED, unavailable);
        }
        throw new ConversionPreflightException(Reason.SOURCE_CHANGED);
    }

    private static void requireLocal(Path source) throws ConversionPreflightException {
        if (WindowsCloudFiles.needsDownload(source)) {
            throw new ConversionPreflightException(Reason.SOURCE_DOWNLOAD_REQUIRED);
        }
    }

    void checkSource() throws IOException, InterruptedException {
        checkSource(ignored -> { });
    }

    void checkSource(Consumer<ReadProgress> progress) throws IOException, InterruptedException {
        checkIdentity();
        if (sha256.isPresent() && !fingerprint(realPath, progress).equals(new Fingerprint(identity, sha256.orElseThrow()))) {
            throw new ConversionPreflightException(Reason.SOURCE_CHANGED);
        }
    }

    static String sha256OfRegularFile(Path path) throws IOException, InterruptedException {
        return sha256OfRegularFile(path, ignored -> { });
    }

    static String sha256OfRegularFile(Path path, Consumer<ReadProgress> progress) throws IOException, InterruptedException {
        return fingerprint(path, progress).sha256();
    }

    private static Fingerprint fingerprint(Path source, Consumer<ReadProgress> progress)
            throws IOException, InterruptedException {
        checkInterrupted();
        FileIdentity before = FileIdentity.read(source);
        var meter = new FingerprintMeter(before.size(), System::nanoTime, progress);
        checkInterrupted();
        MessageDigest digest = sha256Digest();
        try (var input = WorkerWait.during(Kind.FILE_OPEN, () -> Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS))) {
            consume(input, digest, meter);
        } catch (ClosedByInterruptException interruptedRead) {
            Thread.interrupted();
            throw new InterruptedException("Source inspection interrupted");
        }
        checkInterrupted();
        meter.finish();
        checkInterrupted();
        if (!before.equals(FileIdentity.read(source))) {
            throw new IOException("The source changed while it was being read");
        }
        return new Fingerprint(before, HexFormat.of().formatHex(digest.digest()));
    }

    static void consume(InputStream input, MessageDigest digest, FingerprintMeter meter)
            throws IOException, InterruptedException {
        byte[] buffer = new byte[128 * 1024];
        int bytesRead;
        while ((bytesRead = WorkerWait.during(Kind.FILE_READ, () -> input.read(buffer))) != -1) {
            checkInterrupted();
            digest.update(buffer, 0, bytesRead);
            meter.read(bytesRead);
            checkInterrupted();
        }
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", impossible);
        }
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Conversion interrupted");
        }
    }

    private record Fingerprint(FileIdentity identity, String sha256) { }

    record FileIdentity(Object fileKey, FileTime creationTime, FileTime lastModifiedTime, long size) {
        static FileIdentity fromAttributes(BasicFileAttributes attributes, Object key) {
            return new FileIdentity(key, attributes.creationTime(), attributes.lastModifiedTime(), attributes.size());
        }

        cernunos.slimdeo.domain.batch.FileIdentity asObserved(Path realPath) {
            return new cernunos.slimdeo.domain.batch.FileIdentity(realPath, Optional.ofNullable(fileKey).map(Object::toString),
                    size, lastModifiedTime.toInstant(), creationTime.toInstant());
        }

        static FileIdentity read(Path file) throws IOException {
            return read(file, false);
        }

        static FileIdentity readForAnalysis(Path file) throws IOException {
            return read(file, true);
        }

        private static FileIdentity read(Path file, boolean analysis) throws IOException {
            var attributes = WorkerWait.during(Kind.FILE_METADATA,
                    () -> Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS));
            if (!attributes.isRegularFile() && WindowsCloudFiles.status(file) != WindowsCloudFiles.Status.LOCAL_CLOUD_FILE) {
                throw new IOException("The source must be a regular file");
            }
            var nativeId = analysis ? WindowsFileIdentity.read(file) : null;
            Object fileKey = nativeId == null ? attributes.fileKey() : nativeId;
            return fromAttributes(attributes, fileKey);
        }
    }
}
