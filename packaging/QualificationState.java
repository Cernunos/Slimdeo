// SPDX-License-Identifier: AGPL-3.0-only

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import io.github.cernunos.slimdeo.application.BatchHistory;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchStore;
import io.github.cernunos.slimdeo.infrastructure.files.LocalLanguagePreferences;
import io.github.cernunos.slimdeo.infrastructure.files.LocalSleepPreference;

/** Prepare and reread the reinstall fixture via the installed app's persistence API. */
class QualificationState {
    private static final Locale POLISH = Locale.forLanguageTag("pl");

    public static void main(String[] args) throws IOException {
        var state = Path.of(args[0]);
        var language = new LocalLanguagePreferences(Optional.of(state));
        var sleep = new LocalSleepPreference(Optional.of(state));
        switch (args[1]) {
            case "seed" -> {
                language.save(Optional.of(POLISH));
                sleep.save(true);
            }
            case "verify" -> {
                if (!language.read().equals(Optional.of(POLISH)) || !sleep.enabled()) {
                    throw new AssertionError("The reinstalled version lost its saved preferences");
                }
            }
            default -> throw new IllegalArgumentException("Expected seed or verify");
        }

        var expected = Arrays.stream(args, 2, args.length).map(UUID::fromString).collect(Collectors.toSet());
        try (var store = new LocalBatchStore(state).open()) {
            var actual = store.history().stream().map(BatchHistory.Entry::id).collect(Collectors.toSet());
            if (!actual.equals(expected)) {
                throw new AssertionError("Expected archived report IDs " + expected + ", got " + actual);
            }
        }
    }
}
