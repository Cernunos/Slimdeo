// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.exposition.javafx;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;
import java.util.Set;

/** Resolves text catalogs independently from the locale used to format numbers and dates. */
public final class DesktopLanguages {
    private static final String BASE_NAME = "i18n.messages";
    private static final ResourceBundle.Control CONTROL =
            ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES);
    private static final Set<String> TRADITIONAL_CHINESE_REGIONS = Set.of("TW", "HK", "MO");

    private DesktopLanguages() {
    }

    static ResourceBundle catalog(Locale requested) {
        ResourceBundle result = ResourceBundle.getBundle(BASE_NAME, requested, CONTROL);
        if ("Hant".equals(requested.getScript()) && result.getLocale().equals(Locale.SIMPLIFIED_CHINESE)) {
            return ResourceBundle.getBundle(BASE_NAME, Locale.ROOT, CONTROL);
        }
        if (!result.getLocale().equals(Locale.ROOT)) {
            return result;
        }
        boolean traditionalChinese = "Hant".equals(requested.getScript())
                || requested.getScript().isEmpty() && TRADITIONAL_CHINESE_REGIONS.contains(requested.getCountry());
        if ("zh".equals(requested.getLanguage()) && !traditionalChinese) {
            return ResourceBundle.getBundle(BASE_NAME, Locale.SIMPLIFIED_CHINESE, CONTROL);
        }
        return result;
    }

    public static Locale resolved(Locale requested) {
        Locale locale = catalog(requested).getLocale();
        return locale.equals(Locale.ROOT) ? Locale.ENGLISH : locale;
    }

    static List<Locale> available() {
        return Catalogs.AVAILABLE;
    }

    private static boolean hasCatalog(Locale locale) {
        var path = CONTROL.toResourceName(CONTROL.toBundleName(BASE_NAME, locale), "properties");
        return DesktopLanguages.class.getResource("/" + path) != null;
    }

    static String label(Locale locale) {
        if (locale.equals(Locale.SIMPLIFIED_CHINESE)) {
            return "简体中文";
        }
        return locale.getDisplayName(locale);
    }

    private static final class Catalogs {
        private static final List<Locale> AVAILABLE = Arrays.stream(Locale.getAvailableLocales())
                .flatMap(locale -> CONTROL.getCandidateLocales(BASE_NAME, locale).stream())
                .filter(locale -> !locale.equals(Locale.ROOT))
                .distinct()
                .filter(locale -> locale.equals(Locale.ENGLISH) || hasCatalog(locale))
                .sorted(Comparator.comparing(Locale::toLanguageTag))
                .toList();
    }
}
