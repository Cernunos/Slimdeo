// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import cernunos.slimdeo.application.files.ReadProgress;
import cernunos.slimdeo.domain.batch.FileIdentity;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;

public interface ConversionWorkspace {
    Staging open(Path source, Path destination) throws IOException, InterruptedException;

    /** Observes the actual source fingerprint read when the adapter supports it. */
    default Staging open(Path source, Path destination, Consumer<ReadProgress> progress)
            throws IOException, InterruptedException {
        return open(source, destination);
    }

    /** Reclaims only conversion scratch space that the adapter can prove is abandoned. */
    default void recover() throws IOException, InterruptedException {
    }

    /** Opens private scratch space for analysis without preparing or creating a destination. */
    default SourceStaging openAnalysis(Path source) throws IOException, InterruptedException {
        throw new IOException("This workspace does not support analysis without a destination");
    }

    interface SourceStaging extends AutoCloseable {
        Path directory();

        default Optional<String> sourceSha256() {
            return Optional.empty();
        }

        void checkSource() throws IOException, InterruptedException;

        default void checkSource(Consumer<ReadProgress> progress) throws IOException, InterruptedException {
            checkSource();
        }

        /** Checks for identity changes without reading the full source again, when supported. */
        default void checkSourceIdentity() throws IOException, InterruptedException {
        }

        /** A best-effort snapshot of logical file sizes in the private work directory. */
        default OptionalLong temporaryBytes() {
            return OptionalLong.empty();
        }

        @Override
        void close() throws IOException;
    }

    interface Staging extends SourceStaging {
        /** The identity captured by the same source observation that produced sourceSha256, never a later path lookup. */
        default Optional<FileIdentity> observedSourceIdentity() {
            return Optional.empty();
        }

        CandidateFingerprint fingerprintCandidate(Path candidate, Consumer<ReadProgress> progress)
                throws IOException, InterruptedException;

        /** Creates the destination without replacing it, after the caller has revalidated the candidate bytes. */
        void publish(CandidateFingerprint expected) throws IOException, InterruptedException;

        void discard(Path candidate) throws IOException;
    }

    /** A stable observation of an owned candidate and the SHA-256 of its full contents. */
    record CandidateFingerprint(FileIdentity identity, String sha256) {
        public CandidateFingerprint {
            Objects.requireNonNull(identity);
            if (!sha256.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Expected a SHA-256 candidate fingerprint");
            }
        }
    }
}
