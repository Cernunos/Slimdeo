// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.util.function.Consumer;

/** Lexically scoped, job-thread-only observation of native encoder launches. No process-global listener. */
public final class EncoderObservation {
    private static final ScopedValue<Consumer<EncoderInvocation>> OBSERVER = ScopedValue.newInstance();

    private EncoderObservation() { }

    @FunctionalInterface
    public interface Operation<T> {
        T run() throws IOException, InterruptedException;
    }

    public static <T> T during(Consumer<EncoderInvocation> observer, Operation<T> operation)
            throws IOException, InterruptedException {
        try {
            return ScopedValue.where(OBSERVER, observer).call(operation::run);
        } catch (IOException | InterruptedException | RuntimeException failure) {
            throw failure;
        } catch (Exception impossible) {
            throw new IllegalStateException("Unexpected checked exception from encoder operation", impossible);
        }
    }

    public static boolean active() {
        return OBSERVER.isBound();
    }

    public static void launched(EncoderInvocation invocation) {
        if (OBSERVER.isBound()) {
            OBSERVER.get().accept(invocation);
        }
    }
}
