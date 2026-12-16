// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import cernunos.slimdeo.application.conversion.ConvertAv1.Progress;
import cernunos.slimdeo.application.files.ReadProgress;

/** Keeps the observed launch attached to subsequent frame observations of the same attempt. */
final class AttemptProgress {
    private final int number;
    private final int maximum;
    private final Consumer<Progress> listener;
    private Optional<EncoderInvocation> invocation = Optional.empty();

    AttemptProgress(int number, int maximum, Consumer<Progress> listener) {
        this.number = number;
        this.maximum = maximum;
        this.listener = listener;
    }

    Consumer<ReadProgress> candidateRead(ConversionStage stage) {
        return read -> listener.accept(Progress.fingerprint(stage, OptionalInt.of(number),
                read.withPurpose(ReadProgress.Purpose.CANDIDATE)));
    }

    Progress snapshot(ConversionStage stage) {
        return snapshot(stage, OptionalDouble.empty());
    }

    private Progress snapshot(ConversionStage stage, OptionalDouble fraction) {
        return new Progress(stage, fraction, OptionalInt.of(number), Optional.empty(),
                Optional.of(new AttemptDetails(maximum, invocation)));
    }

    <T> T during(ConversionStage stage, EncoderObservation.Operation<T> operation)
            throws IOException, InterruptedException {
        return EncoderObservation.during(observed -> {
            if (!invocation.equals(Optional.of(observed))) {
                invocation = Optional.of(observed);
                listener.accept(snapshot(stage));
            }
        }, operation);
    }

    LongConsumer frames(ConversionStage stage, long totalFrames) {
        return new LongConsumer() {
            private long lastReported = -1;

            @Override
            public void accept(long frames) {
                if (frames >= 0 && frames <= totalFrames && frames > lastReported) {
                    lastReported = frames;
                    listener.accept(snapshot(stage, OptionalDouble.of((double) frames / totalFrames)));
                }
            }
        };
    }
}
