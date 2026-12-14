// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.Locale;
import cernunos.slimdeo.application.batch.BatchSavings;
import cernunos.slimdeo.application.batch.BatchSavings.Orientation;
import cernunos.slimdeo.application.batch.BatchSavings.Profile;
import cernunos.slimdeo.application.batch.BatchSavings.Summary;

final class BatchSavingsMessages {
    private static final BigDecimal MINIMUM_DISPLAYED = new BigDecimal("0.01");
    private final Messages messages;

    BatchSavingsMessages(Messages messages) {
        this.messages = messages;
    }

    String gain(Summary summary) {
        return summary.savingsFraction()
                .map(fraction -> messages.format("batch.results.savings", percentage(fraction), size(summary.savedBytes())))
                .orElseGet(() -> messages.text("batch.results.savingsUnavailable"));
    }

    String coverage(Summary summary) {
        return summary.measured() == summary.available() ? ""
                : messages.format("batch.results.savingsPartial", summary.measured(), summary.available());
    }

    String count(Summary summary) {
        return messages.format("batch.savings.count", summary.available(), summary.total());
    }

    String sizes(Summary summary) {
        return summary.measured() == 0 ? ""
                : messages.format("batch.savings.sizes", size(summary.sourceBytes()), size(summary.mkvBytes()));
    }

    String vmaf(Summary summary) {
        return messages.format("batch.savings.vmaf", summary.vmaf().map(this::vmafRange)
                .orElseGet(() -> messages.text("analysis.unavailable")));
    }

    String profile(Profile profile) {
        String codec = profile.codec().map(BatchSavingsMessages::codec)
                .orElseGet(() -> messages.text("batch.savings.unknownType"));
        return profile.orientation() == Orientation.UNSPECIFIED ? codec
                : messages.format("batch.savings.profile", codec, messages.text("batch.savings.orientation."
                        + profile.orientation().name().toLowerCase(Locale.ROOT)));
    }

    private String percentage(BigDecimal fraction) {
        BigDecimal points = fraction.movePointRight(2);
        return lessThanMinimum(points) ? messages.format("batch.savings.lessThan", messages.observedGain(MINIMUM_DISPLAYED))
                : messages.observedGain(points);
    }

    private String size(BigInteger bytes) {
        BigDecimal megabytes = new BigDecimal(bytes, 6);
        return lessThanMinimum(megabytes) ? messages.format("batch.savings.lessThan", megabytes(MINIMUM_DISPLAYED))
                : megabytes(megabytes);
    }

    private String megabytes(BigDecimal value) {
        return messages.format("batch.savings.megabytes", value);
    }

    private static boolean lessThanMinimum(BigDecimal value) {
        return value.signum() > 0 && value.compareTo(MINIMUM_DISPLAYED) < 0;
    }

    private String vmafRange(BatchSavings.ScoreRange range) {
        String min = score(range.min());
        String max = score(range.max());
        return min.equals(max) ? min : messages.format("batch.savings.range", min, max);
    }

    private String score(BigDecimal score) {
        return messages.formatScore(score.setScale(2, RoundingMode.HALF_UP), 2);
    }

    private static String codec(String codec) {
        return switch (codec) {
            case "h264" -> "H.264";
            case "hevc" -> "HEVC";
            case "mpeg2video" -> "MPEG-2";
            case "mpeg4" -> "MPEG-4";
            case "prores" -> "ProRes";
            default -> codec.toUpperCase(Locale.ROOT);
        };
    }
}
