// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.Serial;
import java.util.Objects;
import java.util.Optional;

/** A conversion error whose phase and reason can be kept in the saved batch. */
public final class ConversionFailure extends IOException {
    @Serial
    private static final long serialVersionUID = 1L;
    private static final String ISSUE_PREFIX = "FAILURE";

    public enum Reason { TIMEOUT, TOOL_CHECK_TIMEOUT, VIDEO_DECODE, MEDIA_TRACKS, CAMERA_ARCHIVE, PROCESSING }

    private final ConversionStage step;
    private final Reason reason;

    private ConversionFailure(ConversionStage step, Reason reason, IOException cause) {
        super(reason.name(), cause);
        this.step = Objects.requireNonNull(step);
        this.reason = reason;
    }

    public ConversionStage step() {
        return step;
    }

    public Reason reason() {
        return reason;
    }

    public String issueCode() {
        return ISSUE_PREFIX + ":" + step.name() + ":" + reason.name();
    }

    public static Optional<ConversionFailure> fromIssue(String code) {
        if (!code.startsWith(ISSUE_PREFIX + ":")) {
            return Optional.empty();
        }
        String[] parts = code.split(":", -1);
        if (parts.length != 3) {
            return Optional.empty();
        }
        try {
            return Optional.of(new ConversionFailure(ConversionStage.valueOf(parts[1]), Reason.valueOf(parts[2]), null));
        } catch (IllegalArgumentException unknown) {
            return Optional.empty();
        }
    }

    /** Attaches a media-specific reason before the application has identified the conversion step. */
    public static IOException operation(Reason reason, IOException failure) {
        if (failure instanceof UnsupportedSourceException || failure instanceof InterruptedIOException
                || failure instanceof WorkspaceFull
                || operationReason(failure).isPresent()) {
            return failure;
        }
        return new OperationFailure(reason, failure);
    }

    /** Marks a failed write with confirmed exhaustion of the workspace volume. */
    public static IOException fullWorkspace(IOException failure) {
        return new WorkspaceFull(failure);
    }

    static IOException inDestinationWorkspace(IOException failure) {
        if (isWorkspaceFull(failure)) {
            return new ConversionPreflightException(ConversionPreflightException.Reason.INSUFFICIENT_SPACE, failure);
        }
        return failure;
    }

    static boolean isWorkspaceFull(IOException failure) {
        return failure instanceof WorkspaceFull;
    }

    public static IOException inStep(ConversionStage step, IOException failure) {
        var known = operationReason(failure);
        if (failure instanceof ConversionPreflightException preflight) {
            if (preflight.reason() == ConversionPreflightException.Reason.TOOL_CHECK_FAILED
                    && known.filter(reason -> reason == Reason.TIMEOUT).isPresent()) {
                return new ConversionFailure(step, Reason.TOOL_CHECK_TIMEOUT, failure);
            }
            if (known.isEmpty()) {
                return failure;
            }
        }
        return new ConversionFailure(step, known.orElse(Reason.PROCESSING), failure);
    }

    public static boolean isTimeout(IOException failure) {
        return operationReason(failure).filter(reason -> reason == Reason.TIMEOUT).isPresent();
    }

    private static Optional<Reason> operationReason(IOException failure) {
        if (failure instanceof OperationFailure known) {
            return Optional.of(known.reason);
        }
        if (failure.getCause() instanceof OperationFailure known) {
            return Optional.of(known.reason);
        }
        return Optional.empty();
    }

    private static final class OperationFailure extends IOException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final Reason reason;

        private OperationFailure(Reason reason, IOException cause) {
            super(cause.getMessage(), cause);
            this.reason = Objects.requireNonNull(reason);
        }
    }

    private static final class WorkspaceFull extends IOException {
        @Serial
        private static final long serialVersionUID = 1L;

        private WorkspaceFull(IOException cause) {
            super(cause.getMessage(), cause);
        }
    }
}
