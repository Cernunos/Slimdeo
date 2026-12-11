// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** A measured attempt, independent of the final outcome of its row. */
public record StoredAttempt(UUID batchId, int rowIndex, int targetVmaf, Instant recordedAt, EncodingToolStatus tools,
                            Optional<String> sourceSha256, Optional<VideoInfo> sourceInfo, EncodingAttempt attempt,
                            AudioMode audioMode) {
    public StoredAttempt(UUID batchId, int rowIndex, int targetVmaf, Instant recordedAt, EncodingToolStatus tools,
                         Optional<String> sourceSha256, Optional<VideoInfo> sourceInfo, EncodingAttempt attempt) {
        this(batchId, rowIndex, targetVmaf, recordedAt, tools, sourceSha256, sourceInfo, attempt, AudioMode.COPY);
    }
}
