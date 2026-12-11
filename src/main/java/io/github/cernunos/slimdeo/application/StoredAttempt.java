// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** A measured attempt with its approved audio and rendering choices. */
public record StoredAttempt(UUID batchId, int rowIndex, int targetVmaf, Instant recordedAt, EncodingToolStatus tools,
                            Optional<String> sourceSha256, Optional<VideoInfo> sourceInfo, EncodingAttempt attempt,
                            AudioMode audioMode, boolean lutApplied) {
    public StoredAttempt(UUID batchId, int rowIndex, int targetVmaf, Instant recordedAt, EncodingToolStatus tools,
                         Optional<String> sourceSha256, Optional<VideoInfo> sourceInfo, EncodingAttempt attempt,
                         AudioMode audioMode) {
        this(batchId, rowIndex, targetVmaf, recordedAt, tools, sourceSha256, sourceInfo, attempt, audioMode, false);
    }

    public StoredAttempt(UUID batchId, int rowIndex, int targetVmaf, Instant recordedAt, EncodingToolStatus tools,
                         Optional<String> sourceSha256, Optional<VideoInfo> sourceInfo, EncodingAttempt attempt) {
        this(batchId, rowIndex, targetVmaf, recordedAt, tools, sourceSha256, sourceInfo, attempt, AudioMode.COPY, false);
    }
}
