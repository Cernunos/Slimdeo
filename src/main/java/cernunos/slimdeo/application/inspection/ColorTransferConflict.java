// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.inspection;

import java.util.Objects;

/** Independently observed MP4 and bitstream declarations for the verified SDR conflict. */
public record ColorTransferConflict(Transfer container, Transfer bitstream) {
    public ColorTransferConflict {
        Objects.requireNonNull(container);
        Objects.requireNonNull(bitstream);
        if (container == bitstream) {
            throw new IllegalArgumentException("A transfer conflict requires two different declarations.");
        }
    }

    public enum Transfer {
        BT709(1, "bt709", "BT.709"),
        SRGB(13, "iec61966-2-1", "IEC 61966-2-1 (sRGB)");

        private final int cicp;
        private final String code;
        private final String label;

        Transfer(int cicp, String code, String label) {
            this.cicp = cicp;
            this.code = code;
            this.label = label;
        }

        public int cicp() {
            return cicp;
        }

        public String code() {
            return code;
        }

        public String label() {
            return label;
        }
    }
}
