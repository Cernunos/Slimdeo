// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.List;
import java.util.OptionalInt;
import cernunos.slimdeo.application.conversion.EncoderInvocation.Encoder;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativeEncoderCommandTest {
    @Test
    void reportsOnlyExplicitNativeEncoderAndItsActualQualitySetting() {
        for (var encoder : List.of(Encoder.SVT_AV1, Encoder.LIBAOM_AV1)) {
            var invocation = NativeEncoderCommand.identify(List.of("ffmpeg", "-c:v", encoder.nativeName(), "-crf", "32")).orElseThrow();
            assertEquals(encoder, invocation.encoder());
            assertEquals(OptionalInt.of(32), invocation.qualitySetting());
        }
        var amf = NativeEncoderCommand.identify(List.of("ffmpeg", "-c:v", "av1_amf", "-rc", "cqp", "-qp_i", "160", "-qp_p", "160")).orElseThrow();
        assertEquals(Encoder.AMF, amf.encoder());
        assertEquals(OptionalInt.of(160), amf.qualitySetting());
    }

    @Test
    void doesNotInferAnEncoderOrAnAmbiguousNativeSetting() {
        assertTrue(NativeEncoderCommand.identify(List.of("ffmpeg", "-c:v", "copy")).isEmpty());
        assertTrue(NativeEncoderCommand.identify(List.of("ffmpeg", "-c:v", "libsvtav1", "-c:v", "av1_amf")).isEmpty());
        assertTrue(NativeEncoderCommand.identify(List.of("ffmpeg", "-c:v", "libsvtav1", "-crf", "90")).orElseThrow().qualitySetting().isEmpty());
        assertTrue(NativeEncoderCommand.identify(List.of("ffmpeg", "-c:v", "av1_amf", "-rc", "cqp", "-qp_i", "160", "-qp_p", "150")).orElseThrow().qualitySetting().isEmpty());
    }
}
