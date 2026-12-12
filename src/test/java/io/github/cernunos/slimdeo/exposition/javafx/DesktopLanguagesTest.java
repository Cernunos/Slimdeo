// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DesktopLanguagesTest {
    private static final Path CATALOGS = Path.of("src/main/resources/i18n");
    private static final Path ENGLISH = CATALOGS.resolve("messages.properties");
    private static final Pattern ARGUMENT = Pattern.compile("\\{(\\d+)\\s*(?:,\\s*([a-z]+))?\\s*[,}]");
    private static final Set<String> RELEASE_LANGUAGES =
            Set.of("en", "de", "fr", "it", "es", "pl", "nl", "ro", "hu", "cs", "zh-CN", "hi");

    private record Argument(int index, String format) {
    }

    @Test
    void listsAllReleaseLanguagesInThePreferences() {
        var choices = DesktopLanguages.available().stream().map(Locale::toLanguageTag).collect(Collectors.toSet());
        assertTrue(choices.containsAll(RELEASE_LANGUAGES), () -> "Missing supported languages in " + choices);
    }

    @ParameterizedTest
    @CsvSource({"fr-CA, fr", "es-MX, es", "hi-IN, hi", "de-CH, de", "it-CH, it", "nl-BE, nl", "ro-MD, ro",
            "pl-PL, pl", "cs-CZ, cs", "hu-HU, hu"})
    void prefersAnExactCatalogThenUsesTheBaseLanguage(String tag, String fallbackTag) {
        Locale requested = Locale.forLanguageTag(tag);
        Locale expected = DesktopLanguages.available().contains(requested) ? requested : Locale.forLanguageTag(fallbackTag);
        assertEquals(expected, DesktopLanguages.resolved(requested));
    }

    @Test
    void usesEnglishWhenNoCatalogMatches() {
        assertEquals(Locale.ENGLISH, DesktopLanguages.resolved(Locale.forLanguageTag("qab")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"zh", "zh-Hans"})
    void resolvesChineseAliasesToSimplifiedChinese(String tag) {
        Locale resolved = DesktopLanguages.resolved(Locale.forLanguageTag(tag));
        assertTrue(resolved.equals(Locale.CHINESE) || resolved.equals(Locale.SIMPLIFIED_CHINESE)
                        || resolved.getLanguage().equals("zh") && resolved.getScript().equals("Hans"),
                () -> tag + " resolved to " + resolved.toLanguageTag());
    }

    @ParameterizedTest
    @ValueSource(strings = {"zh-TW", "zh-Hant-CN"})
    void traditionalChineseDoesNotUseTheSimplifiedCatalog(String requested) {
        assertNotEquals(Locale.SIMPLIFIED_CHINESE, DesktopLanguages.resolved(Locale.forLanguageTag(requested)));
    }

    @Test
    void recognizesAContributedCatalogWithoutChangingTheLanguageList() {
        Locale danish = Locale.forLanguageTag("da");
        assertTrue(DesktopLanguages.available().contains(danish));
        var messages = new Messages(danish);
        assertEquals("Undersøg en video…", messages.text("action.chooseVideo"));
        assertEquals("Choose a video to inspect", messages.text("dialog.chooseVideo"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("translatedCatalogs")
    void everyProductionCatalogCoversTheEnglishKeysAndPreservesFormatArguments(Path source) throws IOException {
        Properties english = catalog(ENGLISH);
        Properties translated = catalog(source);
        String suffix = source.getFileName().toString().replaceFirst("^messages_", "").replaceFirst("\\.properties$", "");
        Locale locale = Locale.forLanguageTag(suffix.replace('_', '-'));
        assertFalse(locale.getLanguage().isEmpty(), () -> "Invalid language in file name " + source);
        assertTrue(DesktopLanguages.available().contains(locale),
                () -> source.getFileName() + " is unavailable in Help → Language");
        var missing = new TreeSet<>(english.stringPropertyNames());
        missing.removeAll(translated.stringPropertyNames());
        var extra = new TreeSet<>(translated.stringPropertyNames());
        extra.removeAll(english.stringPropertyNames());
        assertTrue(missing.isEmpty() && extra.isEmpty(),
                () -> source.getFileName() + ": missing keys " + missing + ", unexpected keys " + extra);

        for (String key : english.stringPropertyNames()) {
            String pattern = translated.getProperty(key);
            assertFalse(pattern.isBlank(), () -> suffix + ": " + key + " is blank");
            Set<Argument> arguments = arguments(english.getProperty(key));
            assertEquals(arguments, arguments(pattern), () -> suffix + ": " + key + " changed a format argument");
            if (!arguments.isEmpty()) {
                int size = arguments.stream().mapToInt(Argument::index).max().orElseThrow() + 1;
                var sample = new Object[size];
                Arrays.fill(sample, 12345);
                String rendering = assertDoesNotThrow(() -> new MessageFormat(pattern, locale).format(sample),
                        () -> suffix + ": " + key + " has an invalid MessageFormat pattern");
                assertFalse(ARGUMENT.matcher(rendering).find(), () -> suffix + ": " + key + " printed an argument verbatim");
            }
        }
    }

    private static List<Path> translatedCatalogs() throws IOException {
        try (var files = Files.list(CATALOGS)) {
            return files.filter(Files::isRegularFile).filter(path -> {
                String name = path.getFileName().toString();
                return name.startsWith("messages_") && name.endsWith(".properties");
            }).sorted().toList();
        }
    }

    private static Set<Argument> arguments(String pattern) {
        return ARGUMENT.matcher(pattern).results()
                .map(match -> new Argument(Integer.parseInt(match.group(1)), Objects.requireNonNullElse(match.group(2), "")))
                .collect(Collectors.toSet());
    }

    private static Properties catalog(Path source) throws IOException {
        var properties = new Properties() {
            @Override
            public synchronized Object put(Object key, Object value) {
                if (containsKey(key)) {
                    throw new IllegalArgumentException(source + " repeats key " + key);
                }
                return super.put(key, value);
            }
        };
        try (var reader = Files.newBufferedReader(source, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }
}
