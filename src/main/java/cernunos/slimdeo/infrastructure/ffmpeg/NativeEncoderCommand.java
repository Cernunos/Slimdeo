// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import cernunos.slimdeo.application.conversion.EncoderInvocation;
import cernunos.slimdeo.application.conversion.EncoderInvocation.Encoder;
import cernunos.slimdeo.application.conversion.EncoderObservation;

/** Extracts only allowlisted facts from the effective argument vector after a process has started. */
final class NativeEncoderCommand {
    private NativeEncoderCommand() { }

    static void reportStarted(List<String> command) {
        if (EncoderObservation.active()) {
            identify(command).ifPresent(EncoderObservation::launched);
        }
    }

    static Optional<EncoderInvocation> identify(List<String> command) {
        var encoder = option(command, "-c:v").flatMap(name -> {
            for (var candidate : Encoder.values()) {
                if (candidate.nativeName().equals(name)) {
                    return Optional.of(candidate);
                }
            }
            return Optional.empty();
        });
        return encoder.map(value -> new EncoderInvocation(value, setting(command, value)));
    }

    private static OptionalInt setting(List<String> command, Encoder encoder) {
        if (encoder == Encoder.AMF) {
            var intra = option(command, "-qp_i");
            return intra.equals(option(command, "-qp_p")) && option(command, "-rc").filter("cqp"::equals).isPresent()
                    ? numeric(intra, encoder.maximumSetting()) : OptionalInt.empty();
        }
        return numeric(option(command, "-crf"), encoder.maximumSetting());
    }

    private static OptionalInt numeric(Optional<String> value, int maximum) {
        try {
            int number = Integer.parseInt(value.orElse(""));
            return number >= 0 && number <= maximum ? OptionalInt.of(number) : OptionalInt.empty();
        } catch (NumberFormatException unavailable) {
            return OptionalInt.empty();
        }
    }

    private static Optional<String> option(List<String> command, String key) {
        int index = command.indexOf(key);
        return index >= 0 && index + 1 < command.size() && index == command.lastIndexOf(key)
                ? Optional.of(command.get(index + 1)) : Optional.empty();
    }
}
