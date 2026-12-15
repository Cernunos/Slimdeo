// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;
import cernunos.slimdeo.application.conversion.Av1ConversionResult;
import cernunos.slimdeo.application.conversion.AttemptDetails;
import cernunos.slimdeo.application.conversion.ConversionFailure;
import cernunos.slimdeo.application.conversion.ConversionPreflightException;
import cernunos.slimdeo.application.conversion.ConversionPreflightException.Reason;
import cernunos.slimdeo.application.conversion.ConversionStage;
import cernunos.slimdeo.application.conversion.ConvertAv1;
import cernunos.slimdeo.application.conversion.EncodingToolStatus;
import cernunos.slimdeo.application.conversion.ReadProgress;
import cernunos.slimdeo.application.conversion.UnsupportedSourceException;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.application.files.BatchFiles.PublishedOutputStatus;
import cernunos.slimdeo.domain.batch.BatchPlan;
import cernunos.slimdeo.domain.batch.BatchPlan.Entry;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.BatchRecipe;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

/** Executes the ready entries of an approved batch plan, one video at a time. */
public final class ConvertAv1Batch {
    public enum State { RUNNING, PUBLISHED, REJECTED, CONFLICT, FAILED, INTERRUPTED, NOT_RUN }

    /**
     * The index refers to the original plan, including blocked entries. A running update carries the
     * current step, its measured fraction when available, and the number of the current attempt.
     * Terminal updates may carry a verified result or a reason for failure.
     * The current availability of a published file is independent of its recorded result.
     */
    public record Update(int index, State state, Optional<ConversionStage> step,
                         Optional<Av1ConversionResult> result, Optional<IOException> error,
                         OptionalDouble progress, OptionalInt attempt, Optional<PublishedOutputStatus> outputStatus,
                         Optional<ReadProgress> fingerprint, Optional<AttemptDetails> attemptDetails,
                         Optional<ExecutionTiming> timing) {
        public Update(int index, State state, Optional<ConversionStage> step,
                      Optional<Av1ConversionResult> result, Optional<IOException> error,
                      OptionalDouble progress, OptionalInt attempt, Optional<PublishedOutputStatus> outputStatus,
                      Optional<ReadProgress> fingerprint, Optional<AttemptDetails> attemptDetails) {
            this(index, state, step, result, error, progress, attempt, outputStatus, fingerprint, attemptDetails, Optional.empty());
        }

        public Update withTiming(ExecutionTiming observation) {
            return new Update(index, state, step, result, error, progress, attempt, outputStatus, fingerprint,
                    attemptDetails, Optional.of(observation));
        }
        public Update(int index, State state, Optional<ConversionStage> step,
                      Optional<Av1ConversionResult> result, Optional<IOException> error,
                      OptionalDouble progress, OptionalInt attempt, Optional<PublishedOutputStatus> outputStatus,
                      Optional<ReadProgress> fingerprint) {
            this(index, state, step, result, error, progress, attempt, outputStatus, fingerprint, Optional.empty());
        }
        public Update(int index, State state, Optional<ConversionStage> step,
                      Optional<Av1ConversionResult> result, Optional<IOException> error,
                      OptionalDouble progress, OptionalInt attempt, Optional<PublishedOutputStatus> outputStatus) {
            this(index, state, step, result, error, progress, attempt, outputStatus, Optional.empty());
        }
        public Update(int index, State state, Optional<ConversionStage> step,
                      Optional<Av1ConversionResult> result, Optional<IOException> error) {
            this(index, state, step, result, error, OptionalDouble.empty(), OptionalInt.empty());
        }

        public Update(int index, State state, Optional<ConversionStage> step,
                      Optional<Av1ConversionResult> result, Optional<IOException> error,
                      OptionalDouble progress, OptionalInt attempt) {
            this(index, state, step, result, error, progress, attempt, Optional.empty());
        }

        public Update {
            Objects.requireNonNull(outputStatus);
            Objects.requireNonNull(fingerprint);
            Objects.requireNonNull(attemptDetails);
            Objects.requireNonNull(timing);
            if (state != State.PUBLISHED && outputStatus.isPresent()) {
                throw new IllegalArgumentException("Only a published row has a published output status");
            }
        }

        private static Update step(int index, ConversionStage step) {
            return new Update(index, State.RUNNING, Optional.of(step), Optional.empty(), Optional.empty());
        }

        private static Update progress(int index, ConvertAv1.Progress update) {
            return new Update(index, State.RUNNING, Optional.of(update.step()), Optional.empty(), Optional.empty(),
                    update.fraction(), update.attempt(), Optional.empty(), update.fingerprint(), update.attemptDetails());
        }

        private static Update result(int index, Av1ConversionResult result) {
            var state = result.published() ? State.PUBLISHED : State.REJECTED;
            var status = result.published() ? Optional.of(PublishedOutputStatus.MATCHES)
                    : Optional.<PublishedOutputStatus>empty();
            return new Update(index, state, Optional.empty(), Optional.of(result), Optional.empty(),
                    OptionalDouble.empty(), OptionalInt.empty(), status);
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

    interface Recording {
        default void started(int index) throws IOException {
        }

        default ConvertAv1.Observer observe(int index, Path source, EncodingToolStatus tools)
                throws IOException, InterruptedException {
            return new ConvertAv1.Observer() { };
        }

        default void finished(Update update) throws IOException {
        }
    }

    @FunctionalInterface
    interface Schedule {
        OptionalInt next() throws IOException;
    }

    public ConvertAv1Batch(ConvertAv1 converter, BatchFiles files) {
        this.converter = converter;
        this.files = files;
    }

    public List<Integer> supportedTargets() {
        return converter.supportedTargets();
    }

    void recoverWorkspace() throws IOException, InterruptedException {
        converter.recoverWorkspace();
    }

    boolean hasUsableTools() throws InterruptedException {
        try {
            converter.validateTools();
            return true;
        } catch (ConversionPreflightException unavailable) {
            return false;
        }
    }

    /** Reports progress synchronously. Interrupting the calling thread stops the batch after cleanup. */
    public void run(BatchPlan plan, int vmafTarget, Consumer<Update> updates) {
        try {
            run(plan, vmafTarget, AudioMode.COPY, index -> true, updates, new Recording() { });
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    void run(BatchPlan plan, int vmafTarget, AudioMode audioMode, IntPredicate eligible, Consumer<Update> updates,
             Recording recording) throws IOException {
        run(plan, vmafTarget, audioMode, VideoTreatment.PRESERVE, eligible, updates, recording);
    }

    void run(BatchPlan plan, int vmafTarget, AudioMode audioMode, VideoTreatment treatment, IntPredicate eligible,
             Consumer<Update> updates, Recording recording) throws IOException {
        var order = IntStream.range(0, plan.entries().size())
                .filter(index -> plan.entries().get(index).ready() && eligible.test(index)).iterator();
        run(plan, new BatchRecipe(vmafTarget, audioMode, treatment),
                () -> order.hasNext() ? OptionalInt.of(order.nextInt()) : OptionalInt.empty(), updates, recording);
    }

    void run(BatchPlan plan, BatchRecipe defaultRecipe, Schedule schedule, Consumer<Update> updates,
             Recording recording) throws IOException {
        EncodingToolStatus tools = null;
        ConversionPreflightException toolFailure = null;
        for (var next = schedule.next(); next.isPresent(); next = schedule.next()) {
            int index = next.orElseThrow();
            Entry entry = plan.entries().get(index);
            if (Thread.currentThread().isInterrupted()) {
                updates.accept(Update.stopped(index, State.NOT_RUN));
                continue;
            }
            if (toolFailure != null) {
                finish(Update.error(index, State.FAILED,
                        ConversionFailure.inStep(ConversionStage.VALIDATING, toolFailure)), updates, recording);
                continue;
            }
            recording.started(index);
            updates.accept(Update.step(index, ConversionStage.VALIDATING));
            var progress = new RowProgress(index, updates);
            Update terminal;
            try {
                if (tools == null) {
                    try {
                        tools = converter.validateTools();
                    } catch (ConversionPreflightException failure) {
                        toolFailure = failure;
                        throw failure;
                    }
                }
                terminal = Update.result(index, convert(entry, entry.recipeOr(defaultRecipe), progress, recording,
                        tools));
            } catch (BatchStoreException failure) {
                throw failure;
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                terminal = Update.stopped(index, State.INTERRUPTED);
            } catch (FileAlreadyExistsException conflict) {
                terminal = Update.error(index, State.CONFLICT, conflict);
            } catch (UnsupportedSourceException unsupported) {
                terminal = Update.error(index, State.REJECTED, unsupported);
            } catch (IOException failure) {
                terminal = Update.error(index, State.FAILED, ConversionFailure.inStep(progress.step, failure));
            }
            finish(terminal, updates, recording);
        }
    }

    private static void finish(Update update, Consumer<Update> updates, Recording recording) throws IOException {
        recording.finished(update);
        updates.accept(update);
    }

    private Av1ConversionResult convert(Entry entry, BatchRecipe recipe,
                                        RowProgress progress, Recording recording, EncodingToolStatus tools)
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
        return converter.convertAfterToolCheck(source, destination, recipe.targetVmaf(), recipe.audioMode(),
                recipe.videoTreatment(), progress::report, recording.observe(progress.index, source, tools), tools);
    }

    private static final class RowProgress {
        private final int index;
        private final Consumer<Update> updates;
        private ConversionStage step = ConversionStage.VALIDATING;
        private boolean reading;

        private RowProgress(int index, Consumer<Update> updates) {
            this.index = index;
            this.updates = updates;
        }

        private void report(ConvertAv1.Progress update) {
            step = update.step();
            boolean wasReading = reading;
            reading = update.fingerprint().isPresent();
            if (step != ConversionStage.VALIDATING || reading || wasReading) {
                updates.accept(Update.progress(index, update));
            }
        }
    }
}
