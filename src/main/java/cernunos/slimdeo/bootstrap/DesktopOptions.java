// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.bootstrap;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

record DesktopOptions(Locale locale, Optional<Path> stateDirectory, Optional<Path> windowReport,
                      Optional<Conversion> qualification, Optional<Path> purgeReport) {
    private static final Set<String> KEYS = Set.of("language", "state-dir", "smoke-window",
            "qualify-input", "qualify-output", "qualify-report", "qualify-lut", "qualify-target", "purge-local-data");

    record Conversion(Path input, Path output, Path report, Optional<Path> lut, int targetVmaf) {
        Conversion(Path input, Path output, Path report) {
            this(input, output, report, Optional.empty(), 95);
        }
    }

    static DesktopOptions parse(String[] arguments) {
        var named = new HashMap<String, String>();
        for (String argument : arguments) {
            int equals = argument.indexOf('=');
            if (!argument.startsWith("--") || equals <= 2 || equals == argument.length() - 1) {
                throw new IllegalArgumentException("Expected an option in the form --name=value");
            }
            String name = argument.substring(2, equals);
            if (named.putIfAbsent(name, argument.substring(equals + 1)) != null) {
                throw new IllegalArgumentException("Duplicate option: " + name);
            }
        }
        return from(named);
    }

    static DesktopOptions from(Map<String, String> named) {
        if (!KEYS.containsAll(named.keySet())) {
            throw new IllegalArgumentException("Unrecognised Slimdeo option");
        }
        Locale locale = Optional.ofNullable(named.get("language")).map(Locale::forLanguageTag)
                .orElseGet(() -> Locale.getDefault(Locale.Category.DISPLAY));
        if (locale.getLanguage().isEmpty()) {
            throw new IllegalArgumentException("Expected a language tag");
        }
        var state = path(named, "state-dir");
        var window = path(named, "smoke-window");
        var purge = path(named, "purge-local-data");
        var qualification = qualification(named);
        if ((window.isPresent() && (qualification.isPresent() || purge.isPresent()))
                || (qualification.isPresent() && purge.isPresent())) {
            throw new IllegalArgumentException("Select only one desktop verification or maintenance mode");
        }
        return new DesktopOptions(locale, state, window, qualification, purge);
    }

    private static Optional<Conversion> qualification(Map<String, String> named) {
        var input = path(named, "qualify-input");
        var output = path(named, "qualify-output");
        var report = path(named, "qualify-report");
        var lut = path(named, "qualify-lut");
        String target = named.get("qualify-target");
        if (input.isEmpty() && output.isEmpty() && report.isEmpty() && lut.isEmpty() && target == null) {
            return Optional.empty();
        }
        if (input.isEmpty() || output.isEmpty() || report.isEmpty()) {
            throw new IllegalArgumentException("Qualification requires input, output and report paths");
        }
        int points = target == null ? 95 : Integer.parseInt(target);
        return Optional.of(new Conversion(input.orElseThrow(), output.orElseThrow(), report.orElseThrow(), lut, points));
    }

    private static Optional<Path> path(Map<String, String> named, String option) {
        return Optional.ofNullable(named.get(option)).map(value -> {
            Path path = Path.of(value);
            if (!path.isAbsolute()) {
                throw new IllegalArgumentException("Expected an absolute path for --" + option);
            }
            return path.normalize();
        });
    }
}
