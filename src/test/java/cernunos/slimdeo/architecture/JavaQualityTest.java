// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.architecture;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import cernunos.slimdeo.architecture.JavaSourceMetrics.Key;
import cernunos.slimdeo.architecture.JavaSourceMetrics.Measurement;
import cernunos.slimdeo.architecture.JavaSourceMetrics.Metric;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaQualityTest {
    private static final Path BASELINE = Path.of("src", "test", "resources", "java-quality-baseline.tsv");
    private static final Path REPORT = Path.of("target", "java-quality.tsv");

    @Test
    void productionCodeStaysWithinItsComplexityAndSizeLimits() throws IOException {
        var measurements = JavaSourceMetrics.read(Path.of("src", "main", "java"));
        var report = new ArrayList<String>();
        report.add("metric\tvalue\tsymbol\tlocation");
        measurements.stream().map(Measurement::reportLine).forEach(report::add);
        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, String.join("\n", report) + "\n", StandardCharsets.UTF_8);

        var problems = regressions(measurements, readBaseline());
        assertTrue(problems.isEmpty(), () -> "Java quality limits exceeded. See " + REPORT + " and docs/qualite-java.md\n"
                + String.join("\n", problems));
    }

    @Test
    void understandsGuardsRecordsLambdasAndSeparateAnonymousTypes(@TempDir Path sources) throws IOException {
        Files.writeString(sources.resolve("Fixture.java"), """
                package fixture;
                record Fixture(int number) {
                    Fixture { if (number < 0) throw new IllegalArgumentException(); }
                    int choose(Object value, boolean flag) {
                        return switch (value) {
                            case String text when !text.isBlank() && flag -> 1;
                            case Integer _, Long _ -> 2;
                            default -> 0;
                        };
                    }
                    void install() {
                        var lambda = (Runnable) () -> { if (number > 1 || number < 0) return; };
                        var anonymous = new Runnable() {
                            public void run() { if (number > 0) return; }
                        };
                    }
                }
                """);
        var measurements = JavaSourceMetrics.read(sources);
        assertEquals(2, value(measurements, Metric.COMPLEXITY, "fixture.Fixture#<init>(int)"));
        assertEquals(5, value(measurements, Metric.COMPLEXITY, "fixture.Fixture#choose(Object,boolean)"));
        assertEquals(3, value(measurements, Metric.COMPLEXITY, "fixture.Fixture#install()"));
        assertEquals(2, value(measurements, Metric.COMPLEXITY, "fixture.Fixture$1#run()"));
        assertEquals(7, value(measurements, Metric.METHOD_LINES, "fixture.Fixture#choose(Object,boolean)"));
        assertEquals(3, value(measurements, Metric.TYPE_METHODS, "fixture.Fixture"));
        assertEquals(1, value(measurements, Metric.TYPE_METHODS, "fixture.Fixture$1"));
    }

    @Test
    void existingDebtHasAnExactCeilingAndDoesNotExemptNewDeclarations() {
        var existing = new Key(Metric.COMPLEXITY, "Example#existing()");
        var added = new Key(Metric.COMPLEXITY, "Example#added()");
        var type = new Key(Metric.TYPE_LINES, "Example");
        var newType = new Key(Metric.TYPE_METHODS, "Example$New");
        Map<Key, Integer> baseline = Map.of(existing, 16, type, 424);
        assertTrue(regressions(List.of(measurement(existing, 16), measurement(added, 12),
                measurement(type, 424)), baseline).isEmpty());

        var violations = regressions(List.of(measurement(existing, 17), measurement(added, 13),
                measurement(type, 425), measurement(newType, 36)), baseline);
        assertEquals(4, violations.size());
        assertTrue(violations.get(0).contains("17 > 16"));
        assertTrue(violations.get(1).contains("13 > 12"));
        assertTrue(violations.get(2).contains("425 > 424"));
        assertTrue(violations.get(3).contains("36 > 35"));
    }

    private static int value(List<Measurement> measurements, Metric metric, String symbol) {
        var key = new Key(metric, symbol);
        return measurements.stream().filter(item -> item.key().equals(key)).findFirst().orElseThrow().value();
    }

    private static Measurement measurement(Key key, int value) {
        return new Measurement(key, value, Path.of("Example.java"), 1);
    }

    private static Map<Key, Integer> readBaseline() throws IOException {
        var allowed = new LinkedHashMap<Key, Integer>();
        for (String line : Files.readAllLines(BASELINE, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] columns = line.split("\t", -1);
            assertEquals(3, columns.length, () -> "Invalid baseline row: " + line);
            var metric = Metric.valueOf(columns[0]);
            int limit = Integer.parseInt(columns[1]);
            assertTrue(limit > metric.threshold, () -> "Baseline only lists existing excesses: " + line);
            var key = new Key(metric, columns[2]);
            assertNull(allowed.putIfAbsent(key, limit), () -> "Duplicate baseline row: " + line);
        }
        return allowed;
    }

    private static List<String> regressions(List<Measurement> measurements, Map<Key, Integer> baseline) {
        var problems = new ArrayList<String>();
        for (var measurement : measurements) {
            var key = measurement.key();
            int limit = baseline.getOrDefault(key, key.metric().threshold);
            if (measurement.value() > limit) {
                problems.add(measurement.reportLine() + " (" + measurement.value() + " > " + limit + ")");
            }
        }
        return problems;
    }
}
