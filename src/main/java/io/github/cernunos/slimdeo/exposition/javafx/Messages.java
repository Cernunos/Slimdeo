// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.math.RoundingMode;
import java.nio.file.FileAlreadyExistsException;
import java.text.MessageFormat;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Locale;
import java.util.ResourceBundle;
import io.github.cernunos.slimdeo.application.Av1ConversionResult;
import io.github.cernunos.slimdeo.application.ConversionPreflightException;
import io.github.cernunos.slimdeo.application.EncodingToolStatus;
import io.github.cernunos.slimdeo.application.UnsupportedSourceException;
import io.github.cernunos.slimdeo.application.VideoInspectionException;

/** Loads one language and lets ResourceBundle resolve the English fallback. */
final class Messages {
    private final Locale locale;
    private final ResourceBundle bundle;

    Messages(Locale locale) {
        this.locale = locale;
        bundle = ResourceBundle.getBundle("i18n.messages", locale,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
    }

    String text(String key) {
        return bundle.getString(key);
    }

    String format(String key, Object... arguments) {
        return new MessageFormat(text(key), locale).format(arguments);
    }

    String inspectionError(Throwable error) {
        if (error instanceof VideoInspectionException failure) {
            String explanation = text("error." + failure.reason().name());
            return failure.diagnostic().isBlank() ? explanation : explanation + "\n\n" + failure.diagnostic();
        }
        return text("error.unexpected");
    }

    String toolsStatus(EncodingToolStatus tools) {
        var lines = new ArrayList<String>();
        lines.add(format("tools.ffmpegVersion", tools.ffmpegVersion().orElseGet(() -> text("tools.notFound"))));
        lines.add(format("tools.ffprobeVersion", tools.ffprobeVersion().orElseGet(() -> text("tools.notFound"))));
        lines.add(format("tools.svtAv1", toolCapability(tools.ffmpegAvailable(), tools.svtAv1())));
        lines.add(format("tools.vmaf", toolCapability(tools.ffmpegAvailable(), tools.vmaf())));
        if (!tools.ffmpegAvailable() || tools.ffprobeVersion().isEmpty() || !tools.svtAv1() || !tools.vmaf()) {
            lines.add("");
            lines.add(text("tools.setupRequired"));
        }
        return String.join("\n", lines);
    }

    private String toolCapability(boolean checked, boolean available) {
        if (!checked) {
            return text("tools.notChecked");
        }
        return text(available ? "tools.present" : "tools.missing");
    }

    String toolsError(Throwable error) {
        return withDiagnostic(text("preflight.TOOL_CHECK_FAILED"), error);
    }

    String conversionResult(Av1ConversionResult result) {
        var lines = new ArrayList<String>();
        if (result.published()) {
            double saving = (result.sourceBytes() - result.candidateBytes()) / (double) result.sourceBytes();
            NumberFormat percent = NumberFormat.getPercentInstance(locale);
            percent.setMaximumFractionDigits(2);
            lines.add(format("conversion.result.published", result.destination().toString()));
            lines.add(format("conversion.result.gain", percent.format(saving)));
        } else {
            String reason = result.rejectionCode().map(code -> "conversion.rejection." + code)
                    .filter(bundle::containsKey).map(this::text).orElseGet(() -> text("conversion.rejection.unknown"));
            lines.add(format("conversion.result.rejected", reason));
        }
        lines.add(format("conversion.result.target", result.targetVmaf()));
        result.vmafScore().ifPresent(score -> {
            NumberFormat number = NumberFormat.getNumberInstance(locale);
            number.setMaximumFractionDigits(6);
            number.setRoundingMode(RoundingMode.DOWN);
            lines.add(format("conversion.result.vmaf", number.format(score)));
        });
        lines.add(format("conversion.result.sizes", result.sourceBytes(), result.candidateBytes()));
        lines.add(format("conversion.result.crf", result.crf()));
        if (result.cleanupWarning()) {
            lines.add(text("conversion.result.cleanupWarning"));
        }
        return String.join("\n", lines);
    }

    String conversionError(Throwable error) {
        if (error instanceof FileAlreadyExistsException) {
            return text("conversion.error.destinationExists");
        }
        if (error instanceof ConversionPreflightException failure) {
            if (failure.reason() == ConversionPreflightException.Reason.TOOL_CHECK_FAILED
                    && failure.getCause() != null) {
                return toolsError(failure.getCause());
            }
            return text("preflight." + failure.reason().name());
        }
        if (error instanceof UnsupportedSourceException) {
            return withDiagnostic(text("conversion.error.unsupportedSource"), error);
        }
        return withDiagnostic(text("conversion.error.unexpected"), error);
    }

    private static String withDiagnostic(String title, Throwable error) {
        String diagnostic = error.getMessage();
        if (diagnostic == null || diagnostic.isBlank()) {
            return title;
        }
        return title + "\n\n" + (diagnostic.length() > 400 ? diagnostic.substring(0, 400) + "…" : diagnostic);
    }
}
