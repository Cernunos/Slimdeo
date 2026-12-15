// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.util.Objects;
import java.util.OptionalInt;

/** A launched AV1 command, not evidence that the hardware initialized or the encode succeeded. */
public record EncoderInvocation(Encoder encoder, OptionalInt qualitySetting) {
    public EncoderInvocation {
        Objects.requireNonNull(encoder);
        Objects.requireNonNull(qualitySetting);
        if (qualitySetting.isPresent() && (qualitySetting.getAsInt() < 0 || qualitySetting.getAsInt() > encoder.maximum)) {
            throw new IllegalArgumentException("Invalid native encoder setting");
        }
    }

    public enum Encoder {
        SVT_AV1("libsvtav1", "CRF", 63), LIBAOM_AV1("libaom-av1", "CRF", 63), AMF("av1_amf", "Q index", 255);

        private final String nativeName;
        private final String settingName;
        private final int maximum;

        Encoder(String nativeName, String settingName, int maximum) {
            this.nativeName = nativeName;
            this.settingName = settingName;
            this.maximum = maximum;
        }

        public String nativeName() { return nativeName; }
        public String settingName() { return settingName; }
        public int maximumSetting() { return maximum; }
    }
}
