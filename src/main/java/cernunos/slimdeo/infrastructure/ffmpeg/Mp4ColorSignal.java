// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

/** CICP values from an MP4 sample entry or the bitstream stored in it. */
record Mp4ColorSignal(int primaries, int transfer, int matrix, boolean fullRange) {
    boolean hasBt709PrimariesAndMatrix() {
        return primaries == 1 && matrix == 1;
    }
}
