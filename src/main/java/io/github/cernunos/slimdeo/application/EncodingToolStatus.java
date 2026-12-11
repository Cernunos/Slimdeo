// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

/** Whether FFmpeg launches and exposes the AV1 encoder and quality filter used by Slimdeo. */
public record EncodingToolStatus(boolean available, boolean svtAv1, boolean vmaf) {
}
