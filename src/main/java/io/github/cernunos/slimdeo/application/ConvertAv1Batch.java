// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import io.github.cernunos.slimdeo.application.BatchPlan.Entry;
import io.github.cernunos.slimdeo.application.ConversionPreflightException.Reason;
import io.github.cernunos.slimdeo.domain.QualityTarget;

/** Executes the ready entries of an approved batch plan, one video at a time. */
public final class ConvertAv1Batch {
    public enum State { RUNNING, PUBLISHED, REJECTED, CONFLICT, FAILED, INTERRUPTED, NOT_RUN }

    /**
     * The index refers to the original plan, including blocked entries. A running update carries the
     * current step. Terminal updates may carry a verified result or a reason for failure.
     */
    public record Update(int index, State state, Optional<ConvertAv1.Step> step,
                         Optional<Av1ConversionResult> result, Optional<IOException> error) {
        private static Update step(int index, ConvertAv1.Step step) {
            return new Update(index, State.RUNNING, Optional.of(step), Optional.empty(), Optional.empty());
        }

        private static Update result(int index, Av1ConversionResult result) {
            var state = result.published() ? State.PUBLISHED : State.REJECTED;
            return new Update(index, state, Optional.empty(), Optional.of(result), Optional.empty());
        }

        private static Update error(int index, State state, IOException error) {
            return new Update(index, state, Optional.empty(), Optional.empty(), Optional.of(error));
        }

        private static Update stopped(int index, State state) {
            return new Update(index, state, Optional.empty(), Optional.empty(), Optional.empty());
        }
    }

    private final ConvertAv1 converter;
    private final BatchFiles files;

    public ConvertAv1Batch(ConvertAv1 converter, BatchFiles files) {
        this.converter = converter;
        this.files = files;
    }

    public List<Integer> supportedTargets() {
        return converter.supportedTargets();
    }

    /** Reports progress synchronously. Interrupting the calling thread stops the batch after cleanup. */
    public void run(BatchPlan plan, int vmafTarget, Consumer<Update> updates) {
        QualityTarget.forPoints(vmafTarget);
        boolean toolsChecked = false;
        ConversionPreflightException toolFailure = null;
        for (int index = 0; index < plan.entries().size(); index++) {
            Entry entry = plan.entries().get(index);
            if (!entry.ready()) {
                continue;
            }
            if (Thread.currentThread().isInterrupted()) {
                updates.accept(Update.stopped(index, State.NOT_RUN));
                continue;
            }
            if (toolFailure != null) {
                updates.accept(Update.error(index, State.FAILED, toolFailure));
                continue;
            }
            updates.accept(Update.step(index, ConvertAv1.Step.VALIDATING));
            try {
                if (!toolsChecked) {
                    try {
                        converter.validateTools();
                    } catch (ConversionPreflightException failure) {
                        toolFailure = failure;
                        throw failure;
                    }
                    toolsChecked = true;
                }
                var result = convert(entry, vmafTarget, index, updates);
                updates.accept(Update.result(index, result));
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                updates.accept(Update.stopped(index, State.INTERRUPTED));
            } catch (FileAlreadyExistsException conflict) {
                updates.accept(Update.error(index, State.CONFLICT, conflict));
            } catch (UnsupportedSourceException unsupported) {
                updates.accept(Update.error(index, State.REJECTED, unsupported));
            } catch (IOException failure) {
                updates.accept(Update.error(index, State.FAILED, failure));
            }
        }
    }

    private Av1ConversionResult convert(Entry entry, int vmafTarget, int index, Consumer<Update> updates)
            throws IOException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("Batch interrupted");
        }
        if (!files.sourceIdentity(entry.source()).equals(entry.sourceIdentity())) {
            throw new ConversionPreflightException(Reason.SOURCE_CHANGED);
        }
        var destination = entry.destination().orElseThrow();
        files.prepareOutput(entry.outputRoot().orElseThrow(), destination);
        var source = entry.sourceIdentity().orElseThrow().canonicalPath();
        return converter.convertAfterToolCheck(source, destination, vmafTarget, step -> {
            if (step != ConvertAv1.Step.VALIDATING) {
                updates.accept(Update.step(index, step));
            }
        });
    }
}
